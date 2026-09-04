package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PublicReportAccessPolicyTest {
    private final SnowOpsRepository repository = mock(SnowOpsRepository.class);
    private final PublicReportAccessPolicy policy = new PublicReportAccessPolicy(repository);

    @Test
    void realSessionIsPublicWithoutActivationLookup() {
        WorkSession session = session(WorkSessionMode.REAL);

        assertThat(policy.allowsPublicSessionUrl(session)).isTrue();
        verifyNoInteractions(repository);
    }

    @Test
    void activationFirstTestSessionIsPublic() {
        WorkSession session = session(WorkSessionMode.TEST);
        when(repository.isActivationFirstSession(session.getSettlement().getId(), session.getId())).thenReturn(true);

        assertThat(policy.allowsPublicSessionUrl(session)).isTrue();
    }

    @Test
    void unrelatedTestSessionIsNotPublic() {
        WorkSession session = session(WorkSessionMode.TEST);
        when(repository.isActivationFirstSession(session.getSettlement().getId(), session.getId())).thenReturn(false);

        assertThat(policy.allowsPublicSessionUrl(session)).isFalse();
    }

    private WorkSession session(WorkSessionMode mode) {
        Settlement settlement = new Settlement();
        settlement.setId(UUID.randomUUID());
        WorkSession session = new WorkSession();
        session.setId(UUID.randomUUID());
        session.setSettlement(settlement);
        session.setSessionMode(mode);
        return session;
    }
}
