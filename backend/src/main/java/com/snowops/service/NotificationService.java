package com.snowops.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snowops.common.DomainEnums.NotificationEventCategory;
import com.snowops.data.NotificationEventRepository;
import com.snowops.model.Settlement;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private final NotificationEventRepository events;
    private final ObjectMapper mapper;
    private final SnowOpsTime time;
    private final String frontendOrigin;

    public NotificationService(NotificationEventRepository events, ObjectMapper mapper, SnowOpsTime time,
                               @Value("${snowops.frontend-origin:http://localhost:5173}") String frontendOrigin) {
        this.events = events;
        this.mapper = mapper;
        this.time = time;
        this.frontendOrigin = normalizeOrigin(frontendOrigin);
    }

    public record NotificationAction(String text, String url) {
        public NotificationAction {
            if (text == null || text.isBlank()) throw new IllegalArgumentException("Notification action text is required");
            if (url == null || url.isBlank()) throw new IllegalArgumentException("Notification action URL is required");
        }
    }

    @Transactional public void queue(WorkSession session, String eventType, String message) {
        queue(session, eventType, message, List.of());
    }

    @Transactional public void queue(WorkSession session, String eventType, String message,
                                     List<NotificationAction> actions) {
        queue(session.getSettlement(), session, session.getOperation(), eventType, category(eventType), message, actions);
    }

    @Transactional public void queue(WorkOperation operation, String eventType, String message) {
        queue(operation.getSettlement(), null, operation, eventType, category(eventType), message, List.of());
    }

    @Transactional public void queue(Settlement settlement, String eventType, String message) {
        queue(settlement, null, null, eventType, category(eventType), message, List.of());
    }

    @Transactional public void queue(Settlement settlement, String eventType,
                                     NotificationEventCategory category, String message) {
        queue(settlement, null, null, eventType, category, message, List.of());
    }

    public NotificationAction adminAction(String text, WorkSession session) {
        return action(text, "/admin/work-sessions/" + session.getId());
    }

    public NotificationAction publicAction(String text, WorkSession session) {
        return action(text, "/p/" + session.getSettlement().getPublicSlug() + "/session/" + session.getId());
    }

    public NotificationAction sharePublicAction(String text, WorkSession session, String shareText) {
        String reportUrl = absolute("/p/" + session.getSettlement().getPublicSlug() + "/session/" + session.getId());
        String shareUrl = "https://t.me/share/url?url=" + encode(reportUrl) + "&text=" + encode(shareText == null ? "" : shareText);
        return new NotificationAction(text, shareUrl);
    }

    public String absolute(String path) {
        if (path == null || path.isBlank()) return frontendOrigin;
        if (path.startsWith("https://") || path.startsWith("http://")) return requireHttpUrl(path);
        return frontendOrigin + (path.startsWith("/") ? path : "/" + path);
    }

    private NotificationAction action(String text, String path) {
        return new NotificationAction(text, absolute(path));
    }

    private void queue(Settlement settlement, WorkSession session, WorkOperation operation,
                       String eventType, NotificationEventCategory category, String message,
                       List<NotificationAction> actions) {
        Instant eventAt = time.now();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", eventType);
        payload.put("message", message);
        payload.put("settlementId", settlement == null ? null : settlement.getId());
        payload.put("settlementName", settlement == null ? null : settlement.getName());
        payload.put("workSessionId", session == null ? null : session.getId());
        payload.put("operationId", operation == null ? null : operation.getId());
        payload.put("createdAt", eventAt);
        List<NotificationAction> safeActions = actions == null ? List.of() : actions.stream()
            .filter(java.util.Objects::nonNull)
            .limit(6)
            .map(action -> new NotificationAction(limit(action.text(), 64), requireHttpUrl(action.url())))
            .toList();
        if (!safeActions.isEmpty()) {
            Map<String, Object> telegram = new LinkedHashMap<>();
            telegram.put("disableWebPagePreview", true);
            telegram.put("actions", safeActions);
            payload.put("telegram", telegram);
        }
        final String json;
        try { json = mapper.writeValueAsString(payload); }
        catch (JsonProcessingException exception) {
            log.error("Could not serialize SnowOps notification intent {}", eventType, exception); return;
        }
        UUID settlementId = settlement == null ? null : settlement.getId();
        UUID sessionId = session == null ? null : session.getId();
        UUID operationId = operation == null ? null : operation.getId();
        String key = sha256(eventType + '|' + value(settlementId) + '|' + value(sessionId) + '|' + value(operationId) + '|' + json);
        events.enqueue(UUID.randomUUID(), settlementId, sessionId, operationId, eventType,
            category == null ? NotificationEventCategory.SYSTEM : category, json, key, eventAt);
    }

    static NotificationEventCategory category(String eventType) {
        if (eventType == null) return NotificationEventCategory.SYSTEM;
        return switch (eventType) {
            case "SEASON_ADJUSTMENT_RECORDED", "SEASON_ADJUSTMENT_APPROVED", "SEASON_ADJUSTMENT_REJECTED",
                 "CONTRACTOR_CLAIM_SUBMITTED", "FINANCIAL_DISPUTE_OPENED", "FINANCIAL_DISPUTE_RESOLVED",
                 "COST_RULE_CHANGED", "MATERIAL_RECORDED" -> NotificationEventCategory.FINANCE;
            case "SEASON_ACTIVATED", "SEASON_CLOSED", "SEASON_COPIED", "OPERATION_CREATED",
                 "OPERATION_UPDATED", "OPERATION_COMPLETED", "CORRECTIVE_SESSION_CREATED" -> NotificationEventCategory.OPERATIONS;
            case "REPORT_PUBLISHED", "REPORT_CORRECTED", "REPORT_REVOKED", "REPORT_SNAPSHOT_PUBLISHED", "SESSION_PUBLISHED" -> NotificationEventCategory.REPORTS;
            case "GPS_BATCH_ACCEPTED", "GPS_BATCH_FLAGGED", "GPS_HEALTH_LOST", "SESSION_RECALCULATED" -> NotificationEventCategory.GPS;
            case "SESSION_CREATED", "DRIVER_LINK_ROTATED", "DRIVER_LINK_REVOKED", "SESSION_STARTED",
                 "SESSION_PAUSED", "SESSION_RESUMED", "SESSION_COMPLETED", "SESSION_CANCELLED",
                 "DRIVER_CONSENT_ACCEPTED", "DRIVER_SYNC_REPORTED", "DRIVER_INPUT_CLOSED" -> NotificationEventCategory.DRIVER;
            case "INCIDENT_RECORDED", "INCIDENT_RESOLVED" -> NotificationEventCategory.INCIDENTS;
            default -> NotificationEventCategory.SYSTEM;
        };
    }

    private String normalizeOrigin(String raw) {
        String candidate = raw == null ? "" : raw.trim();
        String validated = requireHttpUrl(candidate);
        return validated.endsWith("/") ? validated.substring(0, validated.length() - 1) : validated;
    }

    private String requireHttpUrl(String raw) {
        try {
            URI uri = URI.create(raw);
            String scheme = uri.getScheme();
            if ((scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http")))
                || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("Only absolute HTTP(S) notification links are allowed");
            }
            return uri.toString();
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid notification link", exception);
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String limit(String value, int max) {
        if (value == null) return "";
        String normalized = value.trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }

    private String value(Object value) { return value == null ? "" : value.toString(); }
    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable", exception); }
    }
}
