# SnowOps pre-MVP verification debt

Этот файл отделяет качество реализации от доказательства исполнения. До специального pre-MVP этапа пункты ниже не запускаются после каждого ZIP и не блокируют дальнейшее улучшение продукта. Их нельзя помечать PASS по статическому анализу.

## Build and dependency gate

- backend clean Maven compile/package;
- backend unit tests;
- frontend locked install;
- TypeScript typecheck;
- Vite production build;
- dependency/license/secret/misconfiguration scans.

## Database and concurrency gate

- PostgreSQL/PostGIS Testcontainers suite;
- Flyway empty install и upgrade существующей схемы;
- V42→V43 legacy migration scenarios;
- V43→V44 driver-input/corrective lineage migration scenarios;
- V44→V45 season lifecycle, tenant notification targets and recovery quarantine migration scenarios;
- V45→V46 mandatory season binding, close snapshots, notification intent fan-out and recovery object-storage migration scenarios;
- V46→V50 season guards, two-person and aggregate anti-splitting governance, recovery revisions/two-phase promotion, notification SENDING/DLQ/replay lifecycle and activation lifecycle;
- V48→V50 upgrade: replacement table/backfill-free rollout, existing FAILED notification DLQ backfill, stable actor ID backfill, product-mode default and activation/pairing tables;
- concurrent recovery repair/re-import, promotion, supersede, retention purge and orphan GC with package→replacement lock ordering;
- notification target update/disable racing atomic fan-out snapshot creation;
- immutable DLQ replay lineage, concurrent duplicate replay request and source-row retention/redaction;
- concurrent financial decisions on separate sessions of one operation, cumulative threshold and changed exposure during second approval;
- concurrent closed-season adjustments around the cumulative threshold and stable-ID self-approval rejection;
- concurrent weather binding;
- concurrent idempotency receipt;
- atomic final driver sync vs concurrent GPS/evidence/review;
- driver input expiry, force-close reason and immutable closure constraints;
- corrective lineage and unresolved-child publication blocking;
- immutable report/history constraints;
- tenant and settlement boundary assertions.
- recovery v2/v3 envelope SHA/session/HMAC mismatch, duplicate import and streamed encrypted content round-trip;
- recovery object-storage staging/finalization/reconciliation, retention purge and legal hold;
- recovery access matrix: manager, viewer, foreign tenant and corrective-session linkage;
- concurrent season creation/activation/operation creation/closing and closed-season mutation guards;
- legacy operation season mapping: unique match, generated legacy period, configured overlap and fail-closed ambiguity;
- immutable close snapshot vs report archival and retention;
- tenant notification category routing, destination masking, target cancellation, fan-out retry and SSRF revalidation;
- notification event commit succeeds while target decrypt/DNS/SSRF/fan-out fails;
- webhook target update/disable race with claimed remote delivery;
- onboarding readiness transitions from empty settlement through real-operation readiness;
- viewer read-only readiness and manager-only notification/recovery panels;
- TEST exclusion from public history, seasonal amounts, materials, incidents and coverage;
- season aggregation by `season_budget_id` for late publication outside the configured calendar period;
- season close racing report correction/revocation, financial decision, coverage override, evidence retention and report archival;
- closed-season amendments, duplicate reversal prevention and immutable base snapshot;
- recovery v4 manifest/media digest, unsafe header rejection, media count limits and driver-session HMAC;
- purged recovery explicit re-import, content revision, unresolved quarantine retention and legal hold;
- notification SENDING lease recovery, disable/update during in-flight send and at-least-once duplicate delivery;
- notification terminal purge, failed payload redaction and retry prohibition after redaction;

## Runtime gate

- demo Compose lifecycle;
- production-like Compose без rebuild;
- TLS/CSP/CORS/security headers;
- application metrics bearer boundary;
- Redis unavailable and `Redis.execute() == null` scenarios for strict and operational rate limits;
- background jobs, leases, restart recovery;
- backup, destructive mutation, atomic restore and media reconciliation.

## Frontend and device gate

- component/render tests;
- Chromium lifecycle;
- Android Chrome;
- iOS Safari/WebKit;
- reload, hidden tab, locked screen and power saving;
- long offline session, queue recovery and storage pressure;
- remote completion/review/publish while the phone is offline;
- recovery export and explicit-delete protection for rejected, expired and corrupted GPS/media/lifecycle records;
- recovery v4 export with multi-hundred-megabyte media, incremental hashing, storage pressure and browser cancellation;
- recovery bundle download/import after page reload and after previous content retention purge;
- GPS permission denial/recovery and real poor-signal behaviour.

## Performance gate

- seeded road/GPS dataset;
- multiple concurrent vehicles;
- ingestion, PostGIS matching and recalculation throughput;
- p50/p95/p99, memory, CPU, DB size and lock waits;
- bounded operation workspace and list queries on multi-season datasets;
- financial aggregate scenarios: partial approval, rejection, TEST exclusion, materials and unpriced materials;
- public reads during ingestion;
- retention/cleanup and report publication;
- regression thresholds against the accepted baseline.

## Product field gate

