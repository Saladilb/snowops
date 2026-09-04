package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReportRetentionService {
    @PersistenceContext private EntityManager entityManager;
    private final SnowOpsRepository repository;
    private final SeasonAggregateService seasonAggregates;
    private final AuditService auditService;
    private final int batchSize;

    public ReportRetentionService(SnowOpsRepository repository,
                                  SeasonAggregateService seasonAggregates,
                                  AuditService auditService,
                                  @Value("${snowops.report-retention.batch-size:250}") int batchSize) {
        this.repository = repository;
        this.seasonAggregates = seasonAggregates;
        this.auditService = auditService;
        this.batchSize = Math.max(1, Math.min(batchSize, 5000));
    }

    @Scheduled(fixedDelayString = "${snowops.report-retention.cleanup-delay-ms:21600000}",
        initialDelayString = "${snowops.report-retention.cleanup-initial-delay-ms:180000}")
    @Transactional
    public void archiveExpiredPublicReports() {
        Instant now = Instant.now();
        @SuppressWarnings("unchecked")
        List<Object[]> archived = entityManager.createNativeQuery("""
            WITH candidates AS (
                SELECT r.id, w.settlement_id
                  FROM reports r
                  JOIN work_sessions w ON w.id = r.work_session_id
                  JOIN settlements s ON s.id = w.settlement_id
                 WHERE r.status = 'PUBLISHED' AND r.type = 'PUBLIC'
                   AND r.published_at IS NOT NULL
                   AND r.published_at < (:now - (greatest(s.report_retention_days, 1) || ' days')::interval)
                 ORDER BY r.published_at
                 FOR UPDATE OF r SKIP LOCKED
                 LIMIT :limit
            ), archived AS (
                UPDATE reports r
                   SET status = 'ARCHIVED', archived_at = :now,
                       archive_reason = 'Автоматически скрыт с публичного доступа по политике хранения посёлка'
                  FROM candidates c
                 WHERE r.id = c.id
                RETURNING c.settlement_id
            )
            SELECT settlement_id, count(*) FROM archived GROUP BY settlement_id
            """).setParameter("now", now).setParameter("limit", batchSize).getResultList();

        for (Object[] row : archived) {
            UUID settlementId = (UUID) row[0];
            int count = ((Number) row[1]).intValue();
            Settlement settlement = repository.require(Settlement.class, settlementId);
            seasonAggregates.recalculateCurrent(settlementId);
            auditService.settlement(settlement, AuditEventType.RETENTION_APPLIED, "report-retention-job", "SYSTEM",
                "Скрыто публичных отчётов по сроку хранения: " + count + ". Исторические снимки сохранены.");
        }
    }
}
