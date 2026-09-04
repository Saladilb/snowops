package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkSessionStateMachineTest {
    private final WorkSessionStateMachine stateMachine = new WorkSessionStateMachine();

    @Test
    void supportsTheCompleteHappyPath() {
        WorkSession session = session(WorkSessionStatus.PLANNED);
        stateMachine.transition(session, WorkSessionStatus.ACTIVE, "start");
        stateMachine.transition(session, WorkSessionStatus.PAUSED, "pause");
        stateMachine.transition(session, WorkSessionStatus.ACTIVE, "resume");
        stateMachine.transition(session, WorkSessionStatus.COMPLETED, "complete");
        stateMachine.transition(session, WorkSessionStatus.REVIEWED, "review");
        stateMachine.transition(session, WorkSessionStatus.PUBLISHED, "publish");
        assertThat(session.getStatus()).isEqualTo(WorkSessionStatus.PUBLISHED);
        assertThat(stateMachine.isImmutable(session)).isTrue();
    }

    @Test
    void publishedSessionCannotReturnToAnEditableState() {
        WorkSession session = session(WorkSessionStatus.PUBLISHED);
        assertThatThrownBy(() -> stateMachine.transition(session, WorkSessionStatus.COMPLETED, "reopen"))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("PUBLISHED");
    }

    @Test
    void completedSessionCannotBePublishedBeforeReview() {
        WorkSession session = session(WorkSessionStatus.COMPLETED);
        assertThatThrownBy(() -> stateMachine.transition(session, WorkSessionStatus.PUBLISHED, "publish"))
            .isInstanceOf(DomainException.class);
    }

    private WorkSession session(WorkSessionStatus status) {
        WorkSession session = new WorkSession();
        session.setStatus(status);
        return session;
    }
}
