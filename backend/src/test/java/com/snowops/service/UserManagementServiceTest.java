package com.snowops.service;

import com.snowops.common.DomainEnums.UserRole;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.UserAccount;
import com.snowops.model.UserMembership;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserManagementServiceTest {
    @Mock SnowOpsRepository repository;
    @Mock UserAccessRepository accessRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock AuditService auditService;

    private UserManagementService service;

    @BeforeEach
    void setUp() {
        service = new UserManagementService(repository, accessRepository, passwordEncoder, auditService);
    }

    @Test
    void cannotDeactivateLastSystemAdministratorAccount() {
        UUID userId = UUID.randomUUID();
        UserAccount user = user(userId, "root");
        when(repository.require(UserAccount.class, userId)).thenReturn(user);
        when(accessRepository.userHasActiveSystemAdminMembership(userId)).thenReturn(true);
        when(accessRepository.activeSystemAdminCount()).thenReturn(1L);

        assertThatThrownBy(() -> service.setActive(userId, false, "other-admin"))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("последнего активного системного администратора");
    }

    @Test
    void cannotDeactivateLastSystemAdministratorMembership() {
        UUID userId = UUID.randomUUID();
        UUID membershipId = UUID.randomUUID();
        UserAccount user = user(userId, "root");
        UserMembership membership = new UserMembership();
        membership.setId(membershipId);
        membership.setUser(user);
        membership.setRole(UserRole.SYSTEM_ADMIN);
        membership.setActive(true);
        when(repository.require(UserAccount.class, userId)).thenReturn(user);
        when(repository.require(UserMembership.class, membershipId)).thenReturn(membership);
        when(accessRepository.activeSystemAdminCount()).thenReturn(1L);

        assertThatThrownBy(() -> service.setMembershipActive(userId, membershipId, false, "other-admin"))
            .isInstanceOf(DomainException.class)
            .hasMessageContaining("последнюю активную роль");
    }

    private UserAccount user(UUID id, String username) {
        UserAccount user = new UserAccount();
        user.setId(id);
        user.setUsername(username);
        user.setActive(true);
        user.setCreatedAt(java.time.Instant.now());
        return user;
    }
}
