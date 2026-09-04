package com.snowops.service;

import com.snowops.common.DomainEnums.SeasonStatus;
import com.snowops.common.DomainException;
import com.snowops.model.SeasonBudget;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;

/** Domain guard shared by mutation services. Closed seasons are accounting snapshots, not editable folders. */
public final class SeasonRules {
    private SeasonRules() {
    }

    public static void requireActiveForNewOperation(SeasonBudget season) {
        if (season == null) {
            throw DomainException.conflict("ACTIVE_SEASON_REQUIRED",
                "Перед созданием операции активируйте сезон посёлка.");
        }
        if (season.getStatus() != SeasonStatus.ACTIVE) {
            throw DomainException.conflict("SEASON_NOT_ACTIVE",
                "Новую операцию можно привязать только к активному сезону.");
        }
    }

    public static void requireMutable(WorkOperation operation) {
        if (operation != null && operation.getSeasonBudget() != null
            && operation.getSeasonBudget().getStatus() == SeasonStatus.CLOSED) {
            throw DomainException.conflict("SEASON_CLOSED",
                "Сезон закрыт. Исторические операции изменять нельзя; создайте корректировку в новом активном сезоне.");
        }
    }

    public static void requireMutable(WorkSession session) {
        if (session != null) requireMutable(session.getOperation());
    }
}
