package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.data.DriverWebSessionRepository;
import com.snowops.model.DriverWebSession;
import com.snowops.model.WorkSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class DriverWebSessionService {
    public static final String COOKIE_NAME = "SNOWOPS_DRIVER_SESSION";
    private final DriverWebSessionRepository sessions;
    private final DriverLinkService links;
    private final SecureRandom random = new SecureRandom();
    private final long ttlHours;
    private final long cleanupRetentionDays;
    private final Duration lastSeenWriteInterval;

    public DriverWebSessionService(DriverWebSessionRepository sessions,
                                   DriverLinkService links,
                                   @Value("${snowops.driver-session.ttl-hours:24}") long ttlHours,
                                   @Value("${snowops.driver-session.cleanup-retention-days:7}") long cleanupRetentionDays,
                                   @Value("${snowops.driver-session.last-seen-write-interval-seconds:60}") long lastSeenWriteIntervalSeconds) {
        this.sessions = sessions;
        this.links = links;
        this.ttlHours = Math.max(1, ttlHours);
        this.cleanupRetentionDays = Math.max(1, cleanupRetentionDays);
        this.lastSeenWriteInterval = Duration.ofSeconds(Math.max(10, lastSeenWriteIntervalSeconds));
    }

    @Transactional
    public Exchange exchange(String driverLinkToken, String remoteAddr, String userAgent) {
        WorkSession workSession = links.resolveForUpdate(driverLinkToken);
        Instant now = Instant.now();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        DriverWebSession session = new DriverWebSession();
        session.setWorkSession(workSession);
        session.setTokenHash(sha256(raw));
        session.setCreatedAt(now);
        Instant linkExpiry = workSession.getDriverTokenExpiresAt();
        Instant configuredExpiry = now.plusSeconds(ttlHours * 3600);
        session.setExpiresAt(linkExpiry == null || configuredExpiry.isBefore(linkExpiry) ? configuredExpiry : linkExpiry);
        session.setLastSeenAt(now);
        session.setRemoteAddr(normalize(remoteAddr, 64));
        session.setUserAgentHash(userAgent == null ? null : sha256(userAgent));
        sessions.save(session);
        // The URL token is a one-time bootstrap credential. A new link must be issued for another device.
        links.revoke(workSession, now);
        return new Exchange(raw, workSession.getId(), session.getExpiresAt());
    }

    @Transactional
    public UUID resolveId(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) throw unavailable();
        Instant now = Instant.now();
        String tokenHash = sha256(rawToken);
        DriverWebSession session = sessions.activeByHash(tokenHash, now).orElseThrow(this::unavailable);
        // Heartbeats and GPS batches may arrive concurrently. Writing last_seen_at on
        // every request serialized them on one row without extending any security guarantee.
        if (session.getLastSeenAt().isBefore(now.minus(lastSeenWriteInterval))) {
            sessions.touchIfStale(tokenHash, now, now.minus(lastSeenWriteInterval));
        }
        return session.getWorkSession().getId();
    }

    @Scheduled(fixedDelayString = "${snowops.driver-session.cleanup-delay-ms:900000}",
        initialDelayString = "${snowops.driver-session.cleanup-initial-delay-ms:180000}")
    @Transactional
    public void cleanupExpiredSessions() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(cleanupRetentionDays));
        sessions.deleteExpiredOrRevokedBefore(cutoff, 1000);
    }

    @Transactional
    public void revokeForWorkSession(UUID workSessionId) {
        sessions.revokeForWorkSession(workSessionId, Instant.now());
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw DomainException.internal("SHA256_UNAVAILABLE", "Не удалось создать водительскую сессию.", exception);
        }
    }

    private String normalize(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private DomainException unavailable() {
        return DomainException.gone("DRIVER_SESSION_UNAVAILABLE", "Водительская сессия истекла или отозвана. Запросите новую ссылку.");
    }

    public record Exchange(String token, UUID workSessionId, Instant expiresAt) {}
}
