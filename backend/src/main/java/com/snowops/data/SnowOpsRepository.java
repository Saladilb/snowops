package com.snowops.data;

import com.snowops.common.DomainEnums.ReportType;
import com.snowops.common.DomainEnums.ReportStatus;
import com.snowops.common.DomainException;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.model.BaseEntity;
import com.snowops.model.CleaningPlan;
import com.snowops.model.CleaningPlanSegment;
import com.snowops.model.Contractor;
import com.snowops.model.Organization;
import com.snowops.model.RoadSegment;
import com.snowops.model.Settlement;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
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
public class SnowOpsRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public <T> T require(Class<T> type, UUID id) {
        T value = entityManager.find(type, id);
        if (value == null) {
            throw DomainException.notFound("RESOURCE_NOT_FOUND", "Объект " + type.getSimpleName() + " не найден.");
        }
        return value;
    }

    public <T> T requireForUpdate(Class<T> type, UUID id) {
        T value = entityManager.find(type, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) {
            throw DomainException.notFound("RESOURCE_NOT_FOUND", "Объект " + type.getSimpleName() + " не найден.");
        }
        return value;
    }

    public WorkSession requireWorkSessionForUpdate(UUID id) {
        WorkSession value = entityManager.find(WorkSession.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) {
            throw DomainException.notFound("WORK_SESSION_NOT_FOUND", "Выезд не найден.");
        }
        return value;
    }

    public Settlement requireSettlementForUpdate(UUID id) {
        Settlement value = entityManager.find(Settlement.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) {
            throw DomainException.notFound("SETTLEMENT_NOT_FOUND", "Посёлок не найден.");
        }
        return value;
    }

    public <T extends BaseEntity> T save(T entity) {
        if (entity.getId() == null) {
            entityManager.persist(entity);
        }
        return entity;
    }

    public void delete(BaseEntity entity) {
        entityManager.remove(entity);
    }

    public void flush() {
        entityManager.flush();
    }

    public Optional<Organization> firstOrganization() {
        return entityManager.createQuery("select o from Organization o order by o.createdAt", Organization.class)
            .setMaxResults(1)
            .getResultStream()
            .findFirst();
    }

    public List<Settlement> settlements() {
        return entityManager.createQuery("select s from Settlement s order by s.name", Settlement.class).getResultList();
    }

    public boolean settlementHasSessions(UUID settlementId) {
        return entityManager.createQuery(
                "select count(w) from WorkSession w where w.settlement.id = :settlementId", Long.class)
            .setParameter("settlementId", settlementId)
            .getSingleResult() > 0;
    }

    public Optional<Settlement> settlementBySlug(String slug) {
        return entityManager.createQuery("select s from Settlement s where s.publicSlug = :slug", Settlement.class)
            .setParameter("slug", slug)
            .getResultStream()
            .findFirst();
    }

    public List<RoadSegment> roads(UUID settlementId) {
        return entityManager.createQuery(
                "select r from RoadSegment r where r.settlement.id = :settlementId order by r.priority, r.name",
                RoadSegment.class)
            .setParameter("settlementId", settlementId)
            .getResultList();
    }

    public boolean roadHasHistory(UUID roadId) {
        RoadSegment road = require(RoadSegment.class, roadId);
        long coverage = entityManager.createQuery(
                "select count(c) from SegmentCoverage c where c.roadSegment.id = :roadId", Long.class)
            .setParameter("roadId", roadId).getSingleResult();
        long evidence = entityManager.createQuery(
                "select count(e) from EvidenceMedia e where e.roadSegment.id = :roadId", Long.class)
            .setParameter("roadId", roadId).getSingleResult();
        long referencedSessions = entityManager.createQuery("""
                select count(w) from WorkSession w
                where w.settlement.id = :settlementId
                  and (w.cleaningPlan is null or w.cleaningPlan.id in (
                    select ps.plan.id from CleaningPlanSegment ps where ps.roadSegment.id = :roadId
                  ))
                """, Long.class)
            .setParameter("settlementId", road.getSettlement().getId())
            .setParameter("roadId", roadId)
            .getSingleResult();
        return coverage > 0 || evidence > 0 || referencedSessions > 0;
    }

    public boolean roadHasUnfrozenHistory(UUID roadId) {
        RoadSegment road = require(RoadSegment.class, roadId);
        return entityManager.createQuery("""
                select count(w) from WorkSession w
                where w.settlement.id = :settlementId
                  and (w.cleaningPlan is null or w.cleaningPlan.id in (
                    select ps.plan.id from CleaningPlanSegment ps where ps.roadSegment.id = :roadId
                  ))
                  and (
                    w.status <> :publishedSession
                    or not exists (
                      select r.id from Report r
                      where r.workSession.id = w.id
                        and r.type = :publicType
                        and r.status = :publishedReport
                        and (r.reportSnapshot is not null or r.snapshotJson is not null)
                    )
                  )
                """, Long.class)
            .setParameter("settlementId", road.getSettlement().getId())
            .setParameter("roadId", roadId)
            .setParameter("publishedSession", WorkSessionStatus.PUBLISHED)
            .setParameter("publicType", ReportType.PUBLIC)
            .setParameter("publishedReport", ReportStatus.PUBLISHED)
            .getSingleResult() > 0;
    }

    public boolean roadInCleaningPlan(UUID roadId) {
        return entityManager.createQuery(
                "select count(p) from CleaningPlanSegment p where p.roadSegment.id = :roadId", Long.class)
            .setParameter("roadId", roadId)
            .getSingleResult() > 0;
    }

    public boolean cleaningPlanHasSessions(UUID planId) {
        return entityManager.createQuery(
                "select count(w) from WorkSession w where w.cleaningPlan.id = :planId", Long.class)
            .setParameter("planId", planId)
            .getSingleResult() > 0;
    }

    public boolean weatherEventHasSessions(UUID weatherEventId) {
        return entityManager.createQuery(
                "select count(w) from WorkSession w where w.weatherEvent.id = :weatherEventId", Long.class)
            .setParameter("weatherEventId", weatherEventId)
            .getSingleResult() > 0;
    }

    public List<RoadSegment> roadsForSession(WorkSession session) {
        if (session.getId() != null) {
            List<RoadSegment> frozen = entityManager.createQuery(
                    "select s.roadSegment from WorkSessionRoadScope s where s.workSession.id = :sessionId "
                        + "order by s.planOrder nulls last, s.roadNameSnapshot", RoadSegment.class)
                .setParameter("sessionId", session.getId())
                .getResultList();
            if (!frozen.isEmpty()) return frozen;
        }
        if (session.getCleaningPlan() != null) {
            return entityManager.createQuery(
                    "select ps.roadSegment from CleaningPlanSegment ps where ps.plan.id = :planId order by ps.orderIndex, ps.roadSegment.name",
                    RoadSegment.class)
                .setParameter("planId", session.getCleaningPlan().getId())
                .getResultList();
        }
        return entityManager.createQuery(
                "select r from RoadSegment r where r.settlement.id = :settlementId and r.winterActive = true order by r.priority, r.name",
                RoadSegment.class)
            .setParameter("settlementId", session.getSettlement().getId())
            .getResultList();
    }

    public List<Contractor> contractors(UUID organizationId) {
        return entityManager.createQuery(
                "select c from Contractor c where c.organization.id = :organizationId order by c.name", Contractor.class)
            .setParameter("organizationId", organizationId)
            .getResultList();
    }

    public List<Vehicle> vehicles(Settlement settlement) {
        return entityManager.createQuery(
                "select v from Vehicle v left join v.contractor c where v.active = true "
                    + "and (v.settlement.id = :settlementId or (v.settlement is null and c.organization.id = :organizationId)) order by v.name",
                Vehicle.class)
            .setParameter("settlementId", settlement.getId())
            .setParameter("organizationId", settlement.getOrganization().getId())
            .getResultList();
    }

    public Optional<WeatherEvent> weatherEventByProviderKey(UUID settlementId, String providerName, String providerEventKey) {
        return entityManager.createQuery("""
                select w from WeatherEvent w
                where w.settlement.id = :settlementId
                  and w.providerName = :providerName and w.providerEventKey = :providerEventKey
                """, WeatherEvent.class)
            .setParameter("settlementId", settlementId)
            .setParameter("providerName", providerName)
            .setParameter("providerEventKey", providerEventKey)
            .getResultStream().findFirst();
    }

    public List<WeatherEvent> weatherEvents(UUID settlementId) {
        return entityManager.createQuery(
                "select w from WeatherEvent w where w.settlement.id = :settlementId order by w.startedAt desc", WeatherEvent.class)
            .setParameter("settlementId", settlementId)
            .getResultList();
    }

    public List<CleaningPlan> cleaningPlans(UUID settlementId) {
        return entityManager.createQuery(
                "select p from CleaningPlan p where p.settlement.id = :settlementId order by p.active desc, p.name", CleaningPlan.class)
            .setParameter("settlementId", settlementId)
            .getResultList();
    }

    public List<CleaningPlanSegment> cleaningPlanSegments(UUID planId) {
        return entityManager.createQuery(
                "select p from CleaningPlanSegment p where p.plan.id = :planId order by p.orderIndex", CleaningPlanSegment.class)
            .setParameter("planId", planId)
            .getResultList();
    }

    public void deleteCleaningPlanSegments(UUID planId) {
        entityManager.createQuery("delete from CleaningPlanSegment p where p.plan.id = :planId")
            .setParameter("planId", planId)
            .executeUpdate();
    }

    public List<WorkSession> workSessions(UUID settlementId) {
        return workSessions(settlementId, 250);
    }

    public List<WorkSession> workSessions(UUID settlementId, int limit) {
        return entityManager.createQuery(
                "select w from WorkSession w where w.settlement.id = :settlementId order by w.createdAt desc", WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setMaxResults(limit)
            .getResultList();
    }

    public int roadCount(UUID settlementId) {
        return entityManager.createQuery(
                "select count(r) from RoadSegment r where r.settlement.id = :settlementId", Long.class)
            .setParameter("settlementId", settlementId).getSingleResult().intValue();
    }

    public int workSessionCount(UUID settlementId) {
        return entityManager.createQuery(
                "select count(w) from WorkSession w where w.settlement.id = :settlementId", Long.class)
            .setParameter("settlementId", settlementId).getSingleResult().intValue();
    }

    public Optional<WorkSession> latestWorkSession(UUID settlementId) {
        return entityManager.createQuery(
                "select w from WorkSession w where w.settlement.id = :settlementId and w.status <> :cancelled order by w.createdAt desc",
                WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setParameter("cancelled", WorkSessionStatus.CANCELLED)
            .setMaxResults(1)
            .getResultStream()
            .findFirst();
    }

    public Optional<WorkSession> latestPublicVisibleWorkSession(UUID settlementId, Instant publishedAfter) {
        return entityManager.createQuery("""
                select w from WorkSession w
                where w.settlement.id = :settlementId and w.status <> :cancelled and w.sessionMode = :real
                  and (w.status <> :published or exists (
                    select r.id from Report r where r.workSession.id = w.id and r.type = :publicType
                      and r.status = :publishedReport and r.replacedByReport is null and r.revokedAt is null
                      and r.reportSnapshot is not null and r.publishedAt >= :publishedAfter))
                order by w.createdAt desc
                """, WorkSession.class)
            .setParameter("settlementId", settlementId).setParameter("cancelled", WorkSessionStatus.CANCELLED)
            .setParameter("real", com.snowops.common.DomainEnums.WorkSessionMode.REAL)
            .setParameter("published", WorkSessionStatus.PUBLISHED).setParameter("publicType", ReportType.PUBLIC)
            .setParameter("publishedReport", ReportStatus.PUBLISHED)
            .setParameter("publishedAfter", publishedAfter)
            .setMaxResults(1).getResultStream().findFirst();
    }

    public Optional<WorkSession> latestPublishedActivationSession(UUID settlementId, Instant publishedAfter) {
        return entityManager.createQuery("""
                select w from WorkSession w
                where w.settlement.id = :settlementId and w.status = :published and w.sessionMode = :test
                  and exists (select c.id from ActivationCampaign c where c.firstSession.id = w.id)
                  and exists (select r.id from Report r where r.workSession.id = w.id and r.type = :publicType
                    and r.status = :publishedReport and r.replacedByReport is null and r.revokedAt is null
                    and r.reportSnapshot is not null and r.publishedAt >= :publishedAfter)
                order by w.createdAt desc
                """, WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setParameter("published", WorkSessionStatus.PUBLISHED)
            .setParameter("test", com.snowops.common.DomainEnums.WorkSessionMode.TEST)
            .setParameter("publicType", ReportType.PUBLIC)
            .setParameter("publishedReport", ReportStatus.PUBLISHED)
            .setParameter("publishedAfter", publishedAfter)
            .setMaxResults(1).getResultStream().findFirst();
    }

    public boolean isActivationFirstSession(UUID settlementId, UUID sessionId) {
        Long count = entityManager.createQuery("""
                select count(c) from ActivationCampaign c
                where c.settlement.id = :settlementId and c.firstSession.id = :sessionId
                """, Long.class)
            .setParameter("settlementId", settlementId)
            .setParameter("sessionId", sessionId)
            .getSingleResult();
        return count != null && count > 0;
    }

    public List<WorkSession> publishedWorkSessions(UUID settlementId, int limit) {
        return entityManager.createQuery(
                "select w from WorkSession w where w.settlement.id = :settlementId and w.status = :published and w.sessionMode = :real order by w.endedAt desc",
                WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setParameter("published", WorkSessionStatus.PUBLISHED)
            .setParameter("real", com.snowops.common.DomainEnums.WorkSessionMode.REAL)
            .setMaxResults(limit)
            .getResultList();
    }

    public List<WorkSession> publishedWorkSessions(UUID settlementId, Instant publishedAfter, int limit) {
        return entityManager.createQuery(
                "select w from WorkSession w where w.settlement.id = :settlementId and w.status = :published and w.sessionMode = :real "
                    + "and exists (select r.id from Report r where r.workSession.id = w.id and r.type = :publicType "
                    + "and r.status = :publishedReport and r.replacedByReport is null and r.revokedAt is null "
                    + "and r.reportSnapshot is not null and r.publishedAt >= :publishedAfter) "
                    + "order by w.endedAt desc",
                WorkSession.class)
            .setParameter("settlementId", settlementId)
            .setParameter("published", WorkSessionStatus.PUBLISHED)
            .setParameter("real", com.snowops.common.DomainEnums.WorkSessionMode.REAL)
            .setParameter("publicType", ReportType.PUBLIC)
            .setParameter("publishedReport", ReportStatus.PUBLISHED)
            .setParameter("publishedAfter", publishedAfter)
            .setMaxResults(limit)
            .getResultList();
    }

}
