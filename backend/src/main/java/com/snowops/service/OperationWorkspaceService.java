package com.snowops.service;

import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.CostCalculation;
import com.snowops.model.FinancialDispute;
import com.snowops.model.WorkSession;
import com.snowops.model.WorkOperation;
import com.snowops.web.OperationApiModels.OperationSessionSummaryView;
import com.snowops.web.OperationApiModels.OperationWorkspaceView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One bounded administrative read model for the operation workspace. */
@Service
public class OperationWorkspaceService {
    private final OperationsRepository operations;
    private final WorkResultRepository results;
    private final OperationViewMapper operationViews;
    private final ApiMapper mapper;

    public OperationWorkspaceService(OperationsRepository operations,
                                     WorkResultRepository results,
                                     OperationViewMapper operationViews,
                                     ApiMapper mapper) {
        this.operations = operations;
        this.results = results;
        this.operationViews = operationViews;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public OperationWorkspaceView get(UUID operationId) {
        WorkOperation operation = operations.requireOperation(operationId);
        List<WorkSession> sessions = operations.sessionsForWorkspace(operationId);
        List<UUID> sessionIds = sessions.stream().map(WorkSession::getId).toList();
        Map<UUID, CostCalculation> costs = results.costs(sessionIds);
        List<FinancialDispute> disputes = operations.disputesForSessions(sessionIds);
        return new OperationWorkspaceView(
            operationViews.operation(operation, sessions, operations.operationSummary(operationId)),
            mapper.settlement(operation.getSettlement()),
            sessions.stream().map(session -> sessionSummary(session, costs.get(session.getId()))).toList(),
            operations.materials(operationId).stream().map(operationViews::material).toList(),
            operations.incidents(operationId).stream().map(operationViews::incident).toList(),
            disputes.stream()
                .map(dispute -> operationViews.dispute(dispute, costs.get(dispute.getWorkSession().getId())))
                .toList()
        );
    }

    private OperationSessionSummaryView sessionSummary(WorkSession session, CostCalculation cost) {
        return new OperationSessionSummaryView(
            session.getId(),
            session.getCorrectiveParentSession() == null ? null : session.getCorrectiveParentSession().getId(),
            session.getSessionMode(),
            session.getStatus(),
            frozen(session.getVehicleNameSnapshot(), session.getVehicle() == null ? null : session.getVehicle().getName()),
            frozen(session.getContractorNameSnapshot(), session.getContractor() == null ? null : session.getContractor().getName()),
            session.getDriverName(),
            session.getStartedAt(),
            session.getEndedAt(),
            cost == null ? null : MoneySupport.kopecksToRubles(cost.getCalculatedAmountKopecks()),
            cost == null ? null : MoneySupport.kopecksToRubles(cost.getApprovedAmountKopecks()),
            cost == null ? null : cost.getApprovalStatus(),
            session.getDriverInputDeadlineAt(),
            session.getDriverSyncReportedAt(),
            session.getDriverSyncConfirmedAt(),
            session.getDriverInputClosedAt(),
            session.getDriverInputCloseReason(),
            session.getDriverPendingGpsCount(),
            session.getDriverPendingMediaCount()
        );
    }

    private String frozen(String snapshot, String fallback) {
        return snapshot == null || snapshot.isBlank() ? fallback : snapshot;
    }
}
