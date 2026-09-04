package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.common.DomainEnums.TargetLevel;
import com.snowops.common.VersionGuard;
import com.snowops.common.DomainException;
import com.snowops.data.ResidentIssueRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.CleaningPlan;
import com.snowops.model.CleaningPlanSegment;
import com.snowops.model.Contractor;
import com.snowops.model.ContractorRate;
import com.snowops.model.ResidentIssue;
import com.snowops.model.RoadSegment;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.WorkSessionRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueView;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunPreview;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static com.snowops.common.DomainEnums.ResidentIssueStatus.CONFIRMED;
import static com.snowops.common.DomainEnums.ResidentIssueStatus.PLANNED;

/** Creates targeted repeat work only after an explicit tariff preview confirmation. */
@Service
public class ResidentRepeatRunService {
    private final SnowOpsRepository repository;
    private final ResidentIssueRepository issues;
    private final WorkSessionCreationService sessions;
    private final ResidentRepeatRunBillingService billing;
    private final AuditService audit;

    public ResidentRepeatRunService(SnowOpsRepository repository,
                                    ResidentIssueRepository issues,
                                    WorkSessionCreationService sessions,
                                    ResidentRepeatRunBillingService billing,
                                    AuditService audit) {
        this.repository = repository;
        this.issues = issues;
        this.sessions = sessions;
        this.billing = billing;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public ResidentRepeatRunPreview preview(UUID issueId, ResidentRepeatRunRequest request) {
        ResidentIssue issue = repository.require(ResidentIssue.class, issueId);
        RepeatContext context = context(issue, request, false);
        return billing.resolve(issue, context.vehicle(), context.contractor(),
            issue.getLinkedWorkSession(), request).preview();
    }

    @Transactional
    public ResidentIssueView create(UUID issueId, ResidentRepeatRunRequest request, String username,
                                    java.util.function.Function<ResidentIssue, ResidentIssueView> viewMapper) {
        ResidentIssue issue = issues.requireForUpdate(issueId);
        if (issue.getStatus() != CONFIRMED) {
            throw DomainException.conflict("RESIDENT_ISSUE_REPEAT_STATUS_INVALID",
                "Целевой выезд создаётся только после подтверждения и модерации обращения.");
        }
        if (issue.getRepeatSession() != null) return viewMapper.apply(issue);
        ResidentRepeatRunRequest options = request == null ? emptyRequest() : request;
        if (options.expectedVersion() != null) {
            VersionGuard.require(options.expectedVersion(), issue.getVersion(), "обращение жителя");
        }
        RepeatContext context = context(issue, options, true);
        ResidentRepeatRunBillingService.ResolvedBilling resolved = billing.resolve(
            issue, context.vehicle(), context.contractor(), issue.getLinkedWorkSession(), options);
        if (!Boolean.TRUE.equals(options.tariffConfirmed())
            || options.tariffFingerprint() == null
            || !options.tariffFingerprint().equals(resolved.preview().fingerprint())) {
            throw DomainException.conflict("RESIDENT_REPEAT_TARIFF_CONFIRMATION_REQUIRED",
                "Условия оплаты изменились или не были подтверждены. Обновите финансовый preview и подтвердите его заново.");
        }

        WeatherEvent weather = context.weather();
        if (weather == null) weather = createIssueWeatherEvent(issue);
        CleaningPlan plan = createSingleRoadPlan(issue);
        WorkSession parent = issue.getLinkedWorkSession();
        ResidentRepeatRunPreview tariff = resolved.preview();
        String driverName = blankToNull(options.driverName());
        if (driverName == null) {
            driverName = parent != null && blankToNull(parent.getDriverName()) != null
                ? parent.getDriverName()
                : context.contractor() != null && blankToNull(context.contractor().getContactName()) != null
                    ? context.contractor().getContactName() : "Ответственный водитель";
        }

        WorkSessionView created = sessions.createWithExplicitTariff(new WorkSessionRequest(
            issue.getSettlement().getId(), null, null,
            weather.getId(), plan.getId(), context.contractor() == null ? null : context.contractor().getId(),
            context.vehicle().getId(), driverName,
            "Выезд по обращению " + issue.getPublicCode() + ": " + issue.getRoadSegment().getName(),
            tariff.sessionMode(), tariff.hourlyRateRub(), tariff.minBillableMinutes(),
            tariff.billingMode(), tariff.fixedFeeRub(), tariff.roundingMinutes(),
            tariff.nightRateMultiplierBps(),
            "Создано из подтверждённого обращения жителей " + issue.getPublicCode()
                + "; тариф подтверждён управляющим, источник=" + tariff.tariffSource() + ".",
            "Назначен целевой проезд по обращению жителей.",
            parent != null && parent.isMediaCaptureEnabled(),
            parent == null ? 60 : parent.getPhotoIntervalSeconds(),
            parent != null && parent.isVideoCaptureEnabled(),
            parent == null ? 10 : parent.getVideoClipSeconds(),
            parent == null ? 60 : parent.getVideoIntervalSeconds()), actor(username));
        plan.setActive(false);
        WorkSession createdSession = repository.require(WorkSession.class, created.id());
        ContractorRate snapshot = resolved.tariffSnapshot();
        if (createdSession.getTariffSnapshot() == null && snapshot != null) {
            createdSession.setTariffSnapshot(snapshot);
            createdSession.setNightRateMultiplierBps(tariff.nightRateMultiplierBps());
        }
        issue.setRepeatSession(createdSession);
        issue.setStatus(PLANNED);
        issue.setResolutionComment(null);
        issue.setPublicResolutionComment(null);
        audit.settlement(issue.getSettlement(), AuditEventType.RESIDENT_REPEAT_RUN_CREATED,
            actor(username), "ADMIN",
            "По обращению " + issue.getPublicCode() + " создан целевой выезд " + created.id()
                + "; тариф=" + tariff.tariffSource() + "; fingerprint=" + tariff.fingerprint() + ".");
        return viewMapper.apply(issue);
    }

    private RepeatContext context(ResidentIssue issue, ResidentRepeatRunRequest request, boolean lockResources) {
        ResidentRepeatRunRequest options = request == null ? emptyRequest() : request;
        WorkSession parent = issue.getLinkedWorkSession();
        UUID vehicleId = options.vehicleId() == null
            ? parent == null || parent.getVehicle() == null ? null : parent.getVehicle().getId()
            : options.vehicleId();
        Vehicle vehicle = vehicleId == null ? null : lockResources
            ? repository.requireForUpdate(Vehicle.class, vehicleId)
            : repository.require(Vehicle.class, vehicleId);
        if (vehicle == null) {
            throw DomainException.conflict("RESIDENT_ISSUE_VEHICLE_SELECTION_REQUIRED",
                "Выберите технику для выезда: подходящий предыдущий выезд по этой дороге не найден.");
        }
        if (!vehicle.isActive() || (vehicle.getSettlement() != null
            && !vehicle.getSettlement().getId().equals(issue.getSettlement().getId()))) {
            throw DomainException.badRequest("RESIDENT_ISSUE_VEHICLE_INVALID",
                "Выбранная техника недоступна для этой территории.");
        }
        Contractor vehicleContractor = vehicle.getContractor();
        UUID contractorId = options.contractorId() == null
            ? vehicleContractor == null ? null : vehicleContractor.getId()
            : options.contractorId();
        Contractor contractor = contractorId == null ? null : lockResources
            ? repository.requireForUpdate(Contractor.class, contractorId)
            : repository.require(Contractor.class, contractorId);
        if (contractor != null && !contractor.getOrganization().getId()
            .equals(issue.getSettlement().getOrganization().getId())) {
            throw DomainException.badRequest("RESIDENT_ISSUE_CONTRACTOR_INVALID",
                "Выбранный подрядчик не относится к организации территории.");
        }
        if (options.contractorId() != null
            && (vehicleContractor == null || !vehicleContractor.getId().equals(contractor.getId()))) {
            throw DomainException.conflict("RESIDENT_ISSUE_VEHICLE_CONTRACTOR_MISMATCH",
                "Выбранная техника не закреплена за этим подрядчиком. Сначала измените назначение в карточке техники.");
        }
        WeatherEvent weather = options.weatherEventId() == null
            ? parent == null ? null : parent.getWeatherEvent()
            : repository.require(WeatherEvent.class, options.weatherEventId());
        if (weather != null && !weather.getSettlement().getId().equals(issue.getSettlement().getId())) {
            throw DomainException.badRequest("RESIDENT_ISSUE_WEATHER_INVALID",
                "Погодное основание относится к другой территории.");
        }
        return new RepeatContext(vehicle, contractor, weather);
    }

    private CleaningPlan createSingleRoadPlan(ResidentIssue issue) {
        RoadSegment road = issue.getRoadSegment();
        CleaningPlan plan = new CleaningPlan();
        plan.setSettlement(issue.getSettlement());
        plan.setName("Обращение " + issue.getPublicCode());
        plan.setDescription("Целевой проезд по подтверждённому обращению: " + safePublicText(issue));
        plan.setActive(true);
        repository.save(plan);
        repository.flush();
        CleaningPlanSegment segment = new CleaningPlanSegment();
        segment.setPlan(plan);
        segment.setRoadSegment(road);
        segment.setOrderIndex(0);
        segment.setRequired(true);
        segment.setTargetLevel(TargetLevel.MUST_CLEAN);
        repository.save(segment);
        return plan;
    }

    private WeatherEvent createIssueWeatherEvent(ResidentIssue issue) {
        WeatherEvent event = new WeatherEvent();
        event.setSettlement(issue.getSettlement());
        event.setType(com.snowops.common.DomainEnums.WeatherEventType.MANUAL_REASON);
        event.setSource(com.snowops.common.DomainEnums.WeatherSource.ADMIN);
        event.setStartedAt(Instant.now());
        event.setFactText("Целевой выезд по подтверждённому обращению жителей.");
        event.setComment("Автоматически создано для обращения " + issue.getPublicCode() + ".");
        repository.save(event);
        return event;
    }

    private ResidentRepeatRunRequest emptyRequest() {
        return new ResidentRepeatRunRequest(null, null, null, null, null, null, null,
            null, null, null, null, false, null);
    }

    private String safePublicText(ResidentIssue issue) {
        return issue.getPublicDescription() == null || issue.getPublicDescription().isBlank()
            ? "Подтверждённая зимняя проблема на выбранной улице."
            : issue.getPublicDescription();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String actor(String username) {
        return username == null || username.isBlank() ? "admin" : username;
    }

    private record RepeatContext(Vehicle vehicle, Contractor contractor, WeatherEvent weather) {
    }
}
