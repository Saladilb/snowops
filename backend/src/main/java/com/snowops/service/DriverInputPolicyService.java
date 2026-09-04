package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.model.WorkSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/**
 * Transactional server-side authority for the driver's durable GPS/media buffer.
 * A revoked cookie is not enough because an already authenticated request may be
 * waiting on the row lock while an administrator starts review.
 */
@Service
public class DriverInputPolicyService {
    private final Duration completionGrace;

    public DriverInputPolicyService(
        @Value("${snowops.driver.input-grace-hours:6}") long completionGraceHours
    ) {
        if (completionGraceHours < 1 || completionGraceHours > 48) {
            throw new IllegalStateException("snowops.driver.input-grace-hours must be between 1 and 48");
        }
        this.completionGrace = Duration.ofHours(completionGraceHours);
    }

    /** Compatibility constructors for focused unit tests. */
    DriverInputPolicyService() {
        this(6);
    }

    DriverInputPolicyService(com.snowops.data.WorkResultRepository ignored) {
        this(6);
    }

    public void initializeCompletionWindow(WorkSession session, Instant openedAt) {
        if (session.getDriverInputDeadlineAt() == null) {
            session.setDriverInputDeadlineAt(openedAt.plus(completionGrace));
        }
        session.setDriverSyncReportedAt(null);
        session.setDriverSyncConfirmedAt(null);
        session.setDriverPendingGpsCount(0);
        session.setDriverPendingMediaCount(0);
        session.setDriverLastLocalGpsAt(null);
    }

    public void requireInputOpen(WorkSession session) {
        if (session.getDriverInputClosedAt() != null) {
            throw closed(session.getDriverInputCloseReason());
        }
        if (session.getStatus() != WorkSessionStatus.ACTIVE
            && session.getStatus() != WorkSessionStatus.PAUSED
            && session.getStatus() != WorkSessionStatus.COMPLETED) {
            throw closed("SESSION_STATUS_" + session.getStatus());
        }
        if (session.getStatus() == WorkSessionStatus.COMPLETED
            && session.getDriverInputDeadlineAt() != null
            && !session.getDriverInputDeadlineAt().isAfter(Instant.now())) {
            throw DomainException.conflict("DRIVER_INPUT_SYNC_WINDOW_EXPIRED",
                "Окно автоматической догрузки закрыто. Локальные данные сохраните как recovery-пакет и передайте ответственному.");
        }
    }

    public void reportSyncState(WorkSession session,
                                int pendingGpsCount,
                                int pendingMediaCount,
                                Instant lastLocalGpsAt,
                                boolean finalSync) {
        if (pendingGpsCount < 0 || pendingMediaCount < 0) {
            throw DomainException.badRequest("DRIVER_SYNC_COUNTS_INVALID",
                "Количество ожидающих GPS-точек и медиа не может быть отрицательным.");
        }
        if (session.getDriverInputClosedAt() != null
            && finalSync && pendingGpsCount == 0 && pendingMediaCount == 0
            && "DRIVER_SYNC_CONFIRMED".equals(session.getDriverInputCloseReason())) {
            return; // Idempotent retry after a committed response was lost.
        }
        requireInputOpen(session);
        if (session.getStatus() != WorkSessionStatus.COMPLETED) {
            throw DomainException.conflict("DRIVER_SYNC_STATUS_INVALID",
                "Окончательное состояние локальных очередей фиксируется только после завершения выезда.");
        }
        Instant now = Instant.now();
        if (lastLocalGpsAt != null && lastLocalGpsAt.isAfter(now.plus(Duration.ofMinutes(5)))) {
            throw DomainException.badRequest("DRIVER_SYNC_LAST_GPS_IN_FUTURE",
                "Время последней локальной GPS-точки находится в будущем. Проверьте часы на телефоне.");
        }
        session.setDriverSyncReportedAt(now);
        session.setDriverPendingGpsCount(pendingGpsCount);
        session.setDriverPendingMediaCount(pendingMediaCount);
        if (lastLocalGpsAt != null && (session.getDriverLastLocalGpsAt() == null
            || lastLocalGpsAt.isAfter(session.getDriverLastLocalGpsAt()))) {
            session.setDriverLastLocalGpsAt(lastLocalGpsAt);
        }
        if (finalSync && pendingGpsCount == 0 && pendingMediaCount == 0) {
            session.setDriverSyncConfirmedAt(now);
            session.setDriverInputClosedAt(now);
            session.setDriverInputClosedBy("driver-session");
            session.setDriverInputCloseReason("DRIVER_SYNC_CONFIRMED");
        } else {
            session.setDriverSyncConfirmedAt(null);
        }
    }

    /**
     * Closes driver writes under the same work-session row lock used by review.
     * Normal review waits for a zero-queue confirmation or grace expiry. Early
     * closure is an explicit administrative decision with a durable reason.
     */
    public CloseResult closeForReview(WorkSession session,
                                      boolean forceClose,
                                      String forceReason,
                                      String username) {
        if (session.getDriverInputClosedAt() != null) {
            return new CloseResult(false, session.getDriverInputCloseReason());
        }
        Instant now = Instant.now();
        String reason;
        if (session.getDriverSyncConfirmedAt() != null) {
            reason = "DRIVER_SYNC_CONFIRMED";
        } else if (session.getDriverInputDeadlineAt() != null
            && !session.getDriverInputDeadlineAt().isAfter(now)) {
            reason = "DRIVER_SYNC_WINDOW_EXPIRED";
        } else if (forceClose) {
            if (forceReason == null || forceReason.isBlank()) {
                throw DomainException.badRequest("DRIVER_INPUT_FORCE_CLOSE_REASON_REQUIRED",
                    "Для досрочного закрытия водительской догрузки укажите причину.");
            }
            reason = "FORCED: " + forceReason.trim();
        } else {
            throw DomainException.conflict("DRIVER_INPUT_SYNC_PENDING",
                "Водительский телефон ещё не подтвердил пустые GPS- и медиабуферы. Дождитесь синхронизации, окончания окна догрузки или закройте его принудительно с причиной.");
        }
        session.setDriverInputClosedAt(now);
        session.setDriverInputClosedBy(actor(username));
        session.setDriverInputCloseReason(reason);
        return new CloseResult(true, reason);
    }

    public CloseResult closeForTerminalTransition(WorkSession session, String reason, String username) {
        if (session.getDriverInputClosedAt() != null) {
            return new CloseResult(false, session.getDriverInputCloseReason());
        }
        String normalizedReason = reason == null || reason.isBlank() ? "TERMINAL_TRANSITION" : reason.trim();
        session.setDriverInputClosedAt(Instant.now());
        session.setDriverInputClosedBy(actor(username));
        session.setDriverInputCloseReason(normalizedReason);
        return new CloseResult(true, normalizedReason);
    }

    public boolean synchronizationPending(WorkSession session) {
        if (session.getStatus() != WorkSessionStatus.COMPLETED || session.getDriverInputClosedAt() != null) return false;
        if (session.getDriverSyncConfirmedAt() != null) return false;
        return session.getDriverInputDeadlineAt() == null || session.getDriverInputDeadlineAt().isAfter(Instant.now());
    }

    private DomainException closed(String reason) {
        return DomainException.conflict("DRIVER_INPUT_CLOSED",
            "GPS и материалы больше не принимаются: водительский ввод закрыт"
                + (reason == null || reason.isBlank() ? "." : " (" + reason + ")."));
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }

    public record CloseResult(boolean changed, String reason) {}
}
