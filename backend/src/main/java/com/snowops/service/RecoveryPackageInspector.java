package com.snowops.service;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Component
public class RecoveryPackageInspector {
    public static final String ENVELOPE_V2 = "snowops-driver-recovery-v2";
    public static final String ENVELOPE_V3 = "snowops-driver-recovery-v3";
    public static final String ENVELOPE_V4 = "snowops-driver-recovery-v4";
    public static final String ENVELOPE_V5 = "snowops-driver-recovery-v5";
    public static final String PAYLOAD_V2 = "snowops-driver-recovery-payload-v2";
    public static final String PAYLOAD_V3 = "snowops-driver-recovery-payload-v3";
    public static final String PAYLOAD_V4 = "snowops-driver-recovery-payload-v4";
    public static final String PAYLOAD_V5 = "snowops-driver-recovery-payload-v5";
    private static final String BUNDLE_MAGIC_V4 = "SNOWOPS-RECOVERY-V4";
    private static final String BUNDLE_MAGIC_V5 = "SNOWOPS-RECOVERY-V5";
    private static final int MAX_MANIFEST_BYTES = 64 * 1024 * 1024;
    private static final int MAX_MEDIA_ITEMS = 2_000;
    private static final int MAX_GPS_POINTS = 2_000_000;
    private static final int MAX_GPS_LINE_BYTES = 16 * 1024;
    private static final int MAX_MEDIA_ID_LENGTH = 200;
    private static final int MAX_MIME_TYPE_LENGTH = 255;
    private static final int MAX_SIGNED_MEDIA_METADATA_BYTES = 16 * 1024;

    private final JsonFactory factory;
    private final ObjectMapper mapper;

    public RecoveryPackageInspector(ObjectMapper mapper) {
        this.mapper = mapper;
        this.factory = mapper.getFactory();
    }

    public Inspection inspect(MultipartFile file) {
        try {
            if (isBundle(file)) return inspectBundle(file);
            return inspectJson(file);
        } catch (DomainException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DomainException.badRequest("RECOVERY_FILE_INVALID", "Не удалось проверить recovery-файл.");
        }
    }

