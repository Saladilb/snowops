package com.snowops.common;

import com.snowops.common.DomainEnums.WorkSessionMode;
import java.util.Locale;

/** Backward compatibility only for report snapshots produced before schema v7. */
public final class SessionMarkers {
    private SessionMarkers() { }

    public static WorkSessionMode fromLegacyReason(String reason) {
        if (reason == null) return WorkSessionMode.REAL;
        String normalized = reason.stripLeading().toUpperCase(Locale.ROOT);
        return normalized.startsWith("[ТЕСТ]") || normalized.startsWith("[TEST]")
            ? WorkSessionMode.TEST : WorkSessionMode.REAL;
    }
}
