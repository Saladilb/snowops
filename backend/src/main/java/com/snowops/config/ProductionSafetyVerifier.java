package com.snowops.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import com.snowops.security.MetricsTokenFilter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;

@Component
public class ProductionSafetyVerifier implements ApplicationRunner {
    private final Environment environment;
    private final JdbcTemplate jdbcTemplate;
    private final String driverTokenSecret;
    private final String frontendOrigin;
    private final long driverLinkTtlHours;
    private final String reportHmacSecret;
    private final String telemetryHmacSecret;
    private final String idempotencyEncryptionSecret;
    private final String sensitiveDataEncryptionSecret;
    private final boolean trustForwardedFor;
    private final String trustedProxies;
    private final String webhookUrl;
    private final String webhookSecret;
    private final String telegramBotToken;
    private final String telegramBotUsername;
    private final String telegramWebhookSecret;
    private final String bootstrapAdminPasswordFile;
    private final PasswordEncoder passwordEncoder;
    private final MetricsTokenFilter metricsTokenFilter;
    private final String rateLimitRedisFailureMode;
    private final String releaseVersion;
    private final String releaseCommit;
    private final String sourceZipSha256;

    public ProductionSafetyVerifier(Environment environment,
                                    JdbcTemplate jdbcTemplate,
                                    @Value("${snowops.driver-token-secret}") String driverTokenSecret,
                                    @Value("${snowops.frontend-origin}") String frontendOrigin,
                                    @Value("${snowops.driver-link.ttl-hours:168}") long driverLinkTtlHours,
                                    @Value("${snowops.reports.hmac-secret:}") String reportHmacSecret,
                                    @Value("${snowops.telemetry.hmac-secret:}") String telemetryHmacSecret,
                                    @Value("${snowops.idempotency.encryption-secret:}") String idempotencyEncryptionSecret,
                                    @Value("${snowops.sensitive-data.encryption-secret:}") String sensitiveDataEncryptionSecret,
                                    @Value("${snowops.security.trust-forwarded-for:false}") boolean trustForwardedFor,
                                    @Value("${snowops.security.trusted-proxies:}") String trustedProxies,
                                    @Value("${snowops.notifications.webhook.url:}") String webhookUrl,
                                    @Value("${snowops.notifications.webhook.secret:}") String webhookSecret,
                                    @Value("${snowops.notifications.telegram.bot-token:}") String telegramBotToken,
                                    @Value("${snowops.notifications.telegram.bot-username:}") String telegramBotUsername,
                                    @Value("${snowops.notifications.telegram.webhook-secret:}") String telegramWebhookSecret,
                                    @Value("${snowops.bootstrap-admin-password-file:}") String bootstrapAdminPasswordFile,
                                    @Value("${snowops.rate-limit.redis-failure-mode:LOCAL_FALLBACK}") String rateLimitRedisFailureMode,
                                    @Value("${snowops.release.version:}") String releaseVersion,
                                    @Value("${snowops.release.commit:}") String releaseCommit,
                                    @Value("${snowops.release.source-zip-sha256:}") String sourceZipSha256,
                                    PasswordEncoder passwordEncoder,
                                    MetricsTokenFilter metricsTokenFilter) {
        this.environment = environment;
        this.jdbcTemplate = jdbcTemplate;
        this.driverTokenSecret = driverTokenSecret;
        this.frontendOrigin = frontendOrigin;
        this.driverLinkTtlHours = driverLinkTtlHours;
        this.reportHmacSecret = reportHmacSecret;
        this.telemetryHmacSecret = telemetryHmacSecret;
        this.idempotencyEncryptionSecret = idempotencyEncryptionSecret;
        this.sensitiveDataEncryptionSecret = sensitiveDataEncryptionSecret;
        this.trustForwardedFor = trustForwardedFor;
        this.trustedProxies = trustedProxies;
        this.webhookUrl = webhookUrl;
        this.webhookSecret = webhookSecret;
        this.telegramBotToken = telegramBotToken == null ? "" : telegramBotToken.trim();
        this.telegramBotUsername = telegramBotUsername == null ? "" : telegramBotUsername.trim();
        this.telegramWebhookSecret = telegramWebhookSecret == null ? "" : telegramWebhookSecret.trim();
        this.bootstrapAdminPasswordFile = bootstrapAdminPasswordFile;
        this.passwordEncoder = passwordEncoder;
        this.metricsTokenFilter = metricsTokenFilter;
        this.rateLimitRedisFailureMode = rateLimitRedisFailureMode;
        this.releaseVersion = releaseVersion;
        this.releaseCommit = releaseCommit;
        this.sourceZipSha256 = sourceZipSha256;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean prod = Arrays.stream(environment.getActiveProfiles()).anyMatch("prod"::equalsIgnoreCase);
        if (!prod) {
            return;
        }
        Integer unsafeUsers = unsafeUserCount();
        if (unsafeUsers != null && unsafeUsers > 0) {
            bootstrapAdminPassword();
            unsafeUsers = unsafeUserCount();
        }
        if (unsafeUsers != null && unsafeUsers > 0) {
            throw new IllegalStateException("В production запрещены demo/noop-пароли. Задайте безопасный файл первичного пароля администратора.");
        }
        if (driverTokenSecret == null || driverTokenSecret.length() < 32 || driverTokenSecret.contains("local-development")
            || driverTokenSecret.contains("change-this-secret")) {
            throw new IllegalStateException("SNOWOPS_DRIVER_TOKEN_SECRET должен быть стойким production-секретом");
        }
        if (!frontendOrigin.startsWith("https://") || frontendOrigin.startsWith("http://localhost")
            || frontendOrigin.startsWith("http://127.0.0.1")) {
            throw new IllegalStateException("SNOWOPS_FRONTEND_ORIGIN должен содержать реальный HTTPS-адрес production");
        }
        if (driverLinkTtlHours > 48) {
            throw new IllegalStateException("В production срок водительской ссылки должен быть не больше 48 часов");
        }
        requireStrongSecret(reportHmacSecret, "SNOWOPS_REPORT_HMAC_SECRET");
        requireStrongSecret(telemetryHmacSecret, "SNOWOPS_TELEMETRY_HMAC_SECRET");
        requireStrongSecret(idempotencyEncryptionSecret, "SNOWOPS_IDEMPOTENCY_ENCRYPTION_SECRET");
        requireStrongSecret(sensitiveDataEncryptionSecret, "SNOWOPS_SENSITIVE_DATA_ENCRYPTION_SECRET");
        if (!metricsTokenFilter.configured()) {
            throw new IllegalStateException("SNOWOPS_METRICS_TOKEN_FILE или SNOWOPS_METRICS_BEARER_TOKEN обязателен в production");
        }
        if (!"TIERED_FAIL_SECURE".equalsIgnoreCase(rateLimitRedisFailureMode)
            && !"FAIL_CLOSED".equalsIgnoreCase(rateLimitRedisFailureMode)) {
            throw new IllegalStateException(
                "Production rate limiting должен работать в режиме TIERED_FAIL_SECURE или полном FAIL_CLOSED");
        }
        if (!ReleaseIdentity.RELEASE.equals(releaseVersion)) {
            throw new IllegalStateException("SNOWOPS_RELEASE_VERSION должен совпадать с release " + ReleaseIdentity.RELEASE);
        }
        if (releaseCommit == null || !releaseCommit.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})")) {
            throw new IllegalStateException("SNOWOPS_RELEASE_COMMIT должен содержать проверяемый commit hash");
        }
        if (sourceZipSha256 == null || !sourceZipSha256.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalStateException("SNOWOPS_SOURCE_ZIP_SHA256 должен содержать SHA-256 исходного release ZIP");
        }
        if (Set.of(driverTokenSecret, reportHmacSecret, telemetryHmacSecret, idempotencyEncryptionSecret, sensitiveDataEncryptionSecret).size() != 5) {
            throw new IllegalStateException("Production-секреты водительских ссылок, отчётов, телеметрии, идемпотентности и чувствительных данных должны быть независимыми");
        }
        if (trustForwardedFor && (trustedProxies == null || trustedProxies.isBlank())) {
            throw new IllegalStateException("При доверии X-Forwarded-For обязательно задайте SNOWOPS_TRUSTED_PROXIES");
        }
        if (webhookUrl != null && !webhookUrl.isBlank()) {
            if (!webhookUrl.startsWith("https://")) {
                throw new IllegalStateException("SNOWOPS_WEBHOOK_URL в production должен использовать HTTPS");
            }
            requireStrongSecret(webhookSecret, "SNOWOPS_WEBHOOK_SECRET");
        }
        boolean telegramPartiallyConfigured = !telegramBotToken.isBlank() || !telegramBotUsername.isBlank()
            || !telegramWebhookSecret.isBlank();
        if (telegramPartiallyConfigured) {
            if (telegramBotToken.isBlank() || telegramBotUsername.isBlank() || telegramWebhookSecret.isBlank()) {
                throw new IllegalStateException("Telegram pairing требует одновременно SNOWOPS_TELEGRAM_BOT_TOKEN, SNOWOPS_TELEGRAM_BOT_USERNAME и SNOWOPS_TELEGRAM_WEBHOOK_SECRET");
            }
            if (!telegramBotToken.matches("[0-9]{6,15}:[A-Za-z0-9_-]{30,80}")) {
                throw new IllegalStateException("SNOWOPS_TELEGRAM_BOT_TOKEN имеет некорректный формат");
            }
            String normalizedUsername = telegramBotUsername.startsWith("@") ? telegramBotUsername.substring(1) : telegramBotUsername;
            if (!normalizedUsername.matches("[A-Za-z0-9_]{5,32}")) {
                throw new IllegalStateException("SNOWOPS_TELEGRAM_BOT_USERNAME имеет некорректный формат");
            }
            requireStrongSecret(telegramWebhookSecret, "SNOWOPS_TELEGRAM_WEBHOOK_SECRET");
        }
    }

    private Integer unsafeUserCount() {
        return jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM user_accounts
            WHERE active = true
              AND (password_hash LIKE '{noop}%'
                   OR password_hash = '{noop}snowops-demo'
                   OR lower(username) = 'admin' AND password_hash LIKE '%snowops-demo%')
            """, Integer.class);
    }

    private void bootstrapAdminPassword() {
        if (bootstrapAdminPasswordFile == null || bootstrapAdminPasswordFile.isBlank()) {
            return;
        }
        Path path = Path.of(bootstrapAdminPasswordFile).toAbsolutePath().normalize();
        final String password;
        try {
            password = Files.readString(path).strip();
        } catch (IOException exception) {
            throw new IllegalStateException("Не удалось прочитать файл первичного пароля администратора: " + path, exception);
        }
        if (password.length() < 16 || password.length() > 256 || password.equalsIgnoreCase("snowops-demo")) {
            throw new IllegalStateException("Первичный пароль администратора должен содержать 16–256 символов и не быть demo-паролем.");
        }
        int updated = jdbcTemplate.update("""
            UPDATE user_accounts
            SET password_hash = ?, failed_attempts = 0, locked_until = NULL
            WHERE lower(username) = 'admin' AND active = true AND password_hash LIKE '{noop}%'
            """, passwordEncoder.encode(password));
        if (updated != 1) {
            throw new IllegalStateException("Не удалось безопасно заменить первичный пароль demo-администратора.");
        }
    }

    private void requireStrongSecret(String value, String name) {
        if (value == null || value.length() < 48 || value.contains("change-me") || value.contains("local-")) {
            throw new IllegalStateException(name + " должен содержать независимый стойкий production-секрет длиной не менее 48 символов");
        }
    }
}
