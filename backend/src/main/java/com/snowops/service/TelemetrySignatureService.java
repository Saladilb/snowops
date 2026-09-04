package com.snowops.service;

import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.web.ApiModels.GpsPointInput;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

@Service
public class TelemetrySignatureService {
    private final byte[] secret;
    private final boolean requiredForTrustedSources;

    public TelemetrySignatureService(
        @Value("${snowops.telemetry.hmac-secret:${SNOWOPS_DRIVER_TOKEN_SECRET:local-development-secret-change-me}}") String secret,
        @Value("${snowops.telemetry.require-signature-for-trusted-sources:true}") boolean requiredForTrustedSources) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.requiredForTrustedSources = requiredForTrustedSources;
    }

    public Boolean verify(GpsPointSource serverSource, GpsPointInput input) {
        if (serverSource == GpsPointSource.BROWSER) return null;
        if (input.signature() == null || input.signature().isBlank()) return !requiredForTrustedSources;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            String canonical = String.join("|",
                value(input.deviceId()), value(input.sequenceNumber()), value(input.recordedAt()),
                Double.toString(input.lat()), Double.toString(input.lon()), value(input.accuracyM()), value(input.speedMps()));
            byte[] expected = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            byte[] supplied = HexFormat.of().parseHex(input.signature().trim().toLowerCase());
            return java.security.MessageDigest.isEqual(expected, supplied);
        } catch (Exception exception) {
            return false;
        }
    }

    private String value(Object value) { return value == null ? "" : value.toString(); }
}
