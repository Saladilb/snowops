package com.snowops.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaStorageServiceTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void storesLoadsAndDeletesEvidenceInsideConfiguredRoot() throws Exception {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());
        byte[] payload = "snowops-evidence".getBytes(StandardCharsets.UTF_8);

        String key = storage.store(UUID.randomUUID(), "jpg", payload);

        assertThat(storage.load(key).getContentAsByteArray()).isEqualTo(payload);
        storage.delete(key);
        assertThatThrownBy(() -> storage.load(key)).hasMessageContaining("Файл фиксации не найден");
    }

    @Test
    void rejectsPathTraversalKeys() {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());

        assertThatThrownBy(() -> storage.load("../outside.jpg"))
            .isInstanceOf(com.snowops.common.DomainException.class)
            .hasMessageContaining("Некорректный ключ");
    }
    @Test
    void stagesStreamWithHashAndRejectsOversizePayload() {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());
        byte[] payload = "0123456789abcdef-more-data".getBytes(StandardCharsets.UTF_8);

        MediaStorageService.StagedUpload staged = storage.stage(UUID.randomUUID(), "bin",
            new java.io.ByteArrayInputStream(payload), payload.length);

        assertThat(staged.sizeBytes()).isEqualTo(payload.length);
        assertThat(staged.sha256()).hasSize(64);
        assertThat(staged.signaturePrefix()).containsExactly(java.util.Arrays.copyOf(payload, 16));
        assertThat(storage.stagedExists(staged.key())).isTrue();

        assertThatThrownBy(() -> storage.stage(UUID.randomUUID(), "bin",
            new java.io.ByteArrayInputStream(payload), 8))
            .isInstanceOf(com.snowops.common.DomainException.class)
            .hasMessageContaining("превышает допустимый размер");
    }

    @Test
    void orphanCleanupNeverDeletesDatabaseProtectedStagingFile() throws Exception {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());
        byte[] payload = "protected-staging".getBytes(StandardCharsets.UTF_8);
        MediaStorageService.StagedUpload staged = storage.stage(UUID.randomUUID(), "bin",
            new java.io.ByteArrayInputStream(payload), payload.length);
        Path stagedPath = temporaryDirectory.resolve(".staging").resolve(staged.key() + ".part");
        Files.setLastModifiedTime(stagedPath, FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS)));

        assertThat(storage.cleanupOrphanStaging(Instant.now().minus(1, ChronoUnit.DAYS), 10, Set.of(staged.key())))
            .isZero();
        assertThat(storage.stagedExists(staged.key())).isTrue();

        assertThat(storage.cleanupOrphanStaging(Instant.now().minus(1, ChronoUnit.DAYS), 10, Set.of()))
            .isEqualTo(1);
        assertThat(storage.stagedExists(staged.key())).isFalse();
    }

    @Test
    void verifiesStoredPayloadAndRejectsTampering() throws Exception {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());
        byte[] payload = "signed-snowops-evidence".getBytes(StandardCharsets.UTF_8);
        MediaStorageService.StagedUpload staged = storage.stage(UUID.randomUUID(), "jpg",
            new java.io.ByteArrayInputStream(payload), payload.length);
        storage.finalizeStaged(staged.key(), "LOCAL", staged.sizeBytes(), staged.sha256());

        storage.verifyIntegrity(staged.key(), "LOCAL", staged.sizeBytes(), staged.sha256());
        Path target = temporaryDirectory.resolve(staged.key());
        Files.writeString(target, "tampered", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> storage.verifyIntegrity(staged.key(), "LOCAL", staged.sizeBytes(), staged.sha256()))
            .isInstanceOf(com.snowops.common.DomainException.class)
            .hasMessageContaining("контрольной суммы");
    }

    @Test
    void replacesCorruptExistingLocalObjectBeforeDiscardingStagingCopy() throws Exception {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString());
        byte[] payload = "correct-evidence".getBytes(StandardCharsets.UTF_8);
        MediaStorageService.StagedUpload staged = storage.stage(UUID.randomUUID(), "jpg",
            new java.io.ByteArrayInputStream(payload), payload.length);
        Path target = temporaryDirectory.resolve(staged.key());
        Files.createDirectories(target.getParent());
        Files.writeString(target, "corrupt", StandardCharsets.UTF_8);

        storage.finalizeStaged(staged.key(), "LOCAL", staged.sizeBytes(), staged.sha256());

        assertThat(storage.load(staged.key(), "LOCAL").getContentAsByteArray()).isEqualTo(payload);
        assertThat(storage.stagedExists(staged.key())).isFalse();
    }

    @Test
    void localUploadsCanStillAccessPreviouslyStoredS3ObjectsWhenCredentialsRemainConfigured() {
        MediaStorageService storage = new MediaStorageService(temporaryDirectory.toString(), "LOCAL",
            "https://minio.example.test", "us-east-1", "snowops", "access", "secret", 30);

        assertThat(storage.currentBackend()).isEqualTo("LOCAL");
        assertThat(storage.backendConfigured("LOCAL")).isTrue();
        assertThat(storage.backendConfigured("S3")).isTrue();
    }

    @Test
    void s3UploadModeFailsFastWhenCredentialsAreIncomplete() {
        assertThatThrownBy(() -> new MediaStorageService(temporaryDirectory.toString(), "S3",
            "https://minio.example.test", "us-east-1", "", "access", "secret", 30))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("requires endpoint");
    }

}
