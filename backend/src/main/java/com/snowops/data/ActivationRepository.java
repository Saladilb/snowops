package com.snowops.data;

import com.snowops.common.DomainEnums.ActivationStatus;
import com.snowops.common.DomainEnums.NotificationChannel;
import com.snowops.model.ActivationCampaign;
import com.snowops.model.TelegramPairingToken;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ActivationRepository {
    @PersistenceContext
    private EntityManager entityManager;

    public Optional<ActivationCampaign> latest(UUID settlementId) {
        return entityManager.createQuery("""
                select c from ActivationCampaign c
                where c.settlement.id = :settlementId
                order by c.createdAt desc
                """, ActivationCampaign.class)
            .setParameter("settlementId", settlementId)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public Optional<ActivationCampaign> latestForUpdate(UUID settlementId) {
        return entityManager.createQuery("""
                select c from ActivationCampaign c
                where c.settlement.id = :settlementId
                order by c.createdAt desc
                """, ActivationCampaign.class)
            .setParameter("settlementId", settlementId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public Optional<ActivationCampaign> open(UUID settlementId) {
        return entityManager.createQuery("""
                select c from ActivationCampaign c
                where c.settlement.id = :settlementId and c.status in :statuses
                order by c.createdAt desc
                """, ActivationCampaign.class)
            .setParameter("settlementId", settlementId)
            .setParameter("statuses", List.of(
                ActivationStatus.SETUP,
                ActivationStatus.READY,
                ActivationStatus.FIRST_RUN_ACTIVE,
                ActivationStatus.RESULT_READY,
                ActivationStatus.COMPLETED,
                ActivationStatus.OFFER_SHOWN,
                ActivationStatus.INTEREST_CONFIRMED,
                ActivationStatus.COMMERCIAL_REVIEW,
                ActivationStatus.CONTRACTED))
            .setMaxResults(1)
            .getResultStream().findFirst();
    }

    public Optional<ActivationCampaign> openForUpdate(UUID settlementId) {
        return entityManager.createQuery("""
                select c from ActivationCampaign c
                where c.settlement.id = :settlementId and c.status in :statuses
                order by c.createdAt desc
                """, ActivationCampaign.class)
            .setParameter("settlementId", settlementId)
            .setParameter("statuses", List.of(
                ActivationStatus.SETUP,
                ActivationStatus.READY,
                ActivationStatus.FIRST_RUN_ACTIVE,
                ActivationStatus.RESULT_READY,
                ActivationStatus.COMPLETED,
                ActivationStatus.OFFER_SHOWN,
                ActivationStatus.INTEREST_CONFIRMED,
                ActivationStatus.COMMERCIAL_REVIEW,
                ActivationStatus.CONTRACTED))
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }


    public boolean seasonActiveExists(UUID settlementId) {
        Long count = entityManager.createQuery("""
                select count(c) from ActivationCampaign c
                where c.settlement.id = :settlementId and c.status = :status
                """, Long.class)
            .setParameter("settlementId", settlementId)
            .setParameter("status", ActivationStatus.SEASON_ACTIVE)
            .getSingleResult();
        return count != null && count > 0;
    }

    public boolean enabledTelegramTargetExists(UUID settlementId) {
        Long count = entityManager.createQuery("""
                select count(t) from SettlementNotificationTarget t
                where t.settlement.id = :settlementId
                  and t.channel = :channel
                  and t.enabled = true
                """, Long.class)
            .setParameter("settlementId", settlementId)
            .setParameter("channel", NotificationChannel.TELEGRAM)
            .getSingleResult();
        return count != null && count > 0;
    }

    public Optional<TelegramPairingToken> token(String tokenHash) {
        return entityManager.createQuery("""
                select t from TelegramPairingToken t
                join fetch t.settlement
                where t.tokenHash = :tokenHash
                """, TelegramPairingToken.class)
            .setParameter("tokenHash", tokenHash)
            .getResultStream().findFirst();
    }

    public Optional<TelegramPairingToken> tokenForUpdate(String tokenHash) {
        return entityManager.createQuery("""
                select t from TelegramPairingToken t
                where t.tokenHash = :tokenHash
                """, TelegramPairingToken.class)
            .setParameter("tokenHash", tokenHash)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultStream().findFirst();
    }

    public void expireUnusedPairingTokens(UUID settlementId, Instant now) {
        entityManager.createQuery("""
                update TelegramPairingToken t set t.usedAt = :now
                where t.settlement.id = :settlementId and t.usedAt is null
                """)
            .setParameter("settlementId", settlementId)
            .setParameter("now", now)
            .executeUpdate();
    }

    public Optional<TelegramPairingToken> latestPairing(UUID settlementId) {
        return entityManager.createQuery("""
                select t from TelegramPairingToken t
                left join fetch t.notificationTarget
                where t.settlement.id = :settlementId
                order by t.createdAt desc
                """, TelegramPairingToken.class)
            .setParameter("settlementId", settlementId)
            .setMaxResults(1)
            .getResultStream().findFirst();
    }
}