- новый объект проходит `FIRST_SNOWFALL` от создания территории до первого результата без ручного заведения внутренних справочников;
- настройка малого объекта укладывается в целевые 10–15 минут при корректных OSM-данных;
- Telegram pairing: успешная deep-link, истёкший/повторный/чужой token, повторное нажатие и отсутствие дублирующего target;
- viewer не видит управляющие activation-действия, manager видит и выполняет их;
- первый TEST-выезд не загрязняет официальные показатели, но даёт водителю рабочую ссылку и председателю полезный результат;
- full real operation from weather event to public report;
- observed administrator onboarding;
- observed driver flow;
- time-to-create-operation, time-to-review and time-to-publish;
- usability failures and terminology corrections;
- explicit decision on which extended modules remain in the paid pilot.


## v38 result-delivery gate

- deliver `SESSION_COMPLETED` and `REPORT_PUBLISHED` through a real Telegram bot and verify inline button URLs;
- verify that webhook consumers tolerate the new structured `telegram.actions` payload;
- verify clipboard/native-share behavior on Android Chrome, iOS Safari and desktop browsers;
- verify that only `ActivationCampaign.first_session_id` can expose a TEST report publicly;
- verify current-page behavior before and after `FIRST_SNOWFALL → SETTLEMENT` conversion;
- verify public road summary counts against frozen report-snapshot roads;
- verify public-page accessibility, mobile layout, service-worker update and stale-cache replacement.

## v39 resident-response gate

At the dedicated pre-MVP verification gate execute, at minimum:

- Flyway clean install and v50-to-v51 upgrade with existing settlements and media objects;
- concurrent duplicate resident reports for the same road/type, including photo and no-photo races;
- moderation visibility: NEW text/photo must not appear in the public issue list before confirmation;
- public-code status lookup for NEW, CONFIRMED, PLANNED, IN_PROGRESS, RESOLVED and REJECTED;
- repeat-run creation with one frozen road, active-season enforcement, driver link, completion, publication and automatic issue resolution;
- resident photo staging/finalization, object reconciliation, backup/restore and retention protection;
- all four public visibility profiles and compact/expanded rendering;
- empty winter plan (`0 of 0`) and live-versus-published wording;
- public polling/cache headers under a residents-chat traffic burst;
- contractor summary, portfolio summary and first-snowfall season-continuation decision;
- Android/iOS public issue form, image upload, clipboard/share and accessibility keyboard flow.


## v40 governed-settlement gate

- Execute V52 both on an empty database and as an upgrade from V51, including legacy `CONVERTED` activation rows.
- Verify complaint intake modes, private/public text separation and photo moderation against real HTTP requests.
- Verify relevant-session road-scope selection and manual targeted-run assignment with and without a prior run.
- Verify issue lifecycle transitions occur on start, cancel and publish and that GET requests remain read-only.
- Verify contractor publication and financial status combinations.
- Verify the commercial sequence `INTEREST_CONFIRMED → COMMERCIAL_REVIEW → CONTRACTED → SEASON_ACTIVE`.


## v41 resident-resolution truth gate

- Execute V53 on an empty database and as an upgrade from V52; verify legacy public descriptions/photos are safely revoked.
- Verify a published repeat resolves only when the issue road final status is `COVERED`.
- Verify a failed repeat leaves the issue open and allows a new repeat.
- Verify explicit manager resolution survives later publication.
- Verify vehicle/contractor mismatch is rejected and active contractor tariffs remain usable.
- Verify REAL zero-tariff runs fail while explicit non-billable TEST runs remain zero.
- Verify old-season sessions are not suggested outside the 120-day window.
- Verify public APIs never return internal resolution notes.
- Verify `SEASON_ACTIVE` cannot be restarted through `/activation/start`.

## v42 pre-MVP static-freeze gate

- Execute V53/V54 on an empty database and as an upgrade from V52, preserving manually redacted publication data and marking only ambiguous legacy rows for publication review.
- If any ad-hoc environment applied the original v41 V53 despite the no-runtime policy, back it up and verify an explicit Flyway checksum repair/rebuild procedure; transparent checksum compatibility is not claimed.
- Verify closed `RESOLVED` and `REJECTED` issues can complete publication review without reopening their operational lifecycle.
- Exercise every issue type: only `NOT_CLEANED` may auto-resolve from final `COVERED`; snow bank, blocked access, slippery area, property damage and other issues require explicit manager confirmation.
- Generate a repeat-run financial preview for non-billable TEST, active contractor rate, relevant-session inheritance, contractor default and manual tariff sources.
- Verify preview displays billing mode, hourly rate, fixed fee, minimum billable duration, rounding, night coefficient/window and tariff source exactly as persisted to the created session.
- Change the issue version, vehicle, contractor assignment or active tariff between preview and creation; the fingerprint must become invalid and session creation must fail closed.
- Verify vehicle/contractor ownership under concurrent reassignment and confirm a mismatched resource pair cannot pass the preview or creation transaction.
- Verify active-season settlements default targeted runs to `REAL` even when the relevant source session was a pilot `TEST`; explicit TEST remains possible only by a deliberate manager choice.
- Verify `SEASON_ACTIVE` restart protection against historical/out-of-order campaigns and the V54 partial unique index under concurrent activation.
- Verify broad resident-issue notifications contain only the public response and never the internal resolution comment.
- Run the full resident lifecycle in PostgreSQL/object storage/browser/mobile: submit, deduplicate, moderate, publication review, preview, confirm, create run, start, cancel, publish, auto/manual resolution and public status lookup.
