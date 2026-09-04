package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.IncidentStatus;
import com.snowops.common.DomainEnums.WorkOperationStatus;
import com.snowops.common.DomainException;
import com.snowops.common.GeoSupport;
import com.snowops.common.MoneySupport;
import com.snowops.common.VersionGuard;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.OperationIncident;
import com.snowops.model.OperationMaterial;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import com.snowops.web.OperationApiModels.IncidentRequest;
import com.snowops.web.OperationApiModels.IncidentResolveRequest;
import com.snowops.web.OperationApiModels.IncidentView;
import com.snowops.web.OperationApiModels.MaterialRequest;
import com.snowops.web.OperationApiModels.MaterialView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OperationResourceService {
    private static final long MAX_MATERIAL_TOTAL_KOPECKS = 1_000_000_000_000L;

    private final OperationsRepository operations;
    private final SnowOpsRepository repository;
    private final AuditService audit;
    private final NotificationService notifications;
    private final OperationLifecycleService lifecycle;
    private final OperationViewMapper views;

    public OperationResourceService(OperationsRepository operations,
                                    SnowOpsRepository repository,
                                    AuditService audit,
                                    NotificationService notifications,
                                    OperationLifecycleService lifecycle,
                                    OperationViewMapper views) {
        this.operations = operations;
        this.repository = repository;
        this.audit = audit;
        this.notifications = notifications;
        this.lifecycle = lifecycle;
        this.views = views;
    }

    @Transactional
    public MaterialView addMaterial(UUID operationId, MaterialRequest request, String username) {
        WorkOperation operation = operations.requireOperationForUpdate(operationId);
        SeasonRules.requireMutable(operation);
        requireOpenForInput(operation, "добавить материал");
        OperationMaterial material = new OperationMaterial();
        material.setOperation(operation);
        material.setWorkSession(requireOperationSession(operation, request.workSessionId()));
        material.setMaterialType(request.materialType());
        material.setQuantity(request.quantity());
        material.setUnit(request.unit().trim());
        material.setUnitPriceKopecks(request.unitPriceRub() == null ? null
            : MoneySupport.rublesToKopecks(request.unitPriceRub()));
        Long total = request.totalAmountRub() == null ? null : MoneySupport.rublesToKopecks(request.totalAmountRub());
        if (total == null && material.getUnitPriceKopecks() != null) {
            total = MoneySupport.materialTotalKopecks(request.quantity(), material.getUnitPriceKopecks(),
                MAX_MATERIAL_TOTAL_KOPECKS);
        }
        material.setTotalAmountKopecks(total);
        material.setComment(normalize(request.comment()));
        material.setCreatedBy(actor(username));
        operations.save(material);
        audit.settlement(operation.getSettlement(), AuditEventType.MATERIAL_RECORDED, actor(username), "ADMIN",
            "В операции учтён материал: " + material.getMaterialType() + " " + material.getQuantity() + " " + material.getUnit());
        return views.material(material);
    }

    @Transactional(readOnly = true)
    public List<MaterialView> materials(UUID operationId) {
        operations.requireOperation(operationId);
        return operations.materials(operationId).stream().map(views::material).toList();
    }

    @Transactional
    public IncidentView addIncident(UUID operationId, IncidentRequest request, String username) {
        WorkOperation operation = operations.requireOperationForUpdate(operationId);
        SeasonRules.requireMutable(operation);
        requireOpenForInput(operation, "добавить инцидент");
        OperationIncident incident = new OperationIncident();
        incident.setOperation(operation);
        incident.setWorkSession(requireOperationSession(operation, request.workSessionId()));
        incident.setIncidentType(request.incidentType());
        incident.setDescription(request.description().trim());
        incident.setOccurredAt(request.occurredAt() == null ? Instant.now() : request.occurredAt());
        incident.setCreatedBy(actor(username));
        if ((request.lat() == null) != (request.lon() == null)) {
            throw DomainException.badRequest("INCIDENT_COORDINATES_INCOMPLETE",
                "Координаты инцидента должны содержать одновременно широту и долготу.");
        }
        if (request.lat() != null) incident.setPosition(GeoSupport.point(request.lat(), request.lon()));
        operations.save(incident);
        audit.settlement(operation.getSettlement(), AuditEventType.INCIDENT_RECORDED, actor(username), "ADMIN",
            "Зафиксирован инцидент: " + incident.getIncidentType() + ". " + incident.getDescription());
        notifications.queue(operation, "INCIDENT_RECORDED",
            "Инцидент в операции: " + incident.getIncidentType() + ". " + incident.getDescription());
        return views.incident(incident);
    }

    @Transactional
    public IncidentView resolveIncident(UUID incidentId, IncidentResolveRequest request, String username) {
        OperationIncident incident = operations.requireIncidentForUpdate(incidentId);
        SeasonRules.requireMutable(incident.getOperation());
        VersionGuard.require(request.expectedVersion(), incident.getVersion(), "инцидент");
        if (incident.getStatus() != IncidentStatus.OPEN) {
            throw DomainException.conflict("INCIDENT_ALREADY_CLOSED", "Инцидент уже закрыт.");
        }
        incident.setStatus(IncidentStatus.RESOLVED);
        incident.setResolvedAt(Instant.now());
        incident.setResolution(request.resolution().trim());
        audit.settlement(incident.getOperation().getSettlement(), AuditEventType.INCIDENT_RESOLVED,
            actor(username), "ADMIN", "Инцидент закрыт: " + incident.getResolution());
        notifications.queue(incident.getOperation(), "INCIDENT_RESOLVED",
            "Инцидент закрыт: " + incident.getResolution());
        lifecycle.synchronize(incident.getOperation().getId());
        operations.flush();
        return views.incident(incident);
    }

    @Transactional(readOnly = true)
    public List<IncidentView> incidents(UUID operationId) {
        operations.requireOperation(operationId);
        return operations.incidents(operationId).stream().map(views::incident).toList();
    }

    private void requireOpenForInput(WorkOperation operation, String action) {
        if (operation.getStatus() == WorkOperationStatus.REVIEWED
            || operation.getStatus() == WorkOperationStatus.PUBLISHED
            || operation.getStatus() == WorkOperationStatus.CANCELLED) {
            throw DomainException.conflict("WORK_OPERATION_INPUT_CLOSED",
                "Нельзя " + action + " для проверенной, опубликованной или отменённой операции.");
        }
    }

    private WorkSession requireOperationSession(WorkOperation operation, UUID sessionId) {
        if (sessionId == null) return null;
        WorkSession session = repository.require(WorkSession.class, sessionId);
        if (session.getOperation() == null || !session.getOperation().getId().equals(operation.getId())) {
            throw DomainException.badRequest("SESSION_OPERATION_MISMATCH", "Выезд не относится к выбранной операции.");
        }
        return session;
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "system" : username.trim();
    }

    private String normalize(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
