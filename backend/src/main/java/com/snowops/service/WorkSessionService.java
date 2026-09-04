package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.DriverSessionView;
import com.snowops.web.ApiModels.DriverSyncStatusRequest;
import com.snowops.web.ApiModels.DriverConsentRequest;
import com.snowops.web.ApiModels.WorkSessionRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class WorkSessionService {
    private static final String DRIVER_CONSENT_TEXT_VERSION = "v1-2026-07";
    private final SnowOpsRepository repository;
    private final WorkSessionCreationService creationService;
    private final TrackingRepository trackingRepository;
    private final ApiMapper mapper;
    private final DriverLinkService driverLinkService;
    private final DriverWebSessionService driverWebSessionService;
    private final CoverageFinalizationService coverageFinalizationService;
    private final OperationLifecycleService operationLifecycleService;
    private final AuditService auditService;
    private final WorkSessionStateMachine stateMachine;
    private final WorkSessionQueryService queryService;
    private final NotificationService notifications;
    private final DriverInputPolicyService driverInputPolicy;
    private final ResidentIssueLifecycleService residentIssueLifecycle;

    @Autowired
    public WorkSessionService(SnowOpsRepository repository,
                              WorkSessionCreationService creationService,
                              TrackingRepository trackingRepository,
                              ApiMapper mapper,
                              DriverLinkService driverLinkService,
                              DriverWebSessionService driverWebSessionService,
                              CoverageFinalizationService coverageFinalizationService,
                              OperationLifecycleService operationLifecycleService,
                              AuditService auditService,
                              WorkSessionStateMachine stateMachine,
                              WorkSessionQueryService queryService,
                              NotificationService notifications,
                              DriverInputPolicyService driverInputPolicy,
                              ResidentIssueLifecycleService residentIssueLifecycle) {
        this.repository = repository;
        this.creationService = creationService;
        this.trackingRepository = trackingRepository;
        this.mapper = mapper;
        this.driverLinkService = driverLinkService;
        this.driverWebSessionService = driverWebSessionService;
        this.coverageFinalizationService = coverageFinalizationService;
        this.operationLifecycleService = operationLifecycleService;
        this.auditService = auditService;
        this.stateMachine = stateMachine;
        this.queryService = queryService;
        this.notifications = notifications;
        this.driverInputPolicy = driverInputPolicy;
        this.residentIssueLifecycle = residentIssueLifecycle;
    }

    /** Test/backward-compatible assembly retained while creation-focused tests move to WorkSessionCreationService. */
    WorkSessionService(SnowOpsRepository repository,
                       TrackingRepository trackingRepository,
                       com.snowops.data.OperationsRepository operationsRepository,
                       ApiMapper mapper,
                       DriverLinkService driverLinkService,
                       DriverWebSessionService driverWebSessionService,
                       CoverageFinalizationService coverageFinalizationService,
                       OperationLifecycleService operationLifecycleService,
                       AuditService auditService,
                       WorkSessionStateMachine stateMachine,
                       WorkSessionQueryService queryService,
                       NotificationService notifications,
                       boolean mediaFeatureEnabled) {
        this(repository,
            new WorkSessionCreationService(repository, operationsRepository, mapper, driverLinkService,
                operationLifecycleService, auditService, mediaFeatureEnabled),
            trackingRepository, mapper, driverLinkService, driverWebSessionService, coverageFinalizationService,
            operationLifecycleService, auditService, stateMachine, queryService, notifications,
            new DriverInputPolicyService(), ResidentIssueLifecycleService.noop());
    }

    public WorkSessionView create(WorkSessionRequest request, String username) {
        return creationService.create(request, username);
    }

    @Transactional
    public WorkSessionView start(UUID id) {
        return start(id, "admin");
    }

    @Transactional
    public WorkSessionView start(UUID id, String username) {
        return start(id, username, null);
    }

    @Transactional
    public WorkSessionView start(UUID id, String username, String forceReason) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        if (session.getStatus() == WorkSessionStatus.PLANNED && session.getDriverConsentAcceptedAt() == null
            && (forceReason == null || forceReason.isBlank())) {
            throw DomainException.conflict("ADMIN_FORCE_START_REASON_REQUIRED",
                "Для ручного запуска без согласия водителя укажите причину. GPS водителя при этом не считается подтверждённым согласием.");
        }
        boolean planned = session.getStatus() == WorkSessionStatus.PLANNED;
        String details = session.getDriverConsentAcceptedAt() == null
            ? "Ручной запуск ответственным без водительского GPS-согласия. Причина: " + (forceReason == null ? "возобновление ранее начатого выезда" : forceReason.trim())
            : "Выезд запущен ответственным после водительского согласия.";
        WorkSessionView view = startInternal(session, actor(username), "ADMIN");
        if (planned) auditService.workSession(session, AuditEventType.SESSION_STARTED, actor(username), "ADMIN", details);
        notifications.queue(session, planned ? "SESSION_STARTED" : "SESSION_RESUMED",
            planned ? "Выезд начат: " + session.getSettlement().getName() : "Выезд возобновлён: " + session.getSettlement().getName());
        return view;
    }

    @Transactional
    public DriverSessionView driverReportSyncStatus(UUID sessionId, DriverSyncStatusRequest request) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        boolean alreadyConfirmed = session.getDriverSyncConfirmedAt() != null;
        boolean alreadyClosed = session.getDriverInputClosedAt() != null;
        int previousGps = session.getDriverPendingGpsCount();
        int previousMedia = session.getDriverPendingMediaCount();
        driverInputPolicy.reportSyncState(session, request.pendingGpsCount(), request.pendingMediaCount(),
            request.lastLocalGpsAt(), request.finalSync());
        boolean confirmedNow = !alreadyConfirmed && session.getDriverSyncConfirmedAt() != null;
        boolean closedNow = !alreadyClosed && session.getDriverInputClosedAt() != null;
        if (confirmedNow || previousGps != request.pendingGpsCount() || previousMedia != request.pendingMediaCount()) {
            auditService.workSession(session, AuditEventType.DRIVER_SYNC_REPORTED, "driver-session", "DRIVER",
                confirmedNow
                    ? "Телефон подтвердил полную отправку локальных GPS- и медиабуферов."
                    : "Телефон сообщил состояние локальных очередей: GPS=" + request.pendingGpsCount()
                        + ", media=" + request.pendingMediaCount() + ".");
        }
        if (closedNow) {
            auditService.workSession(session, AuditEventType.DRIVER_INPUT_CLOSED, "driver-session", "DRIVER",
                "Телефон подтвердил пустые локальные очереди; приём GPS и медиа закрыт атомарно.");
        }
        return queryService.driverView(session);
    }

    @Transactional
    public DriverSessionView driverStartSession(UUID sessionId) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        requireDriverConsent(session);
        if (session.getStatus() == WorkSessionStatus.ACTIVE) return queryService.driverView(session);
        startInternal(session, "driver-session", "DRIVER");
        return queryService.driverView(session);
    }

    @Transactional
    public DriverSessionView driverConsentSession(UUID sessionId, DriverConsentRequest request, String remoteAddr) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        if (session.getStatus() != WorkSessionStatus.PLANNED && session.getStatus() != WorkSessionStatus.ACTIVE) {
            throw DomainException.conflict("DRIVER_CONSENT_STATUS_INVALID",
                "Согласие водителя можно подтвердить только до старта или во время активного выезда до загрузки GPS.");
        }
        if (session.getDriverConsentAcceptedAt() != null) {
            return queryService.driverView(session);
        }
        if (session.getStatus() == WorkSessionStatus.ACTIVE && trackingRepository.gpsPointCount(session.getId()) > 0) {
            throw DomainException.conflict("DRIVER_CONSENT_TOO_LATE",
                "Нельзя принять согласие после загрузки GPS-точек. Отмените выезд и создайте новый корректный выезд.");
        }
        if (request == null || !request.accepted()) {
            throw DomainException.badRequest("DRIVER_CONSENT_REQUIRED", "Перед фиксацией геолокации водитель должен явно принять условия.");
        }
        session.setDriverConsentAcceptedAt(Instant.now());
        session.setDriverConsentName(request.driverName().trim());
        if (session.getDriverName() == null || session.getDriverName().isBlank()) {
            session.setDriverName(request.driverName().trim());
        }
        session.setDriverConsentTextVersion(DRIVER_CONSENT_TEXT_VERSION);
        session.setDriverConsentRemoteAddr(remoteAddr);
        auditService.workSession(session, AuditEventType.DRIVER_CONSENT_ACCEPTED, "driver-link", "DRIVER",
            "Водитель подтвердил согласие на фиксацию геолокации во время выезда. Версия текста: " + DRIVER_CONSENT_TEXT_VERSION);
        return queryService.driverView(session);
    }

    private WorkSessionView startInternal(WorkSession session, String actor, String actorRole) {
        stateMachine.requireStatus(session, "запустить выезд", WorkSessionStatus.PLANNED, WorkSessionStatus.PAUSED);
        Instant now = Instant.now();
        boolean resumed = session.getStatus() == WorkSessionStatus.PAUSED;
        if (session.getStartedAt() == null) session.setStartedAt(now);
        if (resumed) closePause(session, now);
        stateMachine.transition(session, WorkSessionStatus.ACTIVE, resumed ? "возобновить выезд" : "запустить выезд");
        residentIssueLifecycle.onStarted(session);
        if (resumed || "DRIVER".equals(actorRole)) {
            auditService.workSession(session, resumed ? AuditEventType.SESSION_RESUMED : AuditEventType.SESSION_STARTED,
                actor, actorRole, resumed ? "Выезд возобновлён после паузы" : "Выезд начат водителем после согласия");
        }
        operationLifecycleService.synchronize(session);
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView pause(UUID id) {
        return pause(id, "admin");
    }

    @Transactional
    public WorkSessionView pause(UUID id, String username) {
        return pauseInternal(repository.requireWorkSessionForUpdate(id), actor(username), "ADMIN", Instant.now());
    }

    @Transactional
    public DriverSessionView driverPauseSession(UUID sessionId, Instant requestedPausedAt) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        if (session.getStatus() == WorkSessionStatus.PAUSED) return queryService.driverView(session);
        Instant pausedAt = resolveDriverOccurredAt(session, requestedPausedAt, "DRIVER_PAUSE_TIME_INVALID");
        pauseInternal(session, "driver-session", "DRIVER", pausedAt);
        return queryService.driverView(session);
    }

    private WorkSessionView pauseInternal(WorkSession session, String actor, String actorRole, Instant pausedAt) {
        stateMachine.requireStatus(session, "поставить выезд на паузу", WorkSessionStatus.ACTIVE);
        if (session.getPausedStartedAt() == null) {
            session.setPausedStartedAt(pausedAt);
            trackingRepository.openPause(session.getId(), pausedAt);
        }
        stateMachine.transition(session, WorkSessionStatus.PAUSED, "поставить выезд на паузу");
        auditService.workSession(session, AuditEventType.SESSION_PAUSED, actor, actorRole,
            "Пауза начата. Время паузы и GPS-точки внутри паузы не включаются в оплачиваемое покрытие.");
        operationLifecycleService.synchronize(session);
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView complete(UUID id, String driverComment) {
        return complete(id, driverComment, "admin");
    }

    @Transactional
    public WorkSessionView complete(UUID id, String driverComment, String username) {
        return completeInternal(repository.requireWorkSessionForUpdate(id), driverComment, actor(username), "ADMIN", Instant.now());
    }

    @Transactional
    public DriverSessionView driverCompleteSession(UUID sessionId, String driverComment, Instant requestedCompletedAt) {
        WorkSession session = repository.requireWorkSessionForUpdate(sessionId);
        SeasonRules.requireMutable(session);
        if (session.getStatus() == WorkSessionStatus.COMPLETED
            || session.getStatus() == WorkSessionStatus.REVIEWED
            || session.getStatus() == WorkSessionStatus.PUBLISHED) {
            return queryService.driverView(session);
        }
        Instant completedAt = resolveDriverOccurredAt(session, requestedCompletedAt, "DRIVER_COMPLETE_TIME_INVALID");
        completeInternal(session, driverComment, "driver-link", "DRIVER", completedAt);
        return queryService.driverView(session);
    }

    private WorkSessionView completeInternal(WorkSession session, String driverComment, String actor, String actorRole, Instant completedAt) {
        stateMachine.requireStatus(session, "завершить выезд", WorkSessionStatus.ACTIVE, WorkSessionStatus.PAUSED);
        if (session.getStatus() == WorkSessionStatus.PAUSED) {
            closePause(session, completedAt);
        }
        session.setEndedAt(completedAt);
        session.setDriverComment(driverComment);
        driverInputPolicy.initializeCompletionWindow(session, Instant.now());
        stateMachine.transition(session, WorkSessionStatus.COMPLETED, "завершить выезд");
        repository.flush();
        coverageFinalizationService.calculateNow(session);
        auditService.workSession(session, AuditEventType.SESSION_COMPLETED, actor, actorRole,
            "Выезд завершён; покрытие и расчётная стоимость пересчитаны.");
        WorkSessionView result = mapper.workSession(session, true, true);
        long unresolved = result.coverage().stream()
            .filter(item -> item.finalStatus() != com.snowops.common.DomainEnums.CoverageStatus.COVERED
                && item.finalStatus() != com.snowops.common.DomainEnums.CoverageStatus.IGNORED)
            .count();
        long averageCoverage = result.coverage().isEmpty() ? 0L : Math.round(result.coverage().stream()
            .mapToDouble(item -> item.coveragePercent()).average().orElse(0D));
        String calculated = result.cost() == null || result.cost().calculatedAmountRub() == null
            ? "не рассчитана" : result.cost().calculatedAmountRub().stripTrailingZeros().toPlainString() + " ₽";
        String completionTitle = session.getSessionMode() == com.snowops.common.DomainEnums.WorkSessionMode.TEST
            ? "Пробный выезд завершён" : "Уборка завершена";
        notifications.queue(session, "SESSION_COMPLETED",
            completionTitle + " — " + session.getSettlement().getName() + "\n\n"
                + "Покрытие: " + averageCoverage + "%\n"
                + "Требуют решения: " + unresolved + " участков\n"
                + "Расчётная стоимость: " + calculated + "\n\n"
                + "Проверьте спорные участки и опубликуйте итог жителям.",
            List.of(notifications.adminAction("Открыть результат", session)));
        operationLifecycleService.synchronize(session);
        return result;
    }

    Instant resolveDriverOccurredAt(WorkSession session, Instant requestedAt, String code) {
        Instant now = Instant.now();
        if (requestedAt == null) return now;
        if (requestedAt.isAfter(now.plusSeconds(120))) {
            throw DomainException.badRequest(code, "Время команды водителя находится в будущем. Проверьте часы на телефоне.");
        }
        if (requestedAt.isBefore(now.minus(Duration.ofHours(48)))) {
            throw DomainException.badRequest(code, "Команда водителя устарела и не может быть применена автоматически.");
        }
        Instant earliestAllowed = session.getStartedAt();
        Instant lastResumeAt = trackingRepository.latestClosedPauseEnd(session.getId()).orElse(null);
        if (lastResumeAt != null && (earliestAllowed == null || lastResumeAt.isAfter(earliestAllowed))) {
            earliestAllowed = lastResumeAt;
        }
        if (earliestAllowed != null && requestedAt.isBefore(earliestAllowed.minusSeconds(5))) {
            throw DomainException.badRequest(code, "Время команды не может быть раньше начала текущего активного периода.");
        }
        if (session.getPausedStartedAt() != null && requestedAt.isBefore(session.getPausedStartedAt())) {
            throw DomainException.badRequest(code, "Время завершения не может быть раньше начала текущей паузы.");
        }
        return requestedAt.isAfter(now) ? now : requestedAt;
    }

    @Transactional
    public WorkSessionView cancel(UUID id) {
        return cancel(id, "admin");
    }

    @Transactional
    public WorkSessionView cancel(UUID id, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        stateMachine.requireStatus(session, "отменить выезд", WorkSessionStatus.PLANNED, WorkSessionStatus.ACTIVE, WorkSessionStatus.PAUSED);
        Instant cancelledAt = Instant.now();
        if (session.getStatus() == WorkSessionStatus.PAUSED) {
            closePause(session, cancelledAt);
        }
        if (session.getStartedAt() != null && session.getEndedAt() == null) {
            session.setEndedAt(cancelledAt);
        }
        driverLinkService.revoke(session, cancelledAt);
        driverWebSessionService.revokeForWorkSession(session.getId());
        var inputClosure = driverInputPolicy.closeForTerminalTransition(session, "SESSION_CANCELLED", actor(username));
        if (inputClosure.changed()) {
            auditService.workSession(session, AuditEventType.DRIVER_INPUT_CLOSED, actor(username), "ADMIN",
                "Водительский ввод закрыт из-за отмены выезда. По последнему отчёту телефона осталось: GPS="
                    + session.getDriverPendingGpsCount() + ", media=" + session.getDriverPendingMediaCount() + ".");
        }
        stateMachine.transition(session, WorkSessionStatus.CANCELLED, "отменить выезд");
        residentIssueLifecycle.onCancelled(session);
        auditService.workSession(session, AuditEventType.SESSION_CANCELLED, actor(username), "ADMIN",
            "Выезд отменён; водительская ссылка отозвана.");
        notifications.queue(session, "SESSION_CANCELLED", "Выезд отменён: " + session.getSettlement().getName());
        operationLifecycleService.synchronize(session);
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView recalculate(UUID id) {
        return recalculate(id, "admin");
    }

    @Transactional
    public WorkSessionView recalculate(UUID id, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        stateMachine.requireStatus(session, "пересчитать выезд", WorkSessionStatus.COMPLETED);
        coverageFinalizationService.calculateNow(session);
        auditService.workSession(session, AuditEventType.SESSION_RECALCULATED, actor(username), "ADMIN",
            "Покрытие, стоимость и черновики отчётов пересчитаны.");
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView rotateDriverLink(UUID id) {
        return rotateDriverLink(id, "admin");
    }

    @Transactional
    public WorkSessionView rotateDriverLink(UUID id, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        stateMachine.requireStatus(session, "перевыпустить водительскую ссылку",
            WorkSessionStatus.PLANNED, WorkSessionStatus.ACTIVE, WorkSessionStatus.PAUSED);
        driverLinkService.rotate(session, Instant.now());
        driverWebSessionService.revokeForWorkSession(session.getId());
        auditService.workSession(session, AuditEventType.DRIVER_LINK_ROTATED, actor(username), "ADMIN",
            "Водительская ссылка перевыпущена; старые ссылки стали недействительными.");
        return mapper.workSession(session, true, true);
    }

    @Transactional
    public WorkSessionView revokeDriverLink(UUID id) {
        return revokeDriverLink(id, "admin");
    }

    @Transactional
    public WorkSessionView revokeDriverLink(UUID id, String username) {
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        SeasonRules.requireMutable(session);
        driverLinkService.revoke(session, Instant.now());
        driverWebSessionService.revokeForWorkSession(session.getId());
        auditService.workSession(session, AuditEventType.DRIVER_LINK_REVOKED, actor(username), "ADMIN",
            "Водительская ссылка отозвана вручную.");
        return mapper.workSession(session, true, true);
    }


    private void requireDriverConsent(WorkSession session) {
        if (session.getDriverConsentAcceptedAt() == null) {
            throw DomainException.conflict("DRIVER_CONSENT_REQUIRED", "Перед началом GPS-фиксации водитель должен подтвердить согласие.");
        }
    }

    private void closePause(WorkSession session, Instant closedAt) {
        if (session.getPausedStartedAt() == null) {
            return;
        }
        long seconds = java.time.Duration.between(session.getPausedStartedAt(), closedAt).getSeconds();
        if (seconds > 0) {
            session.setPausedSeconds(session.getPausedSeconds() + seconds);
        }
        trackingRepository.closeOpenPause(session.getId(), closedAt);
        session.setPausedStartedAt(null);
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }


}
