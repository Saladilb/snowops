package com.snowops.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.ApplicationArguments;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.snowops.security.MetricsTokenFilter;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductionSafetyVerifierTest {
    @TempDir
    Path tempDir;

    @Test
    void freshProductionDatabaseReplacesOnlyUnsafeDemoAdminFromMountedSecret() throws Exception {
        Environment environment = mock(Environment.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        Path passwordFile = tempDir.resolve("admin-password");
        Files.writeString(passwordFile, "unique-production-password-1234\n");
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(1, 0);
        when(encoder.encode("unique-production-password-1234")).thenReturn("{bcrypt}encoded");
        when(jdbc.update(anyString(), eq("{bcrypt}encoded"))).thenReturn(1);

        verifier(environment, jdbc, encoder, passwordFile.toString()).run(mock(ApplicationArguments.class));

        verify(encoder).encode("unique-production-password-1234");
        verify(jdbc).update(anyString(), eq("{bcrypt}encoded"));
    }

    @Test
    void productionFailsClosedWhenUnsafeUserExistsWithoutBootstrapSecret() {
        Environment environment = mock(Environment.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(1, 1);

        assertThatThrownBy(() -> verifier(environment, jdbc, encoder, "").run(mock(ApplicationArguments.class)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("первичного пароля");
    }

    private ProductionSafetyVerifier verifier(Environment environment, JdbcTemplate jdbc,
                                                PasswordEncoder encoder, String passwordFile) {
        MetricsTokenFilter metrics = mock(MetricsTokenFilter.class);
        when(metrics.configured()).thenReturn(true);
        return new ProductionSafetyVerifier(environment, jdbc,
            "driver-secret-000000000000000000000000000000000000000000000000",
            "https://snowops.example", 24,
            "report-secret-000000000000000000000000000000000000000000000000",
            "telemetry-secret-0000000000000000000000000000000000000000000000",
            "idempotency-secret-00000000000000000000000000000000000000000000",
            true, "172.16.0.0/12", "", "", passwordFile,
            "TIERED_FAIL_SECURE", "30", "abcdef1234567890abcdef1234567890abcdef12", "0".repeat(64), encoder, metrics);
    }
}
