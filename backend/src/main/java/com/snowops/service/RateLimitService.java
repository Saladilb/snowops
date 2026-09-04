package com.snowops.service;

import com.snowops.common.DomainException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class RateLimitService {
    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final int MAX_LOCAL_KEYS = 10_000;
    private static final DefaultRedisScript<Long> INCREMENT_WITH_EXPIRY = new DefaultRedisScript<>("""
        local current = redis.call('INCR', KEYS[1])
        if current == 1 then
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
        end
        return current
        """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisFailureMode redisFailureMode;
    private final Map<String, Window> fallbackWindows = new ConcurrentHashMap<>();

    @Autowired
    public RateLimitService(ObjectProvider<StringRedisTemplate> redisProvider,
                            @Value("${snowops.rate-limit.redis-failure-mode:LOCAL_FALLBACK}") String redisFailureMode) {
        this.redis = redisProvider.getIfAvailable();
        try {
            this.redisFailureMode = RedisFailureMode.valueOf(redisFailureMode.trim().toUpperCase());
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Unsupported snowops.rate-limit.redis-failure-mode: " + redisFailureMode, exception);
        }
    }

    RateLimitService(ObjectProvider<StringRedisTemplate> redisProvider) {
        this(redisProvider, RedisFailureMode.LOCAL_FALLBACK.name());
    }

    public void check(String bucket, String key, int limit, Duration window) {
        checkOperational(bucket, key, limit, window);
    }

    public void checkStrict(String bucket, String key, int limit, Duration window) {
        check(bucket, key, limit, window, OutagePolicy.STRICT);
    }

    public void checkOperational(String bucket, String key, int limit, Duration window) {
        check(bucket, key, limit, window, OutagePolicy.LOCAL_DEGRADED);
    }

    private void check(String bucket, String key, int limit, Duration window, OutagePolicy outagePolicy) {
        if (limit <= 0 || key == null || key.isBlank()) return;
        if (window == null || window.isZero() || window.isNegative()) {
            throw DomainException.internal("RATE_LIMIT_CONFIGURATION_INVALID",
                "Некорректное окно ограничения запросов", null);
        }

        String normalizedKey = "snowops:rate:" + bucket + ':' + sha256(key);
        if (redis != null) {
            try {
                long ttlMillis = Math.max(1L, window.toMillis());
                Long count = redis.execute(INCREMENT_WITH_EXPIRY, List.of(normalizedKey), Long.toString(ttlMillis));
                if (count == null) {
                    throw new IllegalStateException("Redis rate-limit script returned no counter");
                }
                if (count > limit) throw tooManyRequests();
                return;
            } catch (DomainException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                if (mustFailClosed(outagePolicy)) {
                    log.error("Redis rate limiter unavailable; rejecting strict protected request for bucket {}", bucket, exception);
                    throw unavailable();
                }
                log.warn("Redis rate limiter unavailable; using strict local degraded limit for bucket {}: {}",
                    bucket, exception.getMessage());
            }
        } else if (mustFailClosed(outagePolicy)) {
            log.error("Redis rate limiter is not configured; rejecting strict protected request for bucket {}", bucket);
            throw unavailable();
        }
        int localLimit = redisFailureMode == RedisFailureMode.TIERED_FAIL_SECURE
            ? Math.max(1, (limit + 1) / 2)
            : limit;
        localCheck(normalizedKey, localLimit, window);
    }


    private boolean mustFailClosed(OutagePolicy outagePolicy) {
        if (redisFailureMode == RedisFailureMode.FAIL_CLOSED) return true;
        return redisFailureMode == RedisFailureMode.TIERED_FAIL_SECURE
            && outagePolicy == OutagePolicy.STRICT;
    }

    private void localCheck(String key, int limit, Duration window) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(window);
        Window current = fallbackWindows.compute(key, (ignored, existing) -> {
            if (existing == null || !existing.expiresAt().isAfter(now)) {
                return new Window(expiresAt, new AtomicInteger(1));
            }
            existing.count().incrementAndGet();
            return existing;
        });
        if (current.count().get() > limit) throw tooManyRequests();

        if (fallbackWindows.size() > MAX_LOCAL_KEYS) trimFallbackWindows(now);
    }

    private void trimFallbackWindows(Instant now) {
        synchronized (fallbackWindows) {
            fallbackWindows.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
            int excess = fallbackWindows.size() - MAX_LOCAL_KEYS;
            if (excess <= 0) return;
            fallbackWindows.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getValue().expiresAt()))
                .limit(excess)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(fallbackWindows::remove);
        }
    }

    int localKeyCount() { return fallbackWindows.size(); }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw DomainException.internal("RATE_LIMIT_HASH_UNAVAILABLE",
                "Не удалось подготовить ключ ограничения запросов", exception);
        }
    }

    private DomainException tooManyRequests() {
        return DomainException.tooManyRequests("RATE_LIMIT_EXCEEDED", "Слишком много запросов. Повторите попытку позже.");
    }

    private DomainException unavailable() {
        return DomainException.serviceUnavailable("RATE_LIMIT_BACKEND_UNAVAILABLE",
            "Защита от злоупотреблений временно недоступна. Повторите запрос позже.");
    }

    enum RedisFailureMode { LOCAL_FALLBACK, TIERED_FAIL_SECURE, FAIL_CLOSED }

    private enum OutagePolicy { STRICT, LOCAL_DEGRADED }

    private record Window(Instant expiresAt, AtomicInteger count) {}
}
