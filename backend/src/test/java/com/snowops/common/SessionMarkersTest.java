package com.snowops.common;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static com.snowops.common.DomainEnums.WorkSessionMode.*;

class SessionMarkersTest {
    @Test
    void derivesModeOnlyForSnapshotsProducedBeforeSchemaV7() {
        assertThat(SessionMarkers.fromLegacyReason("[ТЕСТ] Кабинетная приёмка")).isEqualTo(TEST);
        assertThat(SessionMarkers.fromLegacyReason("  [test] smoke")).isEqualTo(TEST);
        assertThat(SessionMarkers.fromLegacyReason("Уборка после снегопада")).isEqualTo(REAL);
        assertThat(SessionMarkers.fromLegacyReason(null)).isEqualTo(REAL);
    }
}
