package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.SeasonStatus;
import com.snowops.common.DomainException;
import com.snowops.common.MoneySupport;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.SeasonBudget;
import com.snowops.model.Settlement;
import com.snowops.web.OperationApiModels.SeasonBudgetView;
import com.snowops.web.OperationApiModels.SeasonCloseRequest;
import com.snowops.web.OperationApiModels.SeasonCopyRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class SeasonLifecycleService {
    private final OperationsRepository operations;
    private final SnowOpsRepository repository;
    private final OperationViewMapper views;
    private final AuditService audit;
    private final NotificationService notifications;
    private final SnowOpsTime time;
    private final SeasonAggregateService aggregates;

    public SeasonLifecycleService(OperationsRepository operations, SnowOpsRepository repository,
                                  OperationViewMapper views, AuditService audit, NotificationService notifications,
                                  SnowOpsTime time, SeasonAggregateService aggregates) {
        this.operations = operations;
        this.repository = repository;
        this.views = views;
        this.audit = audit;
        this.notifications = notifications;
        this.time = time;
        this.aggregates = aggregates;
    }

    @Transactional
    public SeasonBudgetView activate(UUID id, long expectedVersion, String username) {
        SeasonBudget reference = operations.requireSeasonBudget(id);
        repository.requireSettlementForUpdate(reference.getSettlement().getId());
        SeasonBudget season = operations.requireSeasonBudgetForUpdate(id);
        requireVersion(season, expectedVersion);
        if (season.getStatus() == SeasonStatus.ACTIVE) return views.budget(season);
        if (season.getStatus() == SeasonStatus.CLOSED) {
            throw DomainException.conflict("SEASON_ALREADY_CLOSED", "Закрытый сезон нельзя активировать повторно.");
        }
        operations.activeSeasonBudget(season.getSettlement().getId()).ifPresent(active -> {
            if (!active.getId().equals(season.getId())) {
                throw DomainException.conflict("ANOTHER_SEASON_ACTIVE",
                    "У посёлка уже есть активный сезон. Сначала закройте его.");
            }
        });
        season.setStatus(SeasonStatus.ACTIVE);
        season.setActivatedAt(time.now());
        season.setActivatedBy(actor(username));
        operations.flush();
        audit.settlement(season.getSettlement(), AuditEventType.SEASON_ACTIVATED, actor(username), "ADMIN",
            "Активирован сезон " + season.getSeasonStart() + " — " + season.getSeasonEnd() + ".");
        notifications.queue(season.getSettlement(), "SEASON_ACTIVATED",
            "Активирован сезон " + season.getSeasonStart() + " — " + season.getSeasonEnd() + ".");
        return views.budget(season);
    }

    @Transactional
    public SeasonBudgetView close(UUID id, SeasonCloseRequest request, String username) {
        SeasonBudget reference = operations.requireSeasonBudget(id);
        repository.requireSettlementForUpdate(reference.getSettlement().getId());
        SeasonBudget season = operations.requireSeasonBudgetForUpdate(id);
        requireVersion(season, request.expectedVersion());
        if (season.getStatus() != SeasonStatus.ACTIVE) {
            throw DomainException.conflict("SEASON_NOT_ACTIVE", "Закрыть можно только активный сезон.");
        }
        long unfinished = operations.unfinishedOperationsForSeason(id);
        if (unfinished > 0) {
            throw DomainException.conflict("SEASON_HAS_UNFINISHED_OPERATIONS",
                "В сезоне есть незавершённые или неопубликованные операции: " + unfinished + ".");
        }
        OperationsRepository.SeasonCloseBlockers blockers = operations.seasonCloseBlockers(id);
        if (blockers.any()) {
            throw DomainException.conflict("SEASON_HAS_UNRESOLVED_ITEMS",
                "До закрытия сезона разберите незавершённые данные: " + blockers.describe() + ".");
        }
        SeasonAggregateService.Aggregate snapshot = aggregates.snapshotForClose(
            season.getId(), season.getSettlement().getId(), season.getSeasonStart(), season.getSeasonEnd());
        season.setCloseSnapshotAt(time.now());
        season.setCloseSnapshotSource("LIVE_CAPTURED");
        season.setClosePublishedSessions(snapshot.publishedSessions());
        season.setCloseCompletedOperations(snapshot.completedOperations());
        season.setCloseTotalBillableMinutes(snapshot.totalBillableMinutes());
        season.setCloseTotalCalculatedAmountKopecks(snapshot.totalCalculatedAmountKopecks());
        season.setCloseTotalApprovedAmountKopecks(snapshot.totalApprovedAmountKopecks());
        season.setCloseTotalMaterialAmountKopecks(snapshot.totalMaterialAmountKopecks());
        season.setCloseTotalOperationSpendKopecks(snapshot.totalOperationSpendKopecks());
        season.setClosePriorityCoveragePercent(snapshot.priorityCoveragePercent());
        season.setCloseResidentialCoveragePercent(snapshot.residentialCoveragePercent());
        season.setCloseIncidentCount(snapshot.incidentCount());
        season.setCloseHomesCount(season.getSettlement().getHomesCount());
        season.setCloseFirstPublishedAt(snapshot.firstPublishedAt());
        season.setCloseLastPublishedAt(snapshot.lastPublishedAt());
        season.setStatus(SeasonStatus.CLOSED);
        season.setClosedAt(time.now());
        season.setClosedBy(actor(username));
        season.setCloseReason(request.reason().trim());
        operations.flush();
        audit.settlement(season.getSettlement(), AuditEventType.SEASON_CLOSED, actor(username), "ADMIN",
            "Закрыт сезон " + season.getSeasonStart() + " — " + season.getSeasonEnd() + ": " + request.reason().trim());
        notifications.queue(season.getSettlement(), "SEASON_CLOSED",
            "Закрыт зимний сезон. Итоговые данные зафиксированы.");
        return views.budget(season);
    }

    @Transactional
    public SeasonBudgetView copy(UUID sourceId, SeasonCopyRequest request, String username) {
        SeasonBudget source = operations.requireSeasonBudget(sourceId);
        Settlement settlement = repository.requireSettlementForUpdate(source.getSettlement().getId());
        if (request.seasonEnd().isBefore(request.seasonStart())) {
            throw DomainException.badRequest("SEASON_PERIOD_INVALID", "Конец нового сезона не может быть раньше начала.");
        }
        if (operations.hasOverlappingSeasonBudget(settlement.getId(), request.seasonStart(), request.seasonEnd())) {
            throw DomainException.conflict("SEASON_BUDGET_PERIOD_OVERLAP",
                "Новый сезон пересекается с уже существующим периодом.");
        }
        SeasonBudget copy = new SeasonBudget();
        copy.setSettlement(settlement);
        copy.setSeasonStart(request.seasonStart());
        copy.setSeasonEnd(request.seasonEnd());
        copy.setBudgetKopecks(request.budgetRub() == null ? source.getBudgetKopecks()
            : MoneySupport.rublesToKopecks(request.budgetRub()));
        copy.setWarningThresholdPercent(request.warningThresholdPercent() == null
            ? source.getWarningThresholdPercent() : request.warningThresholdPercent());
        copy.setStatus(SeasonStatus.DRAFT);
        copy.setCopiedFrom(source);
        operations.save(copy);
        operations.flush();
        audit.settlement(settlement, AuditEventType.SEASON_COPIED, actor(username), "ADMIN",
            "Подготовлен новый сезон на основе периода " + source.getSeasonStart() + " — " + source.getSeasonEnd() + ".");
        return views.budget(copy, 0);
    }

    private void requireVersion(SeasonBudget season, long expectedVersion) {
        if (season.getVersion() != expectedVersion) {
            throw DomainException.conflict("SEASON_VERSION_CONFLICT",
                "Сезон изменён другим пользователем. Обновите страницу и повторите действие.");
        }
    }

    private String actor(String value) {
        return value == null || value.isBlank() ? "system" : value;
    }
}
