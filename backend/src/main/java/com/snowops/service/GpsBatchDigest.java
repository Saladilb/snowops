package com.snowops.service;

import com.snowops.web.ApiModels.GpsPointInput;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Canonical browser/server digest for one ordered GPS upload batch. */
final class GpsBatchDigest {
    private GpsBatchDigest() {
    }

    static String sha256(List<GpsPointInput> points) {
        StringBuilder canonical = new StringBuilder(points.size() * 160);
        for (GpsPointInput point : points) {
            if (!canonical.isEmpty()) canonical.append('\u001e');
            appendField(canonical, point.recordedAt().toString());
            appendField(canonical, number(point.lat()));
            appendField(canonical, number(point.lon()));
            appendField(canonical, number(point.accuracyM()));
            appendField(canonical, number(point.speedMps()));
            appendField(canonical, number(point.headingDeg()));
            appendField(canonical, number(point.batteryLevel()));
            appendField(canonical, point.source() == null ? "" : point.source().name());
            appendField(canonical, point.deviceId());
            appendField(canonical, point.sequenceNumber() == null ? "" : point.sequenceNumber().toString());
            canonical.append(point.signature() == null ? "" : point.signature());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void appendField(StringBuilder target, String value) {
        target.append(value == null ? "" : value).append('\u001f');
    }

    private static String number(Double value) {
        return value == null ? "" : number(value.doubleValue());
    }

    private static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
