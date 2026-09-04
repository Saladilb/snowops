package com.snowops.data;

import com.snowops.data.TrackingRecords.PauseInterval;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TrackingPauseRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public boolean hasOpenPause(UUID sessionId) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM work_session_pauses
                WHERE work_session_id = :sessionId AND ended_at IS NULL
                """).setParameter("sessionId", sessionId).getSingleResult();
        return count.longValue() > 0;
    }

    public void openPause(UUID sessionId, Instant startedAt) {
        if (hasOpenPause(sessionId)) return;
        entityManager.createNativeQuery("""
                INSERT INTO work_session_pauses(id, work_session_id, started_at, created_at)
                VALUES (:id, :sessionId, :startedAt, now())
                """).setParameter("id", UUID.randomUUID()).setParameter("sessionId", sessionId)
            .setParameter("startedAt", startedAt).executeUpdate();
    }

    public void closeOpenPause(UUID sessionId, Instant endedAt) {
        entityManager.createNativeQuery("""
                UPDATE work_session_pauses SET ended_at = :endedAt
                WHERE work_session_id = :sessionId AND ended_at IS NULL AND started_at <= :endedAt
                """).setParameter("sessionId", sessionId).setParameter("endedAt", endedAt).executeUpdate();
    }

    public Optional<Instant> latestClosedPauseEnd(UUID sessionId) {
        Object value = entityManager.createNativeQuery("""
                SELECT max(ended_at) FROM work_session_pauses
                WHERE work_session_id = :sessionId AND ended_at IS NOT NULL
                """).setParameter("sessionId", sessionId).getSingleResult();
        return value == null ? Optional.empty() : Optional.of(toInstant(value));
    }

    public boolean timestampInsidePause(UUID sessionId, Instant timestamp) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM work_session_pauses
                WHERE work_session_id = :sessionId AND :timestamp >= started_at
                  AND (ended_at IS NULL OR :timestamp <= ended_at)
                """).setParameter("sessionId", sessionId).setParameter("timestamp", timestamp).getSingleResult();
        return count.longValue() > 0;
    }

    public boolean intervalOverlapsPause(UUID sessionId, Instant startedAt, Instant endedAt) {
        Number count = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM work_session_pauses
                WHERE work_session_id = :sessionId
                  AND started_at <= :endedAt
                  AND (ended_at IS NULL OR ended_at >= :startedAt)
                """).setParameter("sessionId", sessionId).setParameter("startedAt", startedAt)
            .setParameter("endedAt", endedAt).getSingleResult();
        return count.longValue() > 0;
    }

    @SuppressWarnings("unchecked")
    public List<PauseInterval> pauseIntervals(UUID sessionId) {
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT started_at, ended_at FROM work_session_pauses
                WHERE work_session_id = :sessionId ORDER BY started_at
                """).setParameter("sessionId", sessionId).getResultList();
        return rows.stream().map(row -> new PauseInterval(toInstant(row[0]), row[1] == null ? null : toInstant(row[1]))).toList();
    }

    private Instant toInstant(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offsetDateTime) return offsetDateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        throw new IllegalStateException("Unsupported database timestamp: " + value);
    }
}
