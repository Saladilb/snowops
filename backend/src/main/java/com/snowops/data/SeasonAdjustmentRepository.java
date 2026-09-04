package com.snowops.data;

import com.snowops.common.DomainEnums.SeasonAdjustmentStatus;
import com.snowops.common.DomainException;
import com.snowops.model.SeasonAdjustment;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class SeasonAdjustmentRepository {
    @PersistenceContext private EntityManager entityManager;

    public SeasonAdjustment save(SeasonAdjustment value) { entityManager.persist(value); return value; }

    public List<SeasonAdjustment> list(UUID seasonBudgetId) {
        return entityManager.createQuery("""
                select adjustment from SeasonAdjustment adjustment
                left join fetch adjustment.reversesAdjustment
                where adjustment.seasonBudget.id = :seasonBudgetId
                order by adjustment.createdAt, adjustment.id
                """, SeasonAdjustment.class)
            .setParameter("seasonBudgetId", seasonBudgetId).getResultList();
    }

    public List<SeasonAdjustment> listApproved(UUID seasonBudgetId) {
        return entityManager.createQuery("""
                select adjustment from SeasonAdjustment adjustment
                left join fetch adjustment.reversesAdjustment
                where adjustment.seasonBudget.id = :seasonBudgetId and adjustment.status = :status
                order by adjustment.createdAt, adjustment.id
                """, SeasonAdjustment.class)
            .setParameter("seasonBudgetId", seasonBudgetId)
            .setParameter("status", SeasonAdjustmentStatus.APPROVED).getResultList();
    }

    public long total(UUID seasonBudgetId) { return approvedTotal(seasonBudgetId); }

    public long governedExposure(UUID seasonBudgetId) {
        Number value = (Number) entityManager.createNativeQuery("""
                SELECT COALESCE(sum(abs(amount_kopecks)), 0)
                FROM season_adjustments
                WHERE season_budget_id = :seasonBudgetId AND status <> 'REJECTED'
                """)
            .setParameter("seasonBudgetId", seasonBudgetId).getSingleResult();
        return value == null ? 0L : value.longValue();
    }


    public long approvedTotal(UUID seasonBudgetId) {
        Long value = entityManager.createQuery("""
                select coalesce(sum(adjustment.amountKopecks), 0)
                from SeasonAdjustment adjustment
                where adjustment.seasonBudget.id = :seasonBudgetId and adjustment.status = :status
                """, Long.class)
            .setParameter("seasonBudgetId", seasonBudgetId)
            .setParameter("status", SeasonAdjustmentStatus.APPROVED).getSingleResult();
        return value == null ? 0L : value;
    }

    public SeasonAdjustment requireForUpdate(UUID id) {
        SeasonAdjustment value = entityManager.find(SeasonAdjustment.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (value == null) throw DomainException.notFound("SEASON_ADJUSTMENT_NOT_FOUND", "Корректировка сезона не найдена.");
        return value;
    }

    public boolean hasReversal(UUID id) {
        Long count = entityManager.createQuery("""
                select count(adjustment) from SeasonAdjustment adjustment
                where adjustment.reversesAdjustment.id = :id and adjustment.status <> :rejected
                """, Long.class)
            .setParameter("id", id).setParameter("rejected", SeasonAdjustmentStatus.REJECTED).getSingleResult();
        return count != null && count > 0;
    }

    public void flush() { entityManager.flush(); }
}