    private boolean isBundle(MultipartFile file) throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(file.getInputStream())) {
            String magic = readLine(input, 128);
            return BUNDLE_MAGIC_V4.equals(magic) || BUNDLE_MAGIC_V5.equals(magic);
        }
    }

    private Inspection inspectBundle(MultipartFile file) throws Exception {
        try (BufferedInputStream input = new BufferedInputStream(file.getInputStream(), 128 * 1024)) {
            String magic = readLine(input, 128);
            boolean v5 = BUNDLE_MAGIC_V5.equals(magic);
            if (!v5 && !BUNDLE_MAGIC_V4.equals(magic)) invalid();
            int manifestLength;
            try { manifestLength = Integer.parseInt(readLine(input, 32)); }
            catch (NumberFormatException exception) { invalid(); return null; }
            if (manifestLength <= 0 || manifestLength > MAX_MANIFEST_BYTES) {
                throw DomainException.payloadTooLarge("RECOVERY_MANIFEST_TOO_LARGE",
                    "Manifest recovery-пакета превышает безопасный предел.");
            }
            byte[] manifestBytes = input.readNBytes(manifestLength);
            if (manifestBytes.length != manifestLength || input.read() != '\n') invalid();
            JsonNode manifest = mapper.readTree(manifestBytes);
            String envelopeSchema = v5 ? ENVELOPE_V5 : ENVELOPE_V4;
            String payloadSchema = v5 ? PAYLOAD_V5 : PAYLOAD_V4;
            if (!envelopeSchema.equals(manifest.path("schema").asText())
                || !payloadSchema.equals(manifest.path("payloadSchema").asText())) {
                throw DomainException.badRequest("RECOVERY_SCHEMA_UNSUPPORTED",
                    "Формат recovery-пакета не поддерживается.");
            }
            UUID sessionId = uuid(manifest.path("session").path("id").asText(null));
            if (sessionId == null) throw DomainException.badRequest("RECOVERY_SESSION_INVALID",
                "В recovery-файле отсутствует корректный идентификатор выезда.");
            String commandJson = manifest.path("lifecycleCommandJson").isNull()
                ? "" : manifest.path("lifecycleCommandJson").asText("");
            List<BundleMedia> media = bundleMedia(manifest.path("media"));
            GpsDescriptor gps = v5 ? gpsV5(manifest) : gpsV4(manifest);
            String actualPayloadDigest = sha256(bundleDigestMaterial(payloadSchema, manifest, gps.sha256(), commandJson, media));
            requireDigest(lower(manifest.path("payloadSha256").asText("")), actualPayloadDigest);
            int gpsCount;
            if (v5) gpsCount = verifyGpsJsonl(input, gps);
            else gpsCount = countJsonArray(gps.legacyJson());
            if (gpsCount > MAX_GPS_POINTS || gpsCount != gps.count()) {
                throw DomainException.badRequest("RECOVERY_GPS_COUNT_MISMATCH",
                    "Количество GPS-точек recovery-пакета не совпадает с manifest.");
            }
            verifyBundleMedia(input, media);
            if (input.read() != -1) invalid();
            return new Inspection(envelopeSchema, payloadSchema, sessionId, actualPayloadDigest,
                lower(manifest.path("payloadHmacSha256").asText(null)), instant(manifest.path("exportedAt").asText(null)),
                gpsCount, media.size(), !commandJson.isBlank() && !"null".equals(commandJson), file.getSize(), true);
        }
    }

    private GpsDescriptor gpsV4(JsonNode manifest) {
        String json = manifest.path("gpsJson").asText("[]");
        int count;
        try { count = countJsonArray(json); }
        catch (IOException exception) { invalid(); return null; }
        return new GpsDescriptor(count, json.getBytes(StandardCharsets.UTF_8).length, sha256(json), json);
    }

    private GpsDescriptor gpsV5(JsonNode manifest) {
        if (!"JSONL".equals(manifest.path("gpsFormat").asText())) invalid();
        int count = manifest.path("gpsPointsCount").asInt(-1);
        long size = manifest.path("gpsSizeBytes").asLong(-1);
        String digest = lower(manifest.path("gpsSha256").asText(""));
        if (count < 0 || count > MAX_GPS_POINTS || size < 0 || !digest.matches("[0-9a-f]{64}")) invalid();
        return new GpsDescriptor(count, size, digest, null);
    }

    private int verifyGpsJsonl(InputStream input, GpsDescriptor expected) throws Exception {
        String[] header = readLine(input, 4096).split("\\t", -1);
        if (header.length != 3 || !"SNOWOPS-GPS".equals(header[0])) invalid();
        long declaredSize;
        try { declaredSize = Long.parseLong(header[1]); }
        catch (NumberFormatException exception) { invalid(); return 0; }
        if (declaredSize != expected.size() || !expected.sha256().equals(lower(header[2]))) invalid();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[64 * 1024];
        long remaining = expected.size();
        int count = 0;
        int lineBytes = 0;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) invalid();
            digest.update(buffer, 0, read);
            for (int i = 0; i < read; i++) {
                if (buffer[i] == '\n') {
                    if (lineBytes == 0) invalid();
                    count++;
                    lineBytes = 0;
                    if (count > MAX_GPS_POINTS) {
                        throw DomainException.payloadTooLarge("RECOVERY_GPS_TOO_MANY",
                            "Recovery-пакет содержит слишком много GPS-точек.");
                    }
                } else if (++lineBytes > MAX_GPS_LINE_BYTES) {
                    throw DomainException.payloadTooLarge("RECOVERY_GPS_LINE_TOO_LARGE",
                        "Одна GPS-запись recovery-пакета превышает безопасный предел.");
                }
            }
            remaining -= read;
        }
        if (lineBytes != 0 || input.read() != '\n') invalid();
        requireDigest(expected.sha256(), HexFormat.of().formatHex(digest.digest()));
        return count;
    }

    private List<BundleMedia> bundleMedia(JsonNode node) {
        if (!node.isArray()) invalid();
        if (node.size() > MAX_MEDIA_ITEMS) {
            throw DomainException.payloadTooLarge("RECOVERY_MEDIA_TOO_MANY",
                "Recovery-пакет содержит слишком много медиафайлов.");
        }
        List<BundleMedia> result = new ArrayList<>();
        HashSet<String> ids = new HashSet<>();
        for (JsonNode item : node) {
            String id = item.path("id").asText("");
            long size = item.path("sizeBytes").asLong(-1);
            String digest = lower(item.path("sha256").asText(""));
            String mimeType = item.path("mimeType").asText("application/octet-stream");
            String signedMetadataJson = item.path("signedMetadataJson").asText("");
            if (!safeHeaderValue(id, MAX_MEDIA_ID_LENGTH) || !safeHeaderValue(mimeType, MAX_MIME_TYPE_LENGTH)
                || size < 0 || !digest.matches("[0-9a-f]{64}") || !ids.add(id)
                || !validSignedMediaMetadata(signedMetadataJson)) invalid();
            result.add(new BundleMedia(id, size, digest, mimeType, signedMetadataJson));
        }
        return result;
    }

    private boolean validSignedMediaMetadata(String value) {
        if (value == null || value.isBlank() || value.getBytes(StandardCharsets.UTF_8).length > MAX_SIGNED_MEDIA_METADATA_BYTES) return false;
        try { return mapper.readTree(value).isObject(); }
        catch (IOException ignored) { return false; }
    }

    private boolean safeHeaderValue(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isISOControl(character) || character == '\t') return false;
        }
        return true;
    }

    private String bundleDigestMaterial(String payloadSchema, JsonNode manifest, String gpsDigest,
                                        String commandJson, List<BundleMedia> media) {
        StringBuilder value = new StringBuilder(payloadSchema).append('\n')
            .append(manifest.path("session").path("id").asText()).append('\n')
            .append(manifest.path("exportedAt").asText()).append('\n')
            .append(gpsDigest).append('\n').append(sha256(commandJson)).append('\n');
        for (BundleMedia item : media) {
            value.append(item.id()).append('\t').append(item.size()).append('\t')
                .append(item.sha256()).append('\t').append(item.mimeType()).append('\t')
                .append(sha256(item.signedMetadataJson())).append('\n');
        }
        return value.toString();
    }

    private void verifyBundleMedia(InputStream input, List<BundleMedia> expected) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        for (BundleMedia media : expected) {
            String[] header = readLine(input, 4096).split("\\t", -1);
            if (header.length != 4 || !"SNOWOPS-MEDIA".equals(header[0]) || !media.id().equals(header[1])) invalid();
            long declaredSize;
            try { declaredSize = Long.parseLong(header[2]); }
            catch (NumberFormatException exception) { invalid(); return; }
            if (declaredSize != media.size() || !media.sha256().equals(lower(header[3]))) invalid();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long remaining = media.size();
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) invalid();
                digest.update(buffer, 0, read);
                remaining -= read;
            }
            if (input.read() != '\n') invalid();
            requireDigest(media.sha256(), HexFormat.of().formatHex(digest.digest()));
        }
    }

    private Inspection inspectJson(MultipartFile file) throws Exception {
        EnvelopeDigest digest = inspectDigest(file);
        PayloadMetadata metadata = inspectMetadata(file);
        if (!digest.envelopeSchema().equals(ENVELOPE_V2) && !digest.envelopeSchema().equals(ENVELOPE_V3)) {
            throw DomainException.badRequest("RECOVERY_SCHEMA_UNSUPPORTED", "Формат recovery-файла не поддерживается.");
        }
        boolean v3 = digest.envelopeSchema().equals(ENVELOPE_V3);
        String expectedPayloadSchema = v3 ? PAYLOAD_V3 : PAYLOAD_V2;
        if (!expectedPayloadSchema.equals(metadata.payloadSchema())) {
            throw DomainException.badRequest("RECOVERY_PAYLOAD_INVALID",
                "Версия полезной нагрузки recovery-файла не соответствует envelope.");
        }
        requireDigest(digest.declaredSha256(), digest.actualSha256());
        if (metadata.sessionId() == null) {
            throw DomainException.badRequest("RECOVERY_SESSION_INVALID",
                "В recovery-файле отсутствует корректный идентификатор выезда.");
        }
        return new Inspection(digest.envelopeSchema(), metadata.payloadSchema(), metadata.sessionId(),
            digest.actualSha256(), digest.declaredHmacSha256(), metadata.exportedAt(),
            metadata.gpsPointsCount(), metadata.mediaItemsCount(), metadata.lifecycleCommandPresent(),
            file.getSize(), v3);
    }

    private EnvelopeDigest inspectDigest(MultipartFile file) throws Exception {
        String envelopeSchema = "";
        String declaredDigest = "";
        String declaredHmac = null;
        String actualDigest = null;
        try (InputStream input = file.getInputStream(); JsonParser parser = factory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) invalid();
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                String name = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("schema".equals(name)) envelopeSchema = parser.getValueAsString("");
                else if ("payloadSha256".equals(name)) declaredDigest = lower(parser.getValueAsString(""));
                else if ("payloadHmacSha256".equals(name)) declaredHmac = lower(parser.getValueAsString(null));
                else if ("payload".equals(name)) {
                    if (value != JsonToken.START_OBJECT) invalid();
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    try (DigestOutputStream digestOutput = new DigestOutputStream(OutputStream.nullOutputStream(), digest);
                         JsonGenerator generator = factory.createGenerator(digestOutput)) {
                        generator.copyCurrentStructure(parser);
                    }
                    actualDigest = HexFormat.of().formatHex(digest.digest());
                } else parser.skipChildren();
            }
        }
        if (actualDigest == null) invalid();
        return new EnvelopeDigest(envelopeSchema, declaredDigest, declaredHmac, actualDigest);
    }

    private PayloadMetadata inspectMetadata(MultipartFile file) throws IOException {
        try (InputStream input = file.getInputStream(); JsonParser parser = factory.createParser(input)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) invalid();
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                String name = parser.currentName();
                JsonToken value = parser.nextToken();
                if ("payload".equals(name) && value == JsonToken.START_OBJECT) return parsePayload(parser);
                parser.skipChildren();
            }
        }
        invalid(); return null;
    }

    private PayloadMetadata parsePayload(JsonParser parser) throws IOException {
        String schema = ""; UUID sessionId = null; Instant exportedAt = null; int gps = 0; int media = 0; boolean lifecycle = false;
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String name = parser.currentName(); JsonToken value = parser.nextToken();
            if ("schema".equals(name)) schema = parser.getValueAsString("");
            else if ("exportedAt".equals(name)) exportedAt = instant(parser.getValueAsString(null));
            else if ("session".equals(name) && value == JsonToken.START_OBJECT) sessionId = parseSessionId(parser);
            else if ("gps".equals(name) && value == JsonToken.START_ARRAY) gps = countArray(parser);
            else if ("media".equals(name) && value == JsonToken.START_ARRAY) media = countArray(parser);
            else if ("lifecycleCommand".equals(name)) { lifecycle = value != JsonToken.VALUE_NULL; parser.skipChildren(); }
            else parser.skipChildren();
        }
        return new PayloadMetadata(schema, sessionId, exportedAt, gps, media, lifecycle);
    }

    private UUID parseSessionId(JsonParser parser) throws IOException {
        UUID result = null;
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String name = parser.currentName(); parser.nextToken();
            if ("id".equals(name)) result = uuid(parser.getValueAsString()); else parser.skipChildren();
        }
        return result;
    }
    private int countArray(JsonParser parser) throws IOException { int count = 0; while (parser.nextToken() != JsonToken.END_ARRAY) { count++; parser.skipChildren(); } return count; }
    private int countJsonArray(String json) throws IOException { try (JsonParser parser = factory.createParser(json)) { if (parser.nextToken() != JsonToken.START_ARRAY) invalid(); return countArray(parser); } }

    private void requireDigest(String declared, String actual) {
        if (declared == null || !declared.matches("[0-9a-f]{64}") || actual == null
            || !MessageDigest.isEqual(HexFormat.of().parseHex(declared), HexFormat.of().parseHex(actual))) {
            throw DomainException.badRequest("RECOVERY_DIGEST_MISMATCH",
                "Контрольная сумма recovery-файла не совпадает. Файл повреждён или изменён.");
        }
    }
    private String sha256(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception exception) { throw new IllegalStateException(exception); } }
    private String readLine(InputStream input, int max) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); for (int i = 0; i < max; i++) { int value = input.read(); if (value < 0) break; if (value == '\n') return out.toString(StandardCharsets.UTF_8); if (value != '\r') out.write(value); } invalid(); return ""; }
    private UUID uuid(String value) { try { return value == null ? null : UUID.fromString(value); } catch (RuntimeException ignored) { return null; } }
    private Instant instant(String value) { if (value == null || value.isBlank()) return null; try { return Instant.parse(value); } catch (DateTimeParseException ignored) { return null; } }
    private String lower(String value) { return value == null ? null : value.trim().toLowerCase(); }
    private void invalid() { throw DomainException.badRequest("RECOVERY_FILE_INVALID", "Некорректная структура recovery-файла."); }

    private record GpsDescriptor(int count, long size, String sha256, String legacyJson) {}
    private record BundleMedia(String id, long size, String sha256, String mimeType, String signedMetadataJson) {}
    private record EnvelopeDigest(String envelopeSchema, String declaredSha256, String declaredHmacSha256, String actualSha256) {}
    private record PayloadMetadata(String payloadSchema, UUID sessionId, Instant exportedAt, int gpsPointsCount, int mediaItemsCount, boolean lifecycleCommandPresent) {}
    public record Inspection(String envelopeSchema, String payloadSchema, UUID sessionId, String payloadSha256,
                             String payloadHmacSha256, Instant exportedAt, int gpsPointsCount, int mediaItemsCount,
                             boolean lifecycleCommandPresent, long fileSizeBytes, boolean signedFormat) {}
}
