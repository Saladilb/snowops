package com.snowops.service;

import com.snowops.common.DomainEnums.BillingMode;
import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.common.DomainException;
import com.snowops.data.OperationsRepository;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.model.Settlement;
import com.snowops.model.RoadSegment;
import com.snowops.model.Vehicle;
import com.snowops.model.WeatherEvent;
import com.snowops.model.WorkOperation;
import com.snowops.model.WorkSession;
import com.snowops.web.ApiModels.WorkSessionRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
class WorkSessionCreationIntegrityTest {
    @Mock SnowOpsRepository repository;
    @Mock TrackingRepository trackingRepository;
    @Mock OperationsRepository operationsRepository;
    @Mock ApiMapper mapper;
    @Mock DriverLinkService driverLinkService;
    @Mock DriverWebSessionService driverWebSessionService;
    @Mock CoverageFinalizationService coverageFinalizationService;
    @Mock OperationLifecycleService operationLifecycleService;
    @Mock AuditService auditService;
    @Mock WorkSessionQueryService queryService;
    @Mock NotificationService notifications;

    private WorkSessionService service;

    @BeforeEach
    void setUp() {
        service = new WorkSessionService(repository, trackingRepository, operationsRepository, mapper,
            driverLinkService, driverWebSessionService, coverageFinalizationService, operationLifecycleService,
            auditService, new WorkSessionStateMachine(), queryService, notifications, false);
    }

    @Test
    void refusesSessionWithoutFrozenRoadScope() {
        UUID settlementId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);
        when(repository.roadsForSession(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.create(request(settlementId, null), "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("ROAD_SCOPE_EMPTY");
        verify(operationsRepository, never()).freezeRoadScope(any(), any(), any());
    }

    @Test
    void refusesInactiveVehicle() {
        UUID settlementId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        Vehicle vehicle = new Vehicle();
        vehicle.setId(vehicleId);
        vehicle.setSettlement(settlement);
        vehicle.setActive(false);
        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);
        when(repository.require(Vehicle.class, vehicleId)).thenReturn(vehicle);

        assertThatThrownBy(() -> service.create(request(settlementId, vehicleId), "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("VEHICLE_INACTIVE");
    }


    @Test
    void refusesExcessiveMinimumBillableTimeDefensively() {
        UUID settlementId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);

        WorkSessionRequest request = new WorkSessionRequest(settlementId, null, null, null, null, null, null, "Водитель", "Снегопад", WorkSessionMode.REAL, 1_000, 10_081, BillingMode.HOURLY, 0L, 0, 10000, null, null, false, 60, false, 10, 60);

        assertThatThrownBy(() -> service.create(request, "admin"))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("MIN_BILLABLE_MINUTES_INVALID");
        verify(driverLinkService, never()).issueInitial(any(), any());
    }

    @Test
    void bindsFirstExplicitWeatherToLockedOperationAndSession() {
        UUID settlementId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID weatherId = UUID.randomUUID();
        Settlement settlement = new Settlement();
        settlement.setId(settlementId);
        WeatherEvent weather = new WeatherEvent();
        weather.setId(weatherId);
        weather.setSettlement(settlement);
        WorkOperation operation = new WorkOperation();
        operation.setId(operationId);
        operation.setSettlement(settlement);
        RoadSegment road = mock(RoadSegment.class);

        when(repository.require(Settlement.class, settlementId)).thenReturn(settlement);
        when(repository.require(WeatherEvent.class, weatherId)).thenReturn(weather);
        when(operationsRepository.requireOperationForUpdate(operationId)).thenReturn(operation);
        when(repository.roadsForSession(any())).thenReturn(List.of(road));

        WorkSessionRequest request = new WorkSessionRequest(settlementId, operationId, null, weatherId, null, null, null, "Водитель", "Снегопад", WorkSessionMode.REAL, 1_000, 0, BillingMode.HOURLY, 0L, 0, 10000, null, null, false, 60, false, 10, 60);

        service.create(request, "admin");

        assertThat(operation.getWeatherEvent()).isSameAs(weather);
        ArgumentCaptor<WorkSession> sessionCaptor = ArgumentCaptor.forClass(WorkSession.class);
        verify(repository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getWeatherEvent()).isSameAs(weather);
        verify(operationsRepository).requireOperationForUpdate(operationId);
        var order = inOrder(operationsRepository, repository);
        order.verify(operationsRepository).flush();
        order.verify(repository).save(any(WorkSession.class));
    }

    private WorkSessionRequest request(UUID settlementId, UUID vehicleId) {
        return new WorkSessionRequest(settlementId, null, null, null, null, null, vehicleId, "Водитель", "Снегопад", WorkSessionMode.REAL, 1_000, 0, BillingMode.HOURLY, 0L, 0, 10000, null, null, false, 60, false, 10, 60);
    }
}
