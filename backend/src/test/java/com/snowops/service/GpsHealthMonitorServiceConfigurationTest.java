package com.snowops.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class GpsHealthMonitorServiceConfigurationTest {
    @Test
    void rejectsLostThresholdNotGreaterThanDelayedThreshold() {
        AuditService auditService = mock(AuditService.class);

        assertThatThrownBy(() -> new GpsHealthMonitorService(auditService, 120, 60))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
