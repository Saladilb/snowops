package com.snowops.common;

/** Bounds list endpoints so a pilot deployment cannot accidentally load an unlimited history. */
public final class ListLimits {
    private ListLimits() {
    }

    public static int resolve(Integer requested, int defaultLimit, int maxLimit) {
        int value = requested == null ? defaultLimit : requested;
        if (value < 1 || value > maxLimit) {
            throw DomainException.badRequest("LIST_LIMIT_INVALID",
                "Параметр limit должен быть от 1 до " + maxLimit + '.');
        }
        return value;
    }
}
