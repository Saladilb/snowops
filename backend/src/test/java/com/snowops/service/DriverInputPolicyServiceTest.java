package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DriverInputPolicyServiceTest {
    private final DriverInputPolicyService policy = new DriverInputPolicyService();

    @Test
    void completedSessionAcceptsBufferedInputInsideGraceWindow() {
        WorkSession session = completedInsideWindow();

        assertThatCode(() -> policy.requireInputOpen(session)).doesNotThrowAnyException();
    }

    @Test
    void expiredCompletionWindowRejectsAutomaticUpload() {
        WorkSession session = completedInsideWindow();
        session.setDriverInputDeadlineAt(Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> policy.requireInputOpen(session))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("DRIVER_INPUT_SYNC_WINDOW_EXPIRED");
    }

    @Test
    void finalZeroQueueReportAtomicallyConfirmsAndClosesInput() {
        WorkSession session = completedInsideWindow();

        policy.reportSyncState(session, 0, 0, Instant.now().minusSeconds(5), true);

        assertThat(session.getDriverSyncConfirmedAt()).isNotNull();
        assertThat(session.getDriverInputClosedAt()).isNotNull();
        assertThat(session.getDriverInputCloseReason()).isEqualTo("DRIVER_SYNC_CONFIRMED");
        assertThat(session.getDriverInputClosedBy()).isEqualTo("driver-session");
    }

    @Test
    void nonEmptyQueueReportNeverClosesInput() {
        WorkSession session = completedInsideWindow();

        policy.reportSyncState(session, 12, 2, Instant.now().minusSeconds(5), true);

        assertThat(session.getDriverSyncReportedAt()).isNotNull();
        assertThat(session.getDriverSyncConfirmedAt()).isNull();
        assertThat(session.getDriverInputClosedAt()).isNull();
        assertThat(session.getDriverPendingGpsCount()).isEqualTo(12);
        assertThat(session.getDriverPendingMediaCount()).isEqualTo(2);
    }

    @Test
    void lostFinalResponseCanBeRetriedIdempotently() {
        WorkSession session = completedInsideWindow();
        policy.reportSyncState(session, 0, 0, null, true);
        Instant closedAt = session.getDriverInputClosedAt();

        assertThatCode(() -> policy.reportSyncState(session, 0, 0, null, true)).doesNotThrowAnyException();
        assertThat(session.getDriverInputClosedAt()).isEqualTo(closedAt);
    }

    @Test
    void earlyReviewRequiresExplicitReason() {
        WorkSession session = completedInsideWindow();

        assertThatThrownBy(() -> policy.closeForReview(session, true, "   ", "chairman"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("DRIVER_INPUT_FORCE_CLOSE_REASON_REQUIRED");
    }

    @Test
    void closedInputRejectsInFlightGpsOrEvidenceRequest() {
        WorkSession session = completedInsideWindow();
        policy.closeForReview(session, true, "Телефон потерян", "chairman");

        assertThatThrownBy(() -> policy.requireInputOpen(session))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("DRIVER_INPUT_CLOSED");
    }

    private WorkSession completedInsideWindow() {
        WorkSession session = new WorkSession();
        session.setStatus(WorkSessionStatus.COMPLETED);
        session.setDriverInputDeadlineAt(Instant.now().plusSeconds(3600));
        return session;
    }
}
