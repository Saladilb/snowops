package com.snowops.service;

import com.snowops.common.DomainException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Transaction-friendly local object storage. Uploads are streamed into a staging area and are
 * moved into the visible namespace only after the database transaction commits.
 */
@Service
public class MediaStorageService {
    private static final Logger log = LoggerFactory.getLogger(MediaStorageService.class);
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int SIGNATURE_PREFIX_SIZE = 16;

    private final Path root;
    private final Path stagingRoot;
    private final String currentBackend;
    private final S3CompatibleStorageClient s3;

    public MediaStorageService(String storagePath) {
        this(storagePath, "LOCAL", "", "", "", "", "", 30);
    }

    @Autowired
    public MediaStorageService(@Value("${snowops.media.storage-path}") String storagePath,
                               @Value("${snowops.media.storage-backend:LOCAL}") String storageBackend,
                               @Value("${snowops.media.s3.endpoint:}") String s3Endpoint,
                               @Value("${snowops.media.s3.region:}") String s3Region,
                               @Value("${snowops.media.s3.bucket:}") String s3Bucket,
                               @Value("${snowops.media.s3.access-key:}") String s3AccessKey,
                               @Value("${snowops.media.s3.secret-key:}") String s3SecretKey,
                               @Value("${snowops.media.s3.timeout-seconds:30}") int s3TimeoutSeconds) {
        this.root = Path.of(storagePath).toAbsolutePath().normalize();
        this.stagingRoot = root.resolve(".staging").normalize();
        this.currentBackend = normalizeBackend(storageBackend);
        boolean completeS3Configuration = allConfigured(s3Endpoint, s3Region, s3Bucket, s3AccessKey, s3SecretKey);
        if ("S3".equals(this.currentBackend) && !completeS3Configuration) {
            throw new IllegalArgumentException("S3 storage backend requires endpoint, region, bucket, access key and secret key");
        }
        // Keep the S3 client available even when new uploads have switched back to
        // LOCAL. Existing storage objects retain their original backend and must
        // remain readable/deletable during a storage migration or rollback.
        this.s3 = completeS3Configuration
            ? new S3CompatibleStorageClient(s3Endpoint, s3Region, s3Bucket, s3AccessKey, s3SecretKey, s3TimeoutSeconds)
            : null;
    }

