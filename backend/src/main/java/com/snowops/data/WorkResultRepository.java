package com.snowops.data;

import com.snowops.common.DomainEnums.EvidenceStatus;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.model.AuditEvent;
import com.snowops.model.CostCalculation;
import com.snowops.model.EvidenceMedia;
import com.snowops.model.Report;
import com.snowops.model.ReportSnapshotDocument;
import com.snowops.model.SegmentCoverage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WorkResultRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public List<AuditEvent> auditEventsForSession(UUID sessionId) {
        return auditEventsForSession(sessionId, 500);
    }

    public List<AuditEvent> auditEventsForSession(UUID sessionId, int limit) {
        return entityManager.createQuery(
                "select e from AuditEvent e where e.workSession.id = :sessionId order by e.createdAt desc", AuditEvent.class)
            .setParameter("sessionId", sessionId).setMaxResults(limit).getResultList();
    }

    public List<AuditEvent> auditEventsForSettlement(UUID settlementId, int limit) {
        return entityManager.createQuery(
                "select e from AuditEvent e where e.settlement.id = :settlementId order by e.createdAt desc", AuditEvent.class)
            .setParameter("settlementId", settlementId).setMaxResults(limit).getResultList();
    }

    public List<EvidenceMedia> evidence(UUID sessionId) {
        return evidence(sessionId, 250);
    }

    public List<EvidenceMedia> evidence(UUID sessionId, int limit) {
        return entityManager.createQuery(
                "select e from EvidenceMedia e left join fetch e.roadSegment where e.workSession.id = :sessionId order by e.capturedAt desc",
                EvidenceMedia.class)
            .setParameter("sessionId", sessionId).setMaxResults(limit).getResultList();
    }

    public List<EvidenceMedia> publicEvidence(UUID sessionId, int limit) {
        return entityManager.createQuery(
                "select e from EvidenceMedia e left join fetch e.roadSegment where e.workSession.id = :sessionId " +
                    "and e.status = :approved and e.publicVisible = true and e.expiresAt > :now order by e.capturedAt desc",
                EvidenceMedia.class)
            .setParameter("sessionId", sessionId).setParameter("approved", EvidenceStatus.APPROVED)
            .setParameter("now", Instant.now()).setMaxResults(limit).getResultList();
    }

    public List<EvidenceMedia> publicEvidenceForSnapshot(UUID sessionId) {
        return entityManager.createQuery(
                "select e from EvidenceMedia e left join fetch e.roadSegment where e.workSession.id = :sessionId " +
                    "and e.status = :approved and e.publicVisible = true and e.expiresAt > :now order by e.capturedAt desc",
                EvidenceMedia.class)
            .setParameter("sessionId", sessionId).setParameter("approved", EvidenceStatus.APPROVED)
            .setParameter("now", Instant.now()).getResultList();
    }

    public Optional<EvidenceMedia> evidenceBySha(UUID sessionId, String sha256) {
        return entityManager.createQuery(
                "select e from EvidenceMedia e where e.workSession.id = :sessionId and e.sha256 = :sha256", EvidenceMedia.class)
            .setParameter("sessionId", sessionId).setParameter("sha256", sha256).getResultStream().findFirst();
    }

    public void lockEvidenceDedup(UUID sessionId, String sha256) {
        entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(cast(:dedupKey as text), 0))")
            .setParameter("dedupKey", sessionId + ":" + sha256).getSingleResult();
    }

    public int evidenceCount(UUID sessionId) {
        return entityManager.createQuery(
                "select count(e) from EvidenceMedia e where e.workSession.id = :sessionId and e.status <> :expired", Long.class)
            .setParameter("sessionId", sessionId).setParameter("expired", EvidenceStatus.EXPIRED)
            .getSingleResult().intValue();
    }

    public Optional<SegmentCoverage> coverage(UUID sessionId, UUID roadId) {
        return entityManager.createQuery(
                "select c from SegmentCoverage c where c.workSession.id = :sessionId and c.roadSegment.id = :roadId",
                SegmentCoverage.class)
            .setParameter("sessionId", sessionId).setParameter("roadId", roadId).getResultStream().findFirst();
    }

    public List<SegmentCoverage> coverages(UUID sessionId) {
        return entityManager.createQuery(
                "select c from SegmentCoverage c join fetch c.roadSegment where c.workSession.id = :sessionId order by c.roadSegment.name",
                SegmentCoverage.class)
            .setParameter("sessionId", sessionId).getResultList();
    }

    public Optional<CostCalculation> cost(UUID sessionId) {
        return entityManager.createQuery(
                "select c from CostCalculation c where c.workSession.id = :sessionId", CostCalculation.class)
            .setParameter("sessionId", sessionId).getResultStream().findFirst();
    }

    public Map<UUID, CostCalculation> costs(Collection<UUID> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) return Map.of();
        return entityManager.createQuery(
                "select c from CostCalculation c where c.workSession.id in :sessionIds", CostCalculation.class)
            .setParameter("sessionIds", sessionIds)
            .getResultList().stream()
            .collect(Collectors.toMap(value -> value.getWorkSession().getId(), value -> value));
    }


    public Optional<Report> report(UUID sessionId, ReportType type) {
        return entityManager.createQuery("""
                select r from Report r
                where r.workSession.id = :sessionId and r.type = :type
                  and r.status in :activeStatuses
                  and r.replacedByReport is null and r.revokedAt is null
                order by r.revision desc
                """, Report.class)
            .setParameter("sessionId", sessionId).setParameter("type", type)
            .setParameter("activeStatuses", List.of(ReportStatus.DRAFT, ReportStatus.PUBLISHED))
            .setMaxResults(1).getResultStream().findFirst();
    }

    public List<Report> reportHistory(UUID sessionId) {
        return reportHistory(sessionId, 100);
    }

    public List<Report> reportHistory(UUID sessionId, int limit) {
        return entityManager.createQuery("""
                select r from Report r
                where r.workSession.id = :sessionId
                order by r.revision desc, r.type
                """, Report.class)
            .setParameter("sessionId", sessionId).setMaxResults(limit).getResultList();
    }

    public Optional<Report> latestReportIncludingRevoked(UUID sessionId, ReportType type) {
        return entityManager.createQuery("""
                select r from Report r where r.workSession.id = :sessionId and r.type = :type
                order by r.revision desc
                """, Report.class)
            .setParameter("sessionId", sessionId).setParameter("type", type)
            .setMaxResults(1).getResultStream().findFirst();
    }

    public List<Report> reportsForRevision(UUID sessionId, int revision) {
        return entityManager.createQuery("""
                select r from Report r where r.workSession.id = :sessionId and r.revision = :revision
                order by r.type
                """, Report.class)
            .setParameter("sessionId", sessionId).setParameter("revision", revision).getResultList();
    }

    public Optional<ReportSnapshotDocument> latestSnapshot(UUID sessionId) {
        return entityManager.createQuery("""
                select s from ReportSnapshotDocument s where s.workSession.id = :sessionId order by s.revision desc
                """, ReportSnapshotDocument.class)
            .setParameter("sessionId", sessionId).setMaxResults(1).getResultStream().findFirst();
    }
}
