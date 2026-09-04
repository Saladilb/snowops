package com.snowops.service;

import com.snowops.common.DomainException;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;

/** Minimal AWS Signature V4 client for a private, path-style S3/MinIO bucket. */
final class S3CompatibleStorageClient {
    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private final URI endpoint;
    private final String region;
    private final String bucket;
    private final String accessKey;
    private final String secretKey;
    private final HttpClient client;

    S3CompatibleStorageClient(String endpoint, String region, String bucket, String accessKey,
                              String secretKey, int timeoutSeconds) {
        this.endpoint = URI.create(required(endpoint, "SNOWOPS_S3_ENDPOINT"));
        this.region = required(region, "SNOWOPS_S3_REGION");
        this.bucket = required(bucket, "SNOWOPS_S3_BUCKET");
        this.accessKey = required(accessKey, "SNOWOPS_S3_ACCESS_KEY");
        this.secretKey = required(secretKey, "SNOWOPS_S3_SECRET_KEY");
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(Math.max(3, timeoutSeconds))).build();
    }

    void put(String key, Path source) {
        try {
            String payloadHash = sha256(source);
            URI uri = objectUri(key);
            HttpRequest request = signed("PUT", uri, payloadHash, HttpRequest.BodyPublishers.ofFile(source),
                Files.size(source));
            requireSuccess(client.send(request, HttpResponse.BodyHandlers.discarding()), "загрузить");
        } catch (DomainException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DomainException.internal("S3_UPLOAD_FAILED", "Не удалось загрузить файл в S3-совместимое хранилище.", exception);
        }
    }

    Resource get(String key) {
        try {
            URI uri = objectUri(key);
            HttpResponse<InputStream> response = client.send(
                signed("GET", uri, EMPTY_SHA256, HttpRequest.BodyPublishers.noBody(), null),
                HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() == 404) {
                response.body().close();
                throw DomainException.notFound("EVIDENCE_FILE_NOT_FOUND", "Файл фиксации не найден.");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                response.body().close();
                throw new IllegalStateException("S3 не удалось прочитать объект: HTTP " + response.statusCode());
            }
            long length = response.headers().firstValueAsLong("Content-Length").orElse(-1);
            String filename = key.substring(key.lastIndexOf('/') + 1);
            return new InputStreamResource(response.body()) {
                @Override public long contentLength() { return length; }
                @Override public String getFilename() { return filename; }
            };
        } catch (DomainException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DomainException.internal("S3_READ_FAILED", "Не удалось прочитать файл из S3-совместимого хранилища.", exception);
        }
    }

    boolean exists(String key) {
        try {
            HttpResponse<Void> response = client.send(
                signed("HEAD", objectUri(key), EMPTY_SHA256, HttpRequest.BodyPublishers.noBody(), null),
                HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 404) return false;
            requireSuccess(response, "проверить");
            return true;
        } catch (Exception exception) {
            throw DomainException.internal("S3_HEAD_FAILED", "Не удалось проверить файл в S3-совместимом хранилище.", exception);
        }
    }

    void delete(String key) {
        try {
            HttpResponse<Void> response = client.send(
                signed("DELETE", objectUri(key), EMPTY_SHA256, HttpRequest.BodyPublishers.noBody(), null),
                HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() != 404) requireSuccess(response, "удалить");
        } catch (Exception exception) {
            throw DomainException.internal("S3_DELETE_FAILED", "Не удалось удалить файл из S3-совместимого хранилища.", exception);
        }
    }

    private HttpRequest signed(String method, URI uri, String payloadHash, HttpRequest.BodyPublisher body, Long length) throws Exception {
        Instant now = Instant.now();
        String amzDate = AMZ_DATE.format(now), date = DATE.format(now);
        String host = uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
        String canonicalHeaders = "host:" + host + "\n"
            + "x-amz-content-sha256:" + payloadHash + "\n"
            + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = method + "\n" + uri.getRawPath() + "\n\n" + canonicalHeaders
            + signedHeaders + "\n" + payloadHash;
        String scope = date + "/" + region + "/s3/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n" + sha256(canonicalRequest);
        String signature = HexFormat.of().formatHex(hmac(signingKey(date), stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + '/' + scope
            + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60))
            .header("x-amz-content-sha256", payloadHash).header("x-amz-date", amzDate)
            .header("Authorization", authorization);
        if (length != null) builder.header("Content-Type", "application/octet-stream");
        return builder.method(method, body).build();
    }

    private URI objectUri(String key) {
        String base = endpoint.toString().replaceAll("/+$", "");
        return URI.create(base + '/' + encodeSegment(bucket) + '/' + encodeKey(key));
    }

    private byte[] signingKey(String date) throws Exception {
        byte[] dateKey = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), date);
        byte[] regionKey = hmac(dateKey, region);
        byte[] serviceKey = hmac(regionKey, "s3");
        return hmac(serviceKey, "aws4_request");
    }

    private byte[] hmac(byte[] key, String value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
    }

    private String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = input.read(buffer)) >= 0;) if (read > 0) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private void requireSuccess(HttpResponse<?> response, String action) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("S3 не удалось " + action + " объект: HTTP " + response.statusCode());
        }
    }

    private String encodeKey(String key) {
        StringBuilder result = new StringBuilder();
        for (String part : key.split("/", -1)) {
            if (!result.isEmpty()) result.append('/');
            result.append(encodeSegment(part));
        }
        return result.toString();
    }

    private String encodeSegment(String value) {
        StringBuilder result = new StringBuilder();
        for (byte item : value.getBytes(StandardCharsets.UTF_8)) {
            int valueByte = item & 0xff;
            char ch = (char) valueByte;
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                || ch == '-' || ch == '_' || ch == '.' || ch == '~') result.append(ch);
            else result.append('%').append(String.format("%02X", valueByte));
        }
        return result.toString();
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required for S3 storage");
        return value.trim();
    }
}
