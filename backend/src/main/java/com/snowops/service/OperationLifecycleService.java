package com.snowops.service;

import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.data.OperationsRepository;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;

/** Keeps the persisted operation lifecycle derived from all child sessions. */
@Service
public class OperationLifecycleService {
    private final OperationsRepository operations;

    public OperationLifecycleService(OperationsRepository operations) {
        this.operations = operations;
    }

    public void synchronize(WorkSession session) {
        if (session.getOperation() != null) synchronize(session.getOperation().getId());
    }

    public void synchronize(java.util.UUID operationId) {
        WorkOperation operation = operations.requireOperationForUpdate(operationId);
        List<WorkSession> sessions = operations.sessions(operationId);
        WorkOperationStatus status = deriveStatus(sessions, operations.openIncidentCount(operationId),
            operations.finalizedPublicReportCount(operationId));
        operation.setStatus(status);
        operation.setStartedAt(sessions.stream().map(WorkSession::getStartedAt).filter(java.util.Objects::nonNull)
            .min(Comparator.naturalOrder()).orElse(null));
        operation.setEndedAt(isTerminal(status)
            ? sessions.stream().map(WorkSession::getEndedAt).filter(java.util.Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null)
            : null);
    }

    public WorkOperationStatus deriveStatus(List<WorkSession> sessions) {
        long published = sessions.stream().filter(s -> s.getStatus() == WorkSessionStatus.PUBLISHED).count();
        return deriveStatus(sessions, 0, published);
    }

    public WorkOperationStatus deriveStatus(List<WorkSession> sessions, long openIncidentCount) {
        long published = sessions.stream().filter(s -> s.getStatus() == WorkSessionStatus.PUBLISHED).count();
        return deriveStatus(sessions, openIncidentCount, published);
    }

    public WorkOperationStatus deriveStatus(List<WorkSession> sessions, long openIncidentCount,
                                            long finalizedPublishedSessionCount) {
        if (sessions.isEmpty()) return WorkOperationStatus.PLANNED;
        if (sessions.stream().allMatch(s -> s.getStatus() == WorkSessionStatus.CANCELLED)) return WorkOperationStatus.CANCELLED;
        if (sessions.stream().anyMatch(s -> s.getStatus() == WorkSessionStatus.ACTIVE || s.getStatus() == WorkSessionStatus.PAUSED)) {
            return WorkOperationStatus.ACTIVE;
        }
        if (sessions.stream().anyMatch(s -> s.getStatus() == WorkSessionStatus.PLANNED)) {
            return WorkOperationStatus.PLANNED;
        }
        long cancelled = sessions.stream().filter(s -> s.getStatus() == WorkSessionStatus.CANCELLED).count();
        if (sessions.stream().allMatch(s -> s.getStatus() == WorkSessionStatus.PUBLISHED || s.getStatus() == WorkSessionStatus.CANCELLED)) {
            boolean everyPublishedSessionHasFinalReport = finalizedPublishedSessionCount + cancelled == sessions.size();
            return openIncidentCount > 0 || !everyPublishedSessionHasFinalReport
                ? WorkOperationStatus.REVIEWED : WorkOperationStatus.PUBLISHED;
        }
        if (sessions.stream().allMatch(s -> s.getStatus() == WorkSessionStatus.REVIEWED
            || s.getStatus() == WorkSessionStatus.PUBLISHED || s.getStatus() == WorkSessionStatus.CANCELLED)) {
            return WorkOperationStatus.REVIEWED;
        }
        if (sessions.stream().allMatch(s -> s.getStatus() == WorkSessionStatus.COMPLETED
            || s.getStatus() == WorkSessionStatus.REVIEWED || s.getStatus() == WorkSessionStatus.PUBLISHED
            || s.getStatus() == WorkSessionStatus.CANCELLED)) {
            return WorkOperationStatus.COMPLETED;
        }
        return sessions.stream().anyMatch(s -> s.getStartedAt() != null) ? WorkOperationStatus.ACTIVE : WorkOperationStatus.PLANNED;
    }

    private boolean isTerminal(WorkOperationStatus status) {
        return status == WorkOperationStatus.COMPLETED || status == WorkOperationStatus.REVIEWED
            || status == WorkOperationStatus.PUBLISHED || status == WorkOperationStatus.CANCELLED;
    }
}
