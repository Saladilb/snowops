# SnowOps v29 — Technical MVP hardening pass

## Цель

Версия v29 не добавляет предметные модули. Она закрывает наиболее опасный разрыв v28: наличие зрелой конструкции без воспроизводимого доказательства того, что проверяется и развёртывается один и тот же артефакт.

## Реализовано

1. Production Compose переведён на prebuilt-image-only: удалены `build` и локальные fallback application images.
2. Добавлен fail-closed release preflight с manifest: release version, source commit, source archive SHA-256, Compose SHA-256, обязательные secrets и image references.
3. Backend/frontend версии синхронизированы на `0.29.0`, каноническая версия — `29`.
4. `/actuator/prometheus` защищён отдельным bearer token внутри приложения; nginx остаётся дополнительной границей.
5. Production rate limiting при недоступности Redis работает `FAIL_CLOSED`; local fallback остаётся только явным non-production режимом.
6. Добавлены executable Testcontainers/Failsafe suites:
   - конкурентный replay одного idempotency key;
   - changed-body и corrupted-receipt cases;
   - конкурентное закрепление operation weather;
   - database guards V43;
   - upgrade V42→V43 с нормализуемым и неоднозначным legacy state;
   - cross-tenant/CSRF/metrics security boundaries.
7. Добавлены post-migration SQL assertions.
8. Backup gate заменён на destructive restore rehearsal с fingerprint БД и media.
9. CI production contour проверяет release manifest, точные loaded image IDs, application-level metrics auth и migrated invariants.
10. Добавлены v29 frontend/cross-layer contracts и обновлены статические контракты под prebuilt release model.
11. Production-like CI сохраняет PostGIS `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` baseline для closest-road и coverage-candidate query shapes. Это evidence для сравнения релизов, а не фиктивный PASS-порог на shared runner.

## Честные ограничения текущего архива

В среде формирования ZIP отсутствуют Docker и Maven runtime/dependencies. Поэтому новые Testcontainers/PostGIS suites, `mvn verify`, production Compose acceptance, browser E2E и destructive restore rehearsal здесь не выполнялись. Их статус — `NOT RUN`, а не `PASS`. Они включены в обязательный GitHub Actions release gate и должны быть выполнены до принятия MVP.

Полевой GPS-тест, пользовательское исследование, цена, юридическая адаптация и экономика продукта не являются результатом этого технического прохода. Они остаются следующим gate после одного полностью зелёного release run.
