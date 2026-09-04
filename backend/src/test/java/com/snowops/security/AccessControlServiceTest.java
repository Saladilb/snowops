package com.snowops.security;

import com.snowops.common.DomainEnums.UserRole;
import com.snowops.common.DomainException;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.Contractor;
import com.snowops.model.Settlement;
import com.snowops.model.UserMembership;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessControlServiceTest {
    @Mock UserAccessRepository repository;
    @Mock Authentication authentication;

    private AccessControlService service;

    @BeforeEach
    void setUp() {
        service = new AccessControlService(repository);
        when(authentication.getName()).thenReturn("contractor-user");
    }

    @Test
    void contractorMembershipDoesNotGrantSettlementWideVisibility() {
        UUID settlementId = UUID.randomUUID();
        UserMembership membership = new UserMembership();
        membership.setRole(UserRole.CONTRACTOR);
        membership.setActive(true);
        membership.setContractor(new Contractor());
        when(repository.userMemberships("contractor-user")).thenReturn(List.of(membership));

        assertThatThrownBy(() -> service.requireCanViewSettlement(authentication, settlementId))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("ACCESS_DENIED");
    }

    @Test
    void contractorCanViewOnlyAssignedSessionThroughDedicatedCheck() {
        UUID sessionId = UUID.randomUUID();
        when(repository.contractorOwnsSession("contractor-user", sessionId)).thenReturn(true);

        assertThatCode(() -> service.requireCanViewContractorWorkSession(authentication, sessionId))
            .doesNotThrowAnyException();
    }
    @Test
    void settlementViewerCanOpenEvidenceWithoutReceivingModerationRights() {
        UUID settlementId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        UserMembership membership = new UserMembership();
        membership.setRole(UserRole.SETTLEMENT_VIEWER);
        membership.setActive(true);
        membership.setSettlement(settlement);
        when(repository.settlementIdForEvidence(evidenceId)).thenReturn(java.util.Optional.of(settlementId));
        when(repository.settlementOrganizationId(settlementId)).thenReturn(java.util.Optional.of(UUID.randomUUID()));
        when(repository.userMemberships("contractor-user")).thenReturn(List.of(membership));

        assertThatCode(() -> service.requireCanViewEvidence(authentication, evidenceId))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireCanManageEvidence(authentication, evidenceId))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("ACCESS_DENIED");
    }

}