    public StagedUpload stage(UUID sessionId, String extension, InputStream input, long maxBytes) {
        LocalDate date = LocalDate.now(ZoneOffset.UTC);
        String key = sessionId + "/" + date.getYear() + "/" + String.format("%02d", date.getMonthValue())
            + "/" + UUID.randomUUID() + "." + extension;
        Path staged = stagingPath(key);
        try {
            Files.createDirectories(staged.getParent());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] prefix = new byte[SIGNATURE_PREFIX_SIZE];
            int prefixLength = 0;
            long total = 0;
            try (InputStream source = new DigestInputStream(input, digest);
                 var output = Files.newOutputStream(staged, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = source.read(buffer)) >= 0) {
                    if (read == 0) continue;
                    total += read;
                    if (total > maxBytes) {
                        throw DomainException.payloadTooLarge("EVIDENCE_TOO_LARGE", "Файл фиксации превышает допустимый размер.");
                    }
                    int copy = Math.min(read, SIGNATURE_PREFIX_SIZE - prefixLength);
                    if (copy > 0) {
                        System.arraycopy(buffer, 0, prefix, prefixLength, copy);
                        prefixLength += copy;
                    }
                    output.write(buffer, 0, read);
                }
            } catch (RuntimeException | IOException exception) {
                Files.deleteIfExists(staged);
                throw exception;
            }
            return new StagedUpload(key, total, HexFormat.of().formatHex(digest.digest()),
                Arrays.copyOf(prefix, prefixLength), Instant.now());
        } catch (DomainException exception) {
            throw exception;
        } catch (NoSuchAlgorithmException exception) {
            throw DomainException.internal("SHA256_UNAVAILABLE", "Не удалось вычислить контрольную сумму файла.", exception);
        } catch (IOException exception) {
            throw DomainException.internal("EVIDENCE_STORAGE_FAILED", "Не удалось сохранить файл фиксации во временное хранилище.", exception);
        }
    }

    /** Compatibility helper for old tests and internal callers. New upload code must use stage(). */
    public String store(UUID sessionId, String extension, byte[] bytes) {
        StagedUpload staged = stage(sessionId, extension, new ByteArrayInputStream(bytes), bytes.length);
        finalizeStaged(staged.key(), currentBackend, staged.sizeBytes(), staged.sha256());
        return staged.key();
    }

    public void finalizeStaged(String key, String backend, long expectedSizeBytes, String expectedSha256) {
        validateKey(key);
        Path staged = stagingPath(key);
        String targetBackend = normalizeBackend(backend);
        if ("S3".equals(targetBackend)) {
            if (s3 == null) throw DomainException.conflict("S3_STORAGE_NOT_CONFIGURED", "S3-хранилище не настроено для этого файла.");
            if (s3.exists(key)) {
                try {
                    verifyIntegrity(key, targetBackend, expectedSizeBytes, expectedSha256);
                    discardStaged(key);
                    return;
                } catch (DomainException mismatch) {
                    if (!Files.isRegularFile(staged)) throw mismatch;
                    logCorruptReplacement(key, targetBackend);
                }
            }
            if (!Files.isRegularFile(staged)) {
                throw DomainException.notFound("EVIDENCE_STAGING_FILE_NOT_FOUND", "Временный файл фиксации не найден.");
            }
            s3.put(key, staged);
            verifyIntegrity(key, targetBackend, expectedSizeBytes, expectedSha256);
            discardStaged(key);
            return;
        }
        Path target = resolve(key);
        try {
            if (Files.isRegularFile(target)) {
                try {
                    verifyIntegrity(key, targetBackend, expectedSizeBytes, expectedSha256);
                    Files.deleteIfExists(staged);
                    return;
                } catch (DomainException mismatch) {
                    if (!Files.isRegularFile(staged)) throw mismatch;
                    logCorruptReplacement(key, targetBackend);
                }
            }
            if (!Files.isRegularFile(staged)) {
                throw DomainException.notFound("EVIDENCE_STAGING_FILE_NOT_FOUND", "Временный файл фиксации не найден.");
            }
            Files.createDirectories(target.getParent());
            try {
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
            }
            verifyIntegrity(key, targetBackend, expectedSizeBytes, expectedSha256);
        } catch (DomainException exception) {
            throw exception;
        } catch (IOException exception) {
            throw DomainException.internal("EVIDENCE_FINALIZE_FAILED", "Не удалось завершить сохранение файла фиксации.", exception);
        }
    }

    private void logCorruptReplacement(String key, String backend) {
        // Intentionally avoid logging expected hashes or credentials. The storage key is random and contains no token.
        log.warn("Replacing media object that failed integrity verification: backend={}, key={}", backend, key);
    }

    public void discardStaged(String key) {
        try {
            Files.deleteIfExists(stagingPath(key));
        } catch (IOException exception) {
            throw DomainException.internal("EVIDENCE_STAGING_DELETE_FAILED", "Не удалось удалить временный файл фиксации.", exception);
        }
    }

    public boolean stagedExists(String key) {
        return Files.isRegularFile(stagingPath(key));
    }

    public boolean storedExists(String key) { return storedExists(key, currentBackend); }

    public boolean storedExists(String key, String backend) {
        validateKey(key);
        return "S3".equals(normalizeBackend(backend)) ? configuredS3().exists(key) : Files.isRegularFile(resolve(key));
    }

    public Resource load(String key) { return load(key, currentBackend); }

    public void verifyIntegrity(String key, String backend, long expectedSizeBytes, String expectedSha256) {
        if (expectedSizeBytes < 0 || expectedSha256 == null || !expectedSha256.matches("[0-9a-fA-F]{64}")) {
            throw DomainException.internal("EVIDENCE_INTEGRITY_METADATA_INVALID",
                "Для файла фиксации отсутствуют корректные данные контроля целостности.", null);
        }
        Resource resource = load(key, backend);
        try (InputStream source = resource.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_SIZE];
            long actualSize = 0;
            int read;
            while ((read = source.read(buffer)) >= 0) {
                if (read == 0) continue;
                actualSize = Math.addExact(actualSize, read);
                digest.update(buffer, 0, read);
            }
            byte[] expectedDigest = HexFormat.of().parseHex(expectedSha256);
            if (actualSize != expectedSizeBytes || !MessageDigest.isEqual(expectedDigest, digest.digest())) {
                throw DomainException.internal("EVIDENCE_INTEGRITY_MISMATCH",
                    "Файл фиксации не прошёл проверку контрольной суммы.", null);
            }
        } catch (DomainException exception) {
            throw exception;
        } catch (IOException | NoSuchAlgorithmException | ArithmeticException | IllegalArgumentException exception) {
            throw DomainException.internal("EVIDENCE_INTEGRITY_CHECK_FAILED",
                "Не удалось проверить целостность файла фиксации.", exception);
        }
    }

    public Resource load(String key, String backend) {
        validateKey(key);
        if ("S3".equals(normalizeBackend(backend))) return configuredS3().get(key);
        Path target = resolve(key);
        if (!Files.isRegularFile(target)) {
            throw DomainException.notFound("EVIDENCE_FILE_NOT_FOUND", "Файл фиксации не найден.");
        }
        return new FileSystemResource(target);
    }

    public void delete(String key) { delete(key, currentBackend); }

    public void delete(String key, String backend) {
        validateKey(key);
        if ("S3".equals(normalizeBackend(backend))) configuredS3().delete(key);
        else {
            try { Files.deleteIfExists(resolve(key)); }
            catch (IOException exception) {
                throw DomainException.internal("EVIDENCE_DELETE_FAILED", "Не удалось удалить файл фиксации по сроку хранения.", exception);
            }
        }
        discardStaged(key);
    }

    public int cleanupOrphanStaging(Instant olderThan, int limit, Set<String> protectedKeys) {
        if (!Files.isDirectory(stagingRoot)) return 0;
        Set<Path> protectedPaths = (protectedKeys == null ? Set.<String>of() : protectedKeys).stream()
            .map(this::stagingPath).collect(Collectors.toUnmodifiableSet());
        int deleted = 0;
        try (var paths = Files.walk(stagingRoot)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                if (deleted >= limit) break;
                if (!protectedPaths.contains(path) && Files.getLastModifiedTime(path).toInstant().isBefore(olderThan)) {
                    Files.deleteIfExists(path);
                    deleted++;
                }
            }
            return deleted;
        } catch (IOException exception) {
            throw DomainException.internal("EVIDENCE_STAGING_CLEANUP_FAILED", "Не удалось очистить временное хранилище.", exception);
        }
    }

    public String currentBackend() { return currentBackend; }


    boolean backendConfigured(String backend) {
        return "LOCAL".equals(normalizeBackend(backend)) || s3 != null;
    }

    private boolean allConfigured(String... values) {
        for (String value : values) {
            if (value == null || value.isBlank()) return false;
        }
        return true;
    }

    private S3CompatibleStorageClient configuredS3() {
        if (s3 == null) throw DomainException.conflict("S3_STORAGE_NOT_CONFIGURED", "S3-хранилище не настроено для этого файла.");
        return s3;
    }

    private String normalizeBackend(String value) {
        String normalized = value == null ? "LOCAL" : value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!normalized.equals("LOCAL") && !normalized.equals("S3")) {
            throw new IllegalArgumentException("snowops.media.storage-backend must be LOCAL or S3");
        }
        return normalized;
    }

    private void validateKey(String key) {
        if (key == null || key.isBlank() || key.startsWith("/") || key.contains("\\") || key.contains("..")) {
            throw DomainException.badRequest("EVIDENCE_STORAGE_KEY_INVALID", "Некорректный ключ хранения файла фиксации.");
        }
    }

    private Path stagingPath(String key) {
        validateKey(key);
        Path target = stagingRoot.resolve(key + ".part").normalize();
        if (!target.startsWith(stagingRoot)) {
            throw DomainException.badRequest("EVIDENCE_STORAGE_KEY_INVALID", "Некорректный ключ хранения файла фиксации.");
        }
        return target;
    }

    private Path resolve(String key) {
        validateKey(key);
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root) || target.startsWith(stagingRoot)) {
            throw DomainException.badRequest("EVIDENCE_STORAGE_KEY_INVALID", "Некорректный ключ хранения файла фиксации.");
        }
        return target;
    }

    public record StagedUpload(String key, long sizeBytes, String sha256, byte[] signaturePrefix, Instant stagedAt) {}
}
