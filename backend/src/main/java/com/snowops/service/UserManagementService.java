package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.UserRole;
import com.snowops.common.DomainException;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.Contractor;
import com.snowops.model.Organization;
import com.snowops.model.Settlement;
import com.snowops.model.UserAccount;
import com.snowops.model.UserMembership;
import com.snowops.web.ApiModels.CreateMembershipRequest;
import com.snowops.web.ApiModels.CreateUserRequest;
import com.snowops.web.ApiModels.UserAdminView;
import com.snowops.web.ApiModels.UserMembershipView;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class UserManagementService {
    private final SnowOpsRepository repository;
    private final UserAccessRepository accessRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserManagementService(SnowOpsRepository repository,
                                 UserAccessRepository accessRepository,
                                 PasswordEncoder passwordEncoder,
                                 AuditService auditService) {
        this.repository = repository;
        this.accessRepository = accessRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<UserAdminView> list() {
        return accessRepository.users().stream().map(this::view).toList();
    }

    @Transactional
    public UserAdminView create(CreateUserRequest request, String actor) {
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        if (accessRepository.userAccountByUsername(username).isPresent()) {
            throw DomainException.conflict("USERNAME_EXISTS", "Пользователь с таким логином уже существует.");
        }
        UserAccount user = new UserAccount();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setDisplayName(normalize(request.displayName()));
        user.setEmail(normalize(request.email()));
        user.setActive(true);
        repository.save(user);
        auditService.global(AuditEventType.USER_CREATED, actor, "SYSTEM_ADMIN", "Создан пользователь " + username);
        return view(user);
    }

    @Transactional
    public UserAdminView changePassword(UUID userId, String password, String actor) {
        UserAccount user = repository.require(UserAccount.class, userId);
        user.setPasswordHash(passwordEncoder.encode(password));
        revokeSessions(user);
        auditService.global(AuditEventType.PASSWORD_CHANGED, actor, "SYSTEM_ADMIN", "Изменён пароль пользователя " + user.getUsername());
        return view(user);
    }


    @Transactional
    public void changeOwnPassword(String username, String currentPassword, String newPassword) {
        UserAccount user = accessRepository.userAccountByUsername(username)
            .orElseThrow(() -> DomainException.notFound("USER_NOT_FOUND", "Пользователь не найден."));
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw DomainException.badRequest("CURRENT_PASSWORD_INVALID", "Текущий пароль указан неверно.");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw DomainException.badRequest("PASSWORD_NOT_CHANGED", "Новый пароль должен отличаться от текущего.");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        revokeSessions(user);
        auditService.global(AuditEventType.PASSWORD_CHANGED, username, "USER", "Пользователь изменил собственный пароль.");
    }

    @Transactional
    public UserAdminView setActive(UUID userId, boolean active, String actor) {
        UserAccount user = repository.require(UserAccount.class, userId);
        if (user.getUsername().equalsIgnoreCase(actor) && !active) {
            throw DomainException.badRequest("CANNOT_DEACTIVATE_SELF", "Нельзя деактивировать собственную учётную запись.");
        }
        if (!active && accessRepository.userHasActiveSystemAdminMembership(userId)) {
            accessRepository.lockSystemAdminGuard();
            if (accessRepository.activeSystemAdminCount() <= 1) {
                throw DomainException.conflict("LAST_SYSTEM_ADMIN",
                    "Нельзя деактивировать последнего активного системного администратора.");
            }
        }
        user.setActive(active);
        revokeSessions(user);
        auditService.global(active ? AuditEventType.USER_ACTIVATED : AuditEventType.USER_DEACTIVATED,
            actor, "SYSTEM_ADMIN", (active ? "Активирован" : "Деактивирован") + " пользователь " + user.getUsername());
        return view(user);
    }

    @Transactional
    public UserAdminView addMembership(UUID userId, CreateMembershipRequest request, String actor) {
        UserAccount user = repository.require(UserAccount.class, userId);
        validateScope(request);
        UserMembership membership = new UserMembership();
        membership.setUser(user);
        membership.setRole(request.role());
        membership.setOrganization(request.organizationId() == null ? null : repository.require(Organization.class, request.organizationId()));
        membership.setSettlement(request.settlementId() == null ? null : repository.require(Settlement.class, request.settlementId()));
        membership.setContractor(request.contractorId() == null ? null : repository.require(Contractor.class, request.contractorId()));
        membership.setActive(true);
        if (accessRepository.activeMembershipExists(userId, request.role(), request.organizationId(), request.settlementId(), request.contractorId())) {
            throw DomainException.conflict("MEMBERSHIP_EXISTS", "Такая активная роль уже назначена пользователю.");
        }
        if (membership.getSettlement() != null && membership.getOrganization() != null
            && !membership.getSettlement().getOrganization().getId().equals(membership.getOrganization().getId())) {
            throw DomainException.badRequest("MEMBERSHIP_SCOPE_MISMATCH", "Посёлок не относится к выбранной организации.");
        }
        repository.save(membership);
        revokeSessions(user);
        auditService.global(AuditEventType.MEMBERSHIP_CREATED, actor, "SYSTEM_ADMIN",
            "Пользователю " + user.getUsername() + " назначена роль " + request.role());
        return view(user);
    }

    @Transactional
    public UserAdminView setMembershipActive(UUID userId, UUID membershipId, boolean active, String actor) {
        UserAccount user = repository.require(UserAccount.class, userId);
        UserMembership membership = repository.require(UserMembership.class, membershipId);
        if (!membership.getUser().getId().equals(userId)) {
            throw DomainException.badRequest("MEMBERSHIP_USER_MISMATCH", "Роль не принадлежит выбранному пользователю.");
        }
        if (membership.isActive() == active) {
            return view(user);
        }
        if (!active && membership.getRole() == UserRole.SYSTEM_ADMIN) {
            accessRepository.lockSystemAdminGuard();
            if (accessRepository.activeSystemAdminCount() <= 1) {
                throw DomainException.conflict("LAST_SYSTEM_ADMIN",
                    "Нельзя отключить последнюю активную роль системного администратора.");
            }
        }
        if (active && accessRepository.activeMembershipExists(userId, membership.getRole(),
            membership.getOrganization() == null ? null : membership.getOrganization().getId(),
            membership.getSettlement() == null ? null : membership.getSettlement().getId(),
            membership.getContractor() == null ? null : membership.getContractor().getId())) {
            throw DomainException.conflict("MEMBERSHIP_EXISTS", "Эквивалентная активная роль уже существует.");
        }
        membership.setActive(active);
        revokeSessions(user);
        auditService.global(active ? AuditEventType.MEMBERSHIP_CREATED : AuditEventType.MEMBERSHIP_DEACTIVATED,
            actor, "SYSTEM_ADMIN", (active ? "Активирована" : "Деактивирована") + " роль " + membership.getRole()
                + " пользователя " + user.getUsername());
        return view(user);
    }

    private void validateScope(CreateMembershipRequest request) {
        switch (request.role()) {
            case SYSTEM_ADMIN -> {
                requireNoScope(request, "SYSTEM_ADMIN не должен иметь ограничивающую область.");
            }
            case ORG_ADMIN -> {
                if (request.organizationId() == null || request.settlementId() != null || request.contractorId() != null) {
                    throw DomainException.badRequest("INVALID_MEMBERSHIP_SCOPE",
                        "Для ORG_ADMIN укажите только организацию.");
                }
            }
            case SETTLEMENT_ADMIN, SETTLEMENT_VIEWER -> {
                if (request.settlementId() == null || request.organizationId() != null || request.contractorId() != null) {
                    throw DomainException.badRequest("INVALID_MEMBERSHIP_SCOPE",
                        "Для поселковой роли укажите только посёлок.");
                }
            }
            case CONTRACTOR -> {
                if (request.contractorId() == null || request.organizationId() != null || request.settlementId() != null) {
                    throw DomainException.badRequest("INVALID_MEMBERSHIP_SCOPE",
                        "Для CONTRACTOR укажите только подрядчика.");
                }
            }
        }
    }

    private void requireNoScope(CreateMembershipRequest request, String message) {
        if (request.organizationId() != null || request.settlementId() != null || request.contractorId() != null) {
            throw DomainException.badRequest("INVALID_MEMBERSHIP_SCOPE", message);
        }
    }

    private UserAdminView view(UserAccount user) {
        List<UserMembershipView> memberships = accessRepository.membershipsForUser(user.getId()).stream()
            .map(m -> new UserMembershipView(
                m.getId(),
                m.getOrganization() == null ? null : m.getOrganization().getId(),
                m.getSettlement() == null ? null : m.getSettlement().getId(),
                m.getContractor() == null ? null : m.getContractor().getId(),
                m.getRole(), m.isActive()))
            .toList();
        return new UserAdminView(user.getId(), user.getUsername(), user.getDisplayName(), user.getEmail(),
            user.isActive(), memberships, user.getCreatedAt());
    }

    private void revokeSessions(UserAccount user) {
        user.setSecurityVersion(user.getSecurityVersion() + 1);
        user.setFailedLoginCount(0);
        user.setFailedLoginWindowStartedAt(null);
        user.setLockedUntil(null);
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
