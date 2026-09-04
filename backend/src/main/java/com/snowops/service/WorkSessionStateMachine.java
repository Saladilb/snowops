package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.model.WorkSession;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

@Component
public class WorkSessionStateMachine {
    private static final Map<WorkSessionStatus, EnumSet<WorkSessionStatus>> TRANSITIONS = new EnumMap<>(WorkSessionStatus.class);

    static {
        TRANSITIONS.put(WorkSessionStatus.PLANNED, EnumSet.of(WorkSessionStatus.ACTIVE, WorkSessionStatus.CANCELLED));
        TRANSITIONS.put(WorkSessionStatus.ACTIVE, EnumSet.of(WorkSessionStatus.PAUSED, WorkSessionStatus.COMPLETED, WorkSessionStatus.CANCELLED));
        TRANSITIONS.put(WorkSessionStatus.PAUSED, EnumSet.of(WorkSessionStatus.ACTIVE, WorkSessionStatus.COMPLETED, WorkSessionStatus.CANCELLED));
        TRANSITIONS.put(WorkSessionStatus.COMPLETED, EnumSet.of(WorkSessionStatus.REVIEWED));
        TRANSITIONS.put(WorkSessionStatus.REVIEWED, EnumSet.of(WorkSessionStatus.PUBLISHED));
        TRANSITIONS.put(WorkSessionStatus.CANCELLED, EnumSet.noneOf(WorkSessionStatus.class));
        TRANSITIONS.put(WorkSessionStatus.PUBLISHED, EnumSet.noneOf(WorkSessionStatus.class));
    }

    public void transition(WorkSession session, WorkSessionStatus target, String operation) {
        WorkSessionStatus current = session.getStatus();
        if (current == target) return;
        if (!TRANSITIONS.getOrDefault(current, EnumSet.noneOf(WorkSessionStatus.class)).contains(target)) {
            throw DomainException.conflict("INVALID_SESSION_TRANSITION",
                "Нельзя выполнить «" + operation + "» для выезда в статусе " + current + ".");
        }
        session.setStatus(target);
    }

    public void requireStatus(WorkSession session, String operation, WorkSessionStatus... allowed) {
        for (WorkSessionStatus status : allowed) {
            if (session.getStatus() == status) return;
        }
        throw DomainException.conflict("INVALID_SESSION_STATUS",
            "Нельзя выполнить «" + operation + "» для выезда в статусе " + session.getStatus() + ".");
    }

    public boolean isImmutable(WorkSession session) {
        return session.getStatus() == WorkSessionStatus.PUBLISHED;
    }
}
