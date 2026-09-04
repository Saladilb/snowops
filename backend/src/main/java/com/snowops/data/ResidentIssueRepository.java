package com.snowops.data;

import com.snowops.common.DomainEnums.ResidentIssueStatus;
import com.snowops.common.DomainEnums.ResidentIssueType;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.model.ResidentIssue;
import com.snowops.model.WorkSession;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ResidentIssueRepository {
    private static final List<ResidentIssueStatus> OPEN = List.of(
        ResidentIssueStatus.NEW, ResidentIssueStatus.CONFIRMED,
        ResidentIssueStatus.PLANNED, ResidentIssueStatus.IN_PROGRESS);
    private static final List<ResidentIssueStatus> PUBLIC_VISIBLE = List.of(
        ResidentIssueStatus.CONFIRMED, ResidentIssueStatus.PLANNED, ResidentIssueStatus.IN_PROGRESS);

    @PersistenceContext
    private EntityManager entityManager;

    public ResidentIssue requireForUpdate(UUID id) {
        ResidentIssue issue = entityManager.find(ResidentIssue.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (issue == null) throw DomainException.notFound("RESIDENT_ISSUE_NOT_FOUND", "Обращение жителя не найдено.");
        return issue;
    }

    public Optional<ResidentIssue> byPublicCode(String code) {
        return entityManager.createQuery("select i from ResidentIssue i where i.publicCode = :code", ResidentIssue.class)
            .setParameter("code", code).getResultStream().findFirst();
    }

    public Optional<ResidentIssue> duplicateForUpdate(UUID settlementId, UUID roadId,
                                                       ResidentIssueType type, Instant createdAfter) {
        return entityManager.createQuery("""
                select i from ResidentIssue i
                where i.settlement.id = :settlementId and i.roadSegment.id = :roadId
                  and i.type = :type and i.status in :statuses and i.createdAt >= :createdAfter
                order by i.createdAt desc
                """, ResidentIssue.class)
            .setParameter("settlementId", settlementId)
            .setParameter("roadId", roadId)
            .setParameter("type", type)
            .setParameter("statuses", OPEN)
            .setParameter("createdAfter", createdAfter)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setMaxResults(1).getResultStream().findFirst();
    }


    public Optional<WorkSession> latestRelevantSession(UUID settlementId, UUID roadId, Instant recentAfter) {
        return entityManager.createQuery("""
                select w from WorkSession w
                where w.settlement.id = :settlementId
                  and w.status in :statuses
                  and (w.operation.seasonBudget.status = :activeSeason
                       or coalesce(w.endedAt, w.createdAt) >= :recentAfter)
                  and exists (
                    select scope.id from WorkSessionRoadScope scope
                    where scope.workSession.id = w.id and scope.roadSegment.id = :roadId
                  )
                order by case when w.operation.seasonBudget.status = :activeSeason then 0 else 1 end,
                    coalesce(w.endedAt, w.createdAt) desc,
                    case w.status
                        when :published then 0
                        when :reviewed then 1
                        when :completed then 2
                        else 3
                    end
                """, WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setParameter("roadId", roadId)
            .setParameter("statuses", List.of(
                WorkSessionStatus.PUBLISHED, WorkSessionStatus.REVIEWED, WorkSessionStatus.COMPLETED))
            .setParameter("activeSeason", com.snowops.common.DomainEnums.SeasonStatus.ACTIVE)
            .setParameter("recentAfter", recentAfter)
            .setParameter("published", WorkSessionStatus.PUBLISHED)
            .setParameter("reviewed", WorkSessionStatus.REVIEWED)
            .setParameter("completed", WorkSessionStatus.COMPLETED)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public boolean publishedSessionExists(UUID settlementId) {
        return entityManager.createQuery("""
                select count(w) from WorkSession w
                where w.settlement.id = :settlementId and w.status = :published
                  and exists (
                    select r.id from Report r
                    where r.workSession.id = w.id and r.type = :publicType and r.status = :reportPublished
                      and r.replacedByReport is null and r.revokedAt is null
                  )
                """, Long.class)
            .setParameter("settlementId", settlementId)
            .setParameter("published", WorkSessionStatus.PUBLISHED)
            .setParameter("publicType", com.snowops.common.DomainEnums.ReportType.PUBLIC)
            .setParameter("reportPublished", com.snowops.common.DomainEnums.ReportStatus.PUBLISHED)
            .getSingleResult() > 0;
    }

    public Optional<ResidentIssue> byRepeatSessionForUpdate(UUID sessionId) {
        return entityManager.createQuery("""
                select i from ResidentIssue i
                where i.repeatSession.id = :sessionId
                """, ResidentIssue.class)
            .setParameter("sessionId", sessionId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public List<ResidentIssue> list(UUID settlementId, int limit) {
        return entityManager.createQuery("""
                select i from ResidentIssue i
                left join fetch i.roadSegment
                left join fetch i.linkedWorkSession
                left join fetch i.repeatSession
                where i.settlement.id = :settlementId
                order by case i.status when :newStatus then 0 when :confirmed then 1 when :planned then 2
                    when :inProgress then 3 else 4 end, i.updatedAt desc
                """, ResidentIssue.class)
            .setParameter("settlementId", settlementId)
            .setParameter("newStatus", ResidentIssueStatus.NEW)
            .setParameter("confirmed", ResidentIssueStatus.CONFIRMED)
            .setParameter("planned", ResidentIssueStatus.PLANNED)
            .setParameter("inProgress", ResidentIssueStatus.IN_PROGRESS)
            .setMaxResults(limit).getResultList();
    }

    public List<ResidentIssue> publicOpen(UUID settlementId, int limit) {
        return entityManager.createQuery("""
                select i from ResidentIssue i left join fetch i.roadSegment
                where i.settlement.id = :settlementId and i.status in :statuses
                order by i.supportCount desc, i.updatedAt desc
                """, ResidentIssue.class)
            .setParameter("settlementId", settlementId)
            .setParameter("statuses", PUBLIC_VISIBLE)
            .setMaxResults(limit).getResultList();
    }
}
