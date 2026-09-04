package com.snowops.data;

import com.snowops.model.DriverWebSession;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class DriverWebSessionRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public DriverWebSession save(DriverWebSession value) {
        entityManager.persist(value);
        return value;
    }

    public Optional<DriverWebSession> activeByHash(String tokenHash, Instant now) {
        return entityManager.createQuery("""
                select s from DriverWebSession s join fetch s.workSession
                where s.tokenHash = :tokenHash and s.revokedAt is null and s.expiresAt > :now
                """, DriverWebSession.class)
            .setParameter("tokenHash", tokenHash).setParameter("now", now)
            .getResultStream().findFirst();
    }

    public int touchIfStale(String tokenHash, Instant now, Instant staleBefore) {
        return entityManager.createQuery("""
                update DriverWebSession s set s.lastSeenAt = :now
                where s.tokenHash = :tokenHash and s.revokedAt is null and s.expiresAt > :now
                  and s.lastSeenAt < :staleBefore
                """)
            .setParameter("tokenHash", tokenHash).setParameter("now", now)
            .setParameter("staleBefore", staleBefore).executeUpdate();
    }

    public int deleteExpiredOrRevokedBefore(Instant cutoff, int limit) {
        return entityManager.createNativeQuery("""
                WITH candidates AS (
                    SELECT id FROM driver_web_sessions
                    WHERE expires_at < :cutoff OR (revoked_at IS NOT NULL AND revoked_at < :cutoff)
                    ORDER BY COALESCE(revoked_at, expires_at)
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                )
                DELETE FROM driver_web_sessions s USING candidates c WHERE s.id = c.id
                """).setParameter("cutoff", cutoff).setParameter("limit", limit).executeUpdate();
    }

    public int revokeForWorkSession(UUID sessionId, Instant revokedAt) {
        return entityManager.createQuery("""
                update DriverWebSession s set s.revokedAt = :revokedAt
                where s.workSession.id = :sessionId and s.revokedAt is null
                """)
            .setParameter("sessionId", sessionId).setParameter("revokedAt", revokedAt).executeUpdate();
    }
}
