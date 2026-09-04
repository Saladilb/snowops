# SnowOps security boundary matrix v42

Этот документ фиксирует минимальный обязательный интеграционный gate. Проверка выполняется HTTP-запросами к реальному Spring Security contour, а не поиском вызовов `access.require...` в исходниках.

| Субъект | Ресурс/команда | Ожидание |
|---|---|---|
| SYSTEM_ADMIN | любой settlement/admin endpoint | разрешено согласно бизнес-валидации |
| ORG_ADMIN | settlement своей организации | разрешено |
| ORG_ADMIN | чужая организация | 403 |
| SETTLEMENT_ADMIN | свой settlement, mutation с CSRF | разрешено |
| SETTLEMENT_ADMIN | чужой settlement | 403 |
| SETTLEMENT_VIEWER | чтение своего settlement | 200 |
| SETTLEMENT_VIEWER | чтение чужого settlement | 403 |
| SETTLEMENT_VIEWER | административная mutation | 403 |
| CONTRACTOR | только явно доступные contractor flows | разрешено |
| CONTRACTOR | административное review/publication | 403 |
| Driver cookie | конкретный work session | разрешено в пределах driver API |
| Driver cookie | другой work session/admin API | 403/404 |
| Anonymous | public signed report | 200 |
| Anonymous | raw GPS/admin API | 401/403 |
| Любой admin без CSRF | state-changing admin endpoint | 403 |
| Запрос без metrics bearer | `/actuator/prometheus` напрямую к backend | 401 |
| Prometheus с отдельным token | `/actuator/prometheus` внутри сети | 200 |

`SecurityBoundaryIT` покрывает ключевые cross-tenant, CSRF и metrics случаи. Расширение нового endpoint считается незавершённым, пока для него не определена строка этой матрицы и интеграционный сценарий.
