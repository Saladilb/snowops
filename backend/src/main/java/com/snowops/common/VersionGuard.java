package com.snowops.common;

public final class VersionGuard {
    private VersionGuard() {
    }

    public static void require(Long expectedVersion, long actualVersion, String entityLabel) {
        if (expectedVersion == null) {
            throw DomainException.badRequest("EXPECTED_VERSION_REQUIRED",
                "Передайте expectedVersion для защиты от изменения устаревших данных: " + entityLabel + ".");
        }
        if (expectedVersion.longValue() != actualVersion) {
            throw DomainException.conflict("STALE_WRITE",
                "Данные уже изменились другим пользователем. Обновите страницу и повторите действие: " + entityLabel + ".");
        }
    }
}
