package com.snowops.security;

import com.snowops.common.DomainEnums.UserRole;
import com.snowops.common.DomainException;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.UserMembership;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

@Service
public class AccessControlService {
    private static final EnumSet<UserRole> MANAGE_ROLES = EnumSet.of(
        UserRole.SYSTEM_ADMIN, UserRole.ORG_ADMIN, UserRole.SETTLEMENT_ADMIN);
    private static final EnumSet<UserRole> VIEW_ROLES = EnumSet.of(
        UserRole.SYSTEM_ADMIN, UserRole.ORG_ADMIN, UserRole.SETTLEMENT_ADMIN, UserRole.SETTLEMENT_VIEWER);

    private final UserAccessRepository accessRepository;

    public AccessControlService(UserAccessRepository accessRepository) {
        this.accessRepository = accessRepository;
    }

    public String username(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw DomainException.unauthorized("AUTHENTICATION_REQUIRED", "Требуется авторизация.");
        }
        return authentication.getName();
    }

    public void requireSystemAdmin(Authentication authentication) {
        String username = username(authentication);
        if (!accessRepository.hasSystemRole(username)) {
            throw forbidden();
        }
    }

    public void requireCanViewSettlement(Authentication authentication, UUID settlementId) {
        requireSettlementRole(username(authentication), settlementId, VIEW_ROLES);
    }

    public void requireCanManageSettlement(Authentication authentication, UUID settlementId) {
        requireSettlementRole(username(authentication), settlementId, MANAGE_ROLES);
    }

    public void requireCanManageRoad(Authentication authentication, UUID roadId) {
        UUID settlementId = accessRepository.settlementIdForRoad(roadId)
            .orElseThrow(() -> DomainException.notFound("ROAD_SEGMENT_NOT_FOUND", "Участок дороги не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageWeatherEvent(Authentication authentication, UUID weatherEventId) {
        UUID settlementId = accessRepository.settlementIdForWeatherEvent(weatherEventId)
            .orElseThrow(() -> DomainException.notFound("WEATHER_EVENT_NOT_FOUND", "Погодное событие не найдено."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageCleaningPlan(Authentication authentication, UUID planId) {
        UUID settlementId = accessRepository.settlementIdForCleaningPlan(planId)
            .orElseThrow(() -> DomainException.notFound("CLEANING_PLAN_NOT_FOUND", "План уборки не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanViewWorkSession(Authentication authentication, UUID sessionId) {
        UUID settlementId = accessRepository.settlementIdForWorkSession(sessionId)
            .orElseThrow(() -> DomainException.notFound("WORK_SESSION_NOT_FOUND", "Выезд не найден."));
        requireCanViewSettlement(authentication, settlementId);
    }

    public void requireCanViewContractorWorkSession(Authentication authentication, UUID sessionId) {
        String username = username(authentication);
        if (!accessRepository.contractorOwnsSession(username, sessionId)) {
            throw forbidden();
        }
    }

    public void requireCanManageWorkSession(Authentication authentication, UUID sessionId) {
        UUID settlementId = accessRepository.settlementIdForWorkSession(sessionId)
            .orElseThrow(() -> DomainException.notFound("WORK_SESSION_NOT_FOUND", "Выезд не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanViewOperation(Authentication authentication, UUID operationId) {
        UUID settlementId = accessRepository.settlementIdForOperation(operationId)
            .orElseThrow(() -> DomainException.notFound("WORK_OPERATION_NOT_FOUND", "Операция уборки не найдена."));
        requireCanViewSettlement(authentication, settlementId);
    }

    public void requireCanManageOperation(Authentication authentication, UUID operationId) {
        UUID settlementId = accessRepository.settlementIdForOperation(operationId)
            .orElseThrow(() -> DomainException.notFound("WORK_OPERATION_NOT_FOUND", "Операция уборки не найдена."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageIncident(Authentication authentication, UUID incidentId) {
        UUID settlementId = accessRepository.settlementIdForIncident(incidentId)
            .orElseThrow(() -> DomainException.notFound("OPERATION_INCIDENT_NOT_FOUND", "Инцидент не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageFinancialDispute(Authentication authentication, UUID disputeId) {
        UUID settlementId = accessRepository.settlementIdForFinancialDispute(disputeId)
            .orElseThrow(() -> DomainException.notFound("FINANCIAL_DISPUTE_NOT_FOUND", "Финансовый спор не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanViewEvidence(Authentication authentication, UUID evidenceId) {
        UUID settlementId = accessRepository.settlementIdForEvidence(evidenceId)
            .orElseThrow(() -> DomainException.notFound("EVIDENCE_NOT_FOUND", "Материал фиксации не найден."));
        requireCanViewSettlement(authentication, settlementId);
    }

    public void requireCanManageEvidence(Authentication authentication, UUID evidenceId) {
        UUID settlementId = accessRepository.settlementIdForEvidence(evidenceId)
            .orElseThrow(() -> DomainException.notFound("EVIDENCE_NOT_FOUND", "Материал фиксации не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageSeasonBudget(Authentication authentication, UUID seasonBudgetId) {
        UUID settlementId = accessRepository.settlementIdForSeasonBudget(seasonBudgetId)
            .orElseThrow(() -> DomainException.notFound("SEASON_BUDGET_NOT_FOUND", "Сезон не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageNotificationTarget(Authentication authentication, UUID targetId) {
        UUID settlementId = accessRepository.settlementIdForNotificationTarget(targetId)
            .orElseThrow(() -> DomainException.notFound("NOTIFICATION_TARGET_NOT_FOUND", "Получатель уведомлений не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public void requireCanManageRecoveryPackage(Authentication authentication, UUID packageId) {
        UUID settlementId = accessRepository.settlementIdForRecoveryPackage(packageId)
            .orElseThrow(() -> DomainException.notFound("RECOVERY_PACKAGE_NOT_FOUND", "Recovery-пакет не найден."));
        requireCanManageSettlement(authentication, settlementId);
    }

    public boolean canViewSettlement(String username, UUID settlementId) {
        return hasRole(username, settlementId, VIEW_ROLES);
    }

    public boolean canManageSettlement(String username, UUID settlementId) {
        return hasRole(username, settlementId, MANAGE_ROLES);
    }

    public boolean canManageWorkSession(String username, UUID sessionId) {
        UUID settlementId = accessRepository.settlementIdForWorkSession(sessionId)
            .orElseThrow(() -> DomainException.notFound("WORK_SESSION_NOT_FOUND", "Выезд не найден."));
        return canManageSettlement(username, settlementId);
    }

    private void requireSettlementRole(String username, UUID settlementId, EnumSet<UserRole> allowed) {
        if (!hasRole(username, settlementId, allowed)) {
            throw forbidden();
        }
    }

    private boolean hasRole(String username, UUID settlementId, EnumSet<UserRole> allowed) {
        UUID organizationId = accessRepository.settlementOrganizationId(settlementId)
            .orElseThrow(() -> DomainException.notFound("SETTLEMENT_NOT_FOUND", "Посёлок не найден."));
        List<UserMembership> memberships = accessRepository.userMemberships(username);
        return memberships.stream().anyMatch(membership -> {
            if (!allowed.contains(membership.getRole())) return false;
            if (membership.getRole() == UserRole.SYSTEM_ADMIN) return true;
            if (membership.getSettlement() != null) {
                return membership.getSettlement().getId().equals(settlementId);
            }
            return membership.getOrganization() != null
                && membership.getOrganization().getId().equals(organizationId);
        });
    }

    private DomainException forbidden() {
        return DomainException.forbidden("ACCESS_DENIED", "У вас нет доступа к этому ресурсу SnowOps.");
    }
}
