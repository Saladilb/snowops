package com.snowops.data;

import com.snowops.common.DomainEnums.UserRole;
import com.snowops.model.Settlement;
import com.snowops.model.UserAccount;
import com.snowops.model.UserMembership;
import com.snowops.model.WorkSession;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class UserAccessRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public Optional<UserAccount> userAccountByUsername(String username) {
        return entityManager.createQuery(
                "select u from UserAccount u where lower(u.username) = lower(:username)", UserAccount.class)
            .setParameter("username", username).getResultStream().findFirst();
    }

    public Optional<UserAccount> userAccountByUsernameForUpdate(String username) {
        return entityManager.createQuery(
                "select u from UserAccount u where lower(u.username) = lower(:username)", UserAccount.class)
            .setParameter("username", username).setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultStream().findFirst();
    }

    public List<UserAccount> users() {
        return entityManager.createQuery("select u from UserAccount u order by lower(u.username)", UserAccount.class)
            .getResultList();
    }

    public List<UserMembership> userMemberships(String username) {
        return entityManager.createQuery(
                "select m from UserMembership m " +
                    "left join fetch m.organization left join fetch m.settlement left join fetch m.contractor " +
                    "where m.active = true and m.user.active = true and lower(m.user.username) = lower(:username)",
                UserMembership.class)
            .setParameter("username", username).getResultList();
    }

    public List<UserMembership> membershipsForUser(UUID userId) {
        return entityManager.createQuery(
                "select m from UserMembership m left join fetch m.organization left join fetch m.settlement left join fetch m.contractor " +
                    "where m.user.id = :userId order by m.createdAt", UserMembership.class)
            .setParameter("userId", userId).getResultList();
    }

    public boolean activeMembershipExists(UUID userId, UserRole role, UUID organizationId, UUID settlementId, UUID contractorId) {
        return membershipsForUser(userId).stream().anyMatch(m -> m.isActive()
            && m.getRole() == role
            && java.util.Objects.equals(organizationId, m.getOrganization() == null ? null : m.getOrganization().getId())
            && java.util.Objects.equals(settlementId, m.getSettlement() == null ? null : m.getSettlement().getId())
            && java.util.Objects.equals(contractorId, m.getContractor() == null ? null : m.getContractor().getId()));
    }

    /** Serializes all transitions that could remove the final active SYSTEM_ADMIN. */
    public void lockSystemAdminGuard() {
        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(8432751902146)").getSingleResult();
    }

    public long activeSystemAdminCount() {
        return entityManager.createQuery(
                "select count(distinct m.user.id) from UserMembership m where m.active = true and m.user.active = true and m.role = :role",
                Long.class)
            .setParameter("role", UserRole.SYSTEM_ADMIN)
            .getSingleResult();
    }

    public boolean userHasActiveSystemAdminMembership(UUID userId) {
        return entityManager.createQuery(
                "select count(m) from UserMembership m where m.active = true and m.user.active = true and m.user.id = :userId and m.role = :role",
                Long.class)
            .setParameter("userId", userId)
            .setParameter("role", UserRole.SYSTEM_ADMIN)
            .getSingleResult() > 0;
    }

    public Optional<UUID> settlementOrganizationId(UUID settlementId) {
        return scalar("select s.organization.id from Settlement s where s.id=:id", settlementId);
    }

    public List<Settlement> settlementsForUser(String username) {
        return entityManager.createQuery(
                "select distinct s from Settlement s, UserMembership m " +
                    "where m.active = true and m.user.active = true and lower(m.user.username) = lower(:username) " +
                    "and m.role <> :contractor and (m.role = :systemAdmin or m.settlement.id = s.id or m.organization.id = s.organization.id) " +
                    "order by s.name", Settlement.class)
            .setParameter("username", username)
            .setParameter("systemAdmin", UserRole.SYSTEM_ADMIN)
            .setParameter("contractor", UserRole.CONTRACTOR)
            .getResultList();
    }

    public boolean hasSystemRole(String username) {
        return entityManager.createQuery(
                "select count(m) from UserMembership m where m.active = true and m.user.active = true " +
                    "and lower(m.user.username) = lower(:username) and m.role = :role", Long.class)
            .setParameter("username", username).setParameter("role", UserRole.SYSTEM_ADMIN)
            .getSingleResult() > 0;
    }

    public boolean contractorOwnsSession(String username, UUID sessionId) {
        return entityManager.createQuery(
                "select count(m) from UserMembership m, WorkSession w where m.active = true and m.user.active = true " +
                    "and lower(m.user.username) = lower(:username) and m.role = :role " +
                    "and m.contractor is not null and w.id = :sessionId and w.contractor.id = m.contractor.id", Long.class)
            .setParameter("username", username).setParameter("role", UserRole.CONTRACTOR)
            .setParameter("sessionId", sessionId).getSingleResult() > 0;
    }

    public List<WorkSession> contractorSessions(String username) {
        return entityManager.createQuery(
                "select distinct w from WorkSession w left join fetch w.settlement left join fetch w.vehicle " +
                    "where w.contractor.id in (select m.contractor.id from UserMembership m " +
                    "where m.active = true and m.user.active = true and lower(m.user.username) = lower(:username) " +
                    "and m.role = :role and m.contractor is not null) order by w.createdAt desc", WorkSession.class)
            .setParameter("username", username).setParameter("role", UserRole.CONTRACTOR).getResultList();
    }

    public Optional<UUID> settlementIdForRoad(UUID id) { return scalar("select r.settlement.id from RoadSegment r where r.id=:id", id); }
    public Optional<UUID> settlementIdForCleaningPlan(UUID id) { return scalar("select p.settlement.id from CleaningPlan p where p.id=:id", id); }
    public Optional<UUID> settlementIdForWeatherEvent(UUID id) { return scalar("select w.settlement.id from WeatherEvent w where w.id=:id", id); }
    public Optional<UUID> settlementIdForWorkSession(UUID id) { return scalar("select w.settlement.id from WorkSession w where w.id=:id", id); }
    public Optional<UUID> settlementIdForOperation(UUID id) { return scalar("select o.settlement.id from WorkOperation o where o.id=:id", id); }
    public Optional<UUID> settlementIdForIncident(UUID id) { return scalar("select i.operation.settlement.id from OperationIncident i where i.id=:id", id); }
    public Optional<UUID> settlementIdForFinancialDispute(UUID id) { return scalar("select d.workSession.settlement.id from FinancialDispute d where d.id=:id", id); }
    public Optional<UUID> settlementIdForEvidence(UUID id) { return scalar("select e.workSession.settlement.id from EvidenceMedia e where e.id=:id", id); }
    public Optional<UUID> settlementIdForSeasonBudget(UUID id) { return scalar("select b.settlement.id from SeasonBudget b where b.id=:id", id); }
    public Optional<UUID> settlementIdForNotificationTarget(UUID id) { return scalar("select t.settlement.id from SettlementNotificationTarget t where t.id=:id", id); }
    public Optional<UUID> settlementIdForRecoveryPackage(UUID id) { return scalar("select p.settlement.id from RecoveryPackage p where p.id=:id", id); }

    private Optional<UUID> scalar(String jpql, UUID id) {
        return entityManager.createQuery(jpql, UUID.class).setParameter("id", id).getResultStream().findFirst();
    }
}
