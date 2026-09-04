#!/usr/bin/env python3
"""Cheap repository contracts that run without Maven, Node modules or Docker."""
from __future__ import annotations

import base64
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BACKEND = ROOT / "backend" / "src" / "main" / "java"
MODELS = BACKEND / "com" / "snowops" / "model"
MIGRATIONS = ROOT / "backend" / "src" / "main" / "resources" / "db" / "migration"
FRONTEND = ROOT / "frontend" / "src"

errors: list[str] = []

migration_files = sorted(MIGRATIONS.glob("V*__*.sql"))
versions: dict[int, list[str]] = {}
for path in migration_files:
    match = re.match(r"V(\d+)__", path.name)
    if not match:
        errors.append(f"Invalid Flyway migration name: {path.name}")
        continue
    versions.setdefault(int(match.group(1)), []).append(path.name)
for version, names in versions.items():
    if len(names) > 1:
        errors.append(f"Duplicate Flyway version V{version}: {', '.join(names)}")

migration_sql = "\n".join(path.read_text(encoding="utf-8", errors="ignore") for path in migration_files).lower()
for path in MODELS.glob("*.java"):
    source = path.read_text(encoding="utf-8")
    mapped_columns = re.findall(r'@Column\s*\(\s*name\s*=\s*"([^"]+)"', source)
    mapped_columns += re.findall(r'@JoinColumn\s*\(\s*name\s*=\s*"([^"]+)"', source)
    for column in mapped_columns:
        if column.lower() not in migration_sql:
            errors.append(f"{path.relative_to(ROOT)} maps column '{column}' absent from migrations")

java_source = "\n".join(path.read_text(encoding="utf-8", errors="ignore") for path in BACKEND.rglob("*.java"))
frontend_source = "\n".join(path.read_text(encoding="utf-8", errors="ignore") for path in FRONTEND.rglob("*.ts*"))
application_source = (ROOT / "backend" / "src" / "main" / "resources" / "application.yml").read_text(encoding="utf-8", errors="ignore")
production_source = (ROOT / "backend" / "src" / "main" / "resources" / "application-prod.yml").read_text(encoding="utf-8", errors="ignore")
nginx_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in ["deploy/nginx/default.conf.template", "frontend/nginx/default.conf"])

for forbidden, message in [
    ("MultipartFile.getBytes()", "Media uploads must remain streaming"),
    ('@PostMapping("/api/driver/exchange/{token}")', "Driver bootstrap token must not be a path parameter"),
    ('@GetMapping("/api/driver/session/{token}")', "Legacy driver token endpoint must not return"),
    ('? "/driver/" + driverLinkService.token', "Generated driver links must use a URL fragment"),
]:
    if forbidden in java_source:
        errors.append(message)

if "/driver#token=" not in java_source:
    errors.append("Driver links are not generated with a non-transmitted URL fragment")
if "window.history.replaceState({}, document.title, '/driver')" not in frontend_source:
    errors.append("Driver page does not clear bootstrap credentials from browser history")
if re.search(r"@RequestBody(?:\([^)]*\))?\s+Map<", java_source):
    errors.append("Controller request payloads must use validated DTOs, not raw Map")

if '<Route path="/driver/:token"' in frontend_source:
    errors.append("Legacy driver path-token route must not return")
if "X-SnowOps-Driver-Request" not in frontend_source or "class DriverRequestGuardFilter" not in java_source:
    errors.append("Driver cookie endpoints must retain the custom anti-CSRF request guard")
if 'simulated-test-route-enabled: ${SNOWOPS_FEATURE_TEST_ROUTE_ENABLED:true}' in application_source + production_source:
    errors.append("Simulated route must default to disabled outside the explicit demo profile")
if '@Profile("demo & !prod")' not in java_source or 'class DemoDriverController' not in java_source:
    errors.append("Simulated route endpoint must exist only in the explicit demo profile")
if "cleanupOrphanStaging(Instant olderThan, int limit, Set<String> protectedKeys)" not in java_source:
    errors.append("Staging cleanup must protect database-referenced media objects")
if "driverWebSessionService.revokeForWorkSession(session.getId());" not in java_source:
    errors.append("Driver-link rotation/revocation must revoke active cookie sessions")
if 'path("/api/driver")' not in java_source:
    errors.append("Driver cookie must be scoped to /api/driver")
if "public WorkSession resolve(String rawToken)" in java_source:
    errors.append("Driver web-session service must not leak a detached WorkSession outside its transaction")
if "public DriverSessionView driverView(UUID sessionId)" not in java_source:
    errors.append("Driver page mapping must reload the session inside a read-only transaction")
if re.search(r"(?:token|cookie)\.substring\(0,\s*(?:12|16)\)", java_source):
    errors.append("Rate-limit keys must fingerprint driver credentials instead of storing raw prefixes")

if "proxy_pass http://backend:8080/driver/" in nginx_source:
    errors.append("Legacy driver path tokens must never be proxied to the backend")
if nginx_source.count("return 302 /driver;") < 2 or nginx_source.count("access_log off;") < 2:
    errors.append("Both nginx layers must discard and avoid logging legacy path-token links")
for legacy_method in [
    "public int append(String token", "public GpsBatchResult appendBrowser(String token",
    "public int simulateTestRoute(String token", "public EvidenceMediaView upload(String token",
    "public DriverSessionView driverStart(String token", "public DriverSessionView driverConsent(String token",
    "public DriverSessionView driverPause(String token", "public DriverSessionView driverComplete(String token",
    "public UUID resolveId(String token", "public WorkSession resolve(String token",
]:
    if legacy_method in java_source:
        errors.append(f"Dead path-token service API must not return: {legacy_method}")
if '@Value("${snowops.features.simulated-test-route-enabled:true}")' in java_source:
    errors.append("Simulated route must default to disabled in Java as well as YAML")
compose_source = (ROOT / "docker-compose.yml").read_text(encoding="utf-8", errors="ignore")
prod_compose_source = (ROOT / "docker-compose.prod.yml").read_text(encoding="utf-8", errors="ignore")
if "SNOWOPS_FEATURE_TEST_ROUTE_ENABLED:-true" in compose_source:
    errors.append("Local compose must not silently enable the simulated route")
ci_source = (ROOT / '.github/workflows/ci.yml').read_text(encoding='utf-8', errors='ignore')
if 'build:' in prod_compose_source:
    errors.append("Production compose must deploy prebuilt images and must not contain build directives")
if 'VITE_ENABLE_TEST_ROUTE=false' not in ci_source:
    errors.append("Release frontend image must hard-disable demo route controls at image build time")

query_service_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionQueryService.java").read_text(encoding="utf-8", errors="ignore")
controller_source = (ROOT / "backend/src/main/java/com/snowops/web/WorkSessionController.java").read_text(encoding="utf-8", errors="ignore")
review_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionReviewService.java").read_text(encoding="utf-8", errors="ignore")
coverage_finalization_source = (ROOT / "backend/src/main/java/com/snowops/service/CoverageFinalizationService.java").read_text(encoding="utf-8", errors="ignore")
financial_decision_source = (ROOT / "backend/src/main/java/com/snowops/service/FinancialDecisionService.java").read_text(encoding="utf-8", errors="ignore")
operation_lifecycle_source = (ROOT / "backend/src/main/java/com/snowops/service/OperationLifecycleService.java").read_text(encoding="utf-8", errors="ignore")
operations_source = (ROOT / "backend/src/main/java/com/snowops/service/OperationsService.java").read_text(encoding="utf-8", errors="ignore")
retention_source = (ROOT / "backend/src/main/java/com/snowops/service/ReportRetentionService.java").read_text(encoding="utf-8", errors="ignore")
v29_source = (MIGRATIONS / "V29__finance_lifecycle_and_strict_history.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V29__finance_lifecycle_and_strict_history.sql").exists() else ""
v30_source = (MIGRATIONS / "V30__report_snapshot_evidence_and_terminal_history.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V30__report_snapshot_evidence_and_terminal_history.sql").exists() else ""
v35_source = (MIGRATIONS / "V35__comprehensive_lifecycle_integrity.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V35__comprehensive_lifecycle_integrity.sql").exists() else ""
evidence_controller_source = (ROOT / "backend/src/main/java/com/snowops/web/EvidenceController.java").read_text(encoding="utf-8", errors="ignore")
snapshot_service_source = (ROOT / "backend/src/main/java/com/snowops/service/ReportSnapshotService.java").read_text(encoding="utf-8", errors="ignore")
snapshot_record_source = (ROOT / "backend/src/main/java/com/snowops/service/PublishedReportSnapshot.java").read_text(encoding="utf-8", errors="ignore")
report_service_source = (ROOT / "backend/src/main/java/com/snowops/service/ReportService.java").read_text(encoding="utf-8", errors="ignore")
repository_source = (ROOT / "backend/src/main/java/com/snowops/data/SnowOpsRepository.java").read_text(encoding="utf-8", errors="ignore")
weather_provider_source = (ROOT / "backend/src/main/java/com/snowops/service/WeatherProviderService.java").read_text(encoding="utf-8", errors="ignore")
notification_dispatcher_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationDispatcher.java").read_text(encoding="utf-8", errors="ignore")
driver_session_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/DriverWebSessionRepository.java").read_text(encoding="utf-8", errors="ignore")
evidence_service_source = (ROOT / "backend/src/main/java/com/snowops/service/EvidenceService.java").read_text(encoding="utf-8", errors="ignore")
driver_input_policy_source = (ROOT / "backend/src/main/java/com/snowops/service/DriverInputPolicyService.java").read_text(encoding="utf-8", errors="ignore")
tracking_service_source = (ROOT / "backend/src/main/java/com/snowops/service/TrackingService.java").read_text(encoding="utf-8", errors="ignore")
media_storage_service_source = (ROOT / "backend/src/main/java/com/snowops/service/MediaStorageService.java").read_text(encoding="utf-8", errors="ignore")
retention_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/RetentionRepository.java").read_text(encoding="utf-8", errors="ignore")
public_view_source = (ROOT / "backend/src/main/java/com/snowops/service/PublicViewService.java").read_text(encoding="utf-8", errors="ignore")
season_aggregate_source = (ROOT / "backend/src/main/java/com/snowops/service/SeasonAggregateService.java").read_text(encoding="utf-8", errors="ignore")
v31_source = (MIGRATIONS / "V31__signed_snapshot_scope_and_public_fail_closed.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V31__signed_snapshot_scope_and_public_fail_closed.sql").exists() else ""
v32_source = (MIGRATIONS / "V32__coverage_recalculation_generation.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V32__coverage_recalculation_generation.sql").exists() else ""
v33_source = (MIGRATIONS / "V33__media_storage_claims.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V33__media_storage_claims.sql").exists() else ""
v34_source = (MIGRATIONS / "V34__coverage_review_barrier.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V34__coverage_review_barrier.sql").exists() else ""
media_finalizer_source = (ROOT / "backend/src/main/java/com/snowops/service/MediaStorageFinalizer.java").read_text(encoding="utf-8", errors="ignore")
media_object_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/MediaStorageObjectRepository.java").read_text(encoding="utf-8", errors="ignore")

tracking_repository_source = "\n".join(
    (ROOT / "backend/src/main/java/com/snowops/data" / filename).read_text(encoding="utf-8", errors="ignore")
    for filename in [
        "TrackingPauseRepository.java", "GpsIngestionRepository.java", "CoverageWorkRepository.java",
        "CoverageQueryRepository.java", "TrackingRepository.java",
    ]
)
coverage_recalc_source = (ROOT / "backend/src/main/java/com/snowops/service/CoverageRecalculationService.java").read_text(encoding="utf-8", errors="ignore")
coverage_service_source = (ROOT / "backend/src/main/java/com/snowops/service/CoverageService.java").read_text(encoding="utf-8", errors="ignore")
access_control_source = (ROOT / "backend/src/main/java/com/snowops/security/AccessControlService.java").read_text(encoding="utf-8", errors="ignore")
rate_limit_source = (ROOT / "backend/src/main/java/com/snowops/service/RateLimitService.java").read_text(encoding="utf-8", errors="ignore")
public_controller_source = (ROOT / "backend/src/main/java/com/snowops/web/PublicController.java").read_text(encoding="utf-8", errors="ignore")
driver_controller_source = (ROOT / "backend/src/main/java/com/snowops/web/DriverController.java").read_text(encoding="utf-8", errors="ignore")
driver_guard_source = (ROOT / "backend/src/main/java/com/snowops/security/DriverRequestGuardFilter.java").read_text(encoding="utf-8", errors="ignore")

if "mapper.workSession(item, false, false)" not in query_service_source:
    errors.append("Work-session lists must never expose driver bootstrap credentials")
if re.search(r"mapper\.workSession\([^,]+,\s*(?:true|false)\)", java_source):
    errors.append("Every work-session mapping call must explicitly decide whether driver credentials are included")
if "public WorkSessionView workSession(WorkSession value, boolean details)" in java_source:
    errors.append("ApiMapper must not provide a driver-credential-on-by-default overload")
if "access.canManageWorkSession(access.username(authentication), id)" not in controller_source:
    errors.append("Work-session details must include driver credentials only for settlement managers")
if "queries.get(id, false)" not in controller_source:
    errors.append("Printable/admin report reads must not expose driver bootstrap credentials")
if "ignore-migration-patterns" in production_source:
    errors.append("Production Flyway configuration must not ignore missing migrations")
for required in ["validate-on-migrate: true", "clean-disabled: true", "out-of-order: false"]:
    if required not in production_source:
        errors.append(f"Production Flyway hardening is missing: {required}")
if "OPEN_FINANCIAL_DISPUTE" not in review_source or review_source.count("operationsRepository.openDispute(id)") < 2:
    errors.append("Open financial disputes must block both review and publication")
if "requireContractorFinanceWindow(session)" not in operations_source:
    errors.append("Contractor claims and disputes must close after administrative review")
for required in ["uq_financial_disputes_active_session", "trg_financial_dispute_session_status", "trg_work_session_financial_review"]:
    if required not in v29_source:
        errors.append(f"V29 finance lifecycle protection is missing: {required}")
if "seasonAggregates.recalculateCurrent(settlementId)" not in retention_source:
    errors.append("Retention archival must invalidate/recalculate public season aggregates")
if "Strict-Transport-Security" not in nginx_source or "server_tokens off;" not in nginx_source:
    errors.append("Production nginx must retain HSTS and suppress server version disclosure")
if "public static final int CURRENT_VERSION = 7;" not in snapshot_service_source or "List<EvidenceSnapshot> evidence" not in snapshot_record_source:
    errors.append("Signed report snapshots must retain the frozen evidence manifest and explicit session mode in schema v7")
if "@RequestParam EvidenceCaptureSource" in evidence_controller_source or "EvidenceCaptureSource.PHONE_WEB" not in evidence_controller_source:
    errors.append("Browser evidence capture source must be assigned by the server")
api_models_source = (ROOT / "backend/src/main/java/com/snowops/web/ApiModels.java").read_text(encoding="utf-8", errors="ignore")
report_correction_match = re.search(r"record ReportCorrectionRequest\((.*?)\)\s*\{", api_models_source, re.S)
if not report_correction_match or any(field in report_correction_match.group(1) for field in ["approvedAmountRub", "approvalStatus", "adjustmentReason"]):
    errors.append("Generic report correction DTO must not advertise unsupported published-finance changes")
if "PublishedReportSnapshot.CostSnapshot correctedCost = previous.cost();" not in report_service_source:
    errors.append("Narrative report corrections must preserve the signed financial snapshot")
if "r.reportSnapshot is not null or r.snapshotJson is not null" not in repository_source:
    errors.append("Road editing checks must recognize shared report snapshots")
for required in [
    "WHERE status IN ('DRAFT', 'PUBLISHED') AND replaced_by_report_id IS NULL",
    "trg_reports_require_replacement_link",
    "trg_report_snapshots_append_only",
    "trg_evidence_payload_immutable_after_publish",
    "trg_storage_identity_immutable_after_publish",
]:
    if required not in v30_source:
        errors.append(f"V30 report/evidence history protection is missing: {required}")

if "External HTTP is intentionally executed without an open database transaction" not in weather_provider_source:
    errors.append("Weather provider HTTP must execute outside the database transaction")
if re.search(r"@Transactional\s+public WeatherEventView importRecent", weather_provider_source):
    errors.append("Weather provider import must not wrap remote HTTP in one database transaction")
if "outbox.claimDue(now, 1, workerId" not in notification_dispatcher_source:
    errors.append("Notification outbox must claim each delivery immediately before remote send")
if "Math.max(60, claimLeaseSeconds)" not in notification_dispatcher_source:
    errors.append("Notification lease must exceed the remote HTTP timeout with a safety margin")
if "PESSIMISTIC_WRITE" in driver_session_repository_source or "activeByHashForUpdate" in driver_session_repository_source:
    errors.append("Driver heartbeats must not serialize on a pessimistic write lock")
if "touchIfStale" not in driver_session_repository_source:
    errors.append("Driver last-seen writes must be throttled")
if "Post-commit media action failed and will be retried by reconciliation" not in evidence_service_source:
    errors.append("Post-commit media finalization failures must not turn a committed upload into a 5xx retry")
if "replacement.setSummary(correctedSummary(" not in report_service_source:
    errors.append("Corrected reports must regenerate summaries from the corrected snapshot")


if "PUBLISHED_REPORT_SNAPSHOT_UNAVAILABLE" not in public_view_source:
    errors.append("Published public reports must fail closed when the signed snapshot is unavailable")
if "resultRepository.publicEvidence(sessionId, 20)" in public_view_source:
    errors.append("Public report evidence must never be rebuilt from mutable live rows")
if "snapshot.version() < 6 || snapshot.evidence() == null" not in evidence_service_source:
    errors.append("Legacy snapshot schemas must not expose unsigned evidence")
if repository_source.count("r.reportSnapshot is not null") < 2:
    errors.append("Public current/history queries must exclude unsigned legacy reports")
if "REPORT_SNAPSHOT_SCOPE_MISMATCH" not in snapshot_service_source or "validateReportLink" not in snapshot_service_source:
    errors.append("Report snapshots must be verified against the owning session and revision")
if "MessageDigest.isEqual" not in snapshot_service_source:
    errors.append("Signed snapshot hashes must be compared in constant time")
if "coverageService.override(sessionId, roadId, request.status(), request.notes().trim(), actor(username))" not in review_source:
    errors.append("Manual coverage decisions must record the authenticated actor")
if "cov.manual_override AND cov.final_status = 'COVERED' THEN 100.0" not in season_aggregate_source:
    errors.append("Season aggregate coverage must apply manual COVERED decisions")
if "cov.final_status IN ('NOT_COVERED','UNREACHABLE','IGNORED')" not in season_aggregate_source:
    errors.append("Season aggregate coverage must zero manually excluded/non-covered roads")
for required in ["trg_reports_snapshot_scope", "trg_report_snapshots_scope_chain",
                 "New published SnowOps reports require a shared signed snapshot",
                 "another session or revision"]:
    if required not in v31_source:
        errors.append(f"V31 signed snapshot scope protection is missing: {required}")


if "coverage_recalc_generation = coverage_recalc_generation + 1" not in tracking_repository_source:
    errors.append("Every accepted GPS batch must advance the coverage recalculation generation")
if "CoverageRecalculationClaim" not in tracking_repository_source or "claim.generation()" not in coverage_recalc_source:
    errors.append("Coverage workers must retain the claimed dirty-generation watermark")
if not re.search(r"claimDirtySessions\([^;]+?,\s*1,\s*workerId", coverage_recalc_source, re.S):
    errors.append("Coverage workers must claim each session immediately before recalculation")
if "coverage_recalc_generation = :claimedGeneration THEN NULL" not in tracking_repository_source:
    errors.append("Coverage completion must not clear GPS work requested during recalculation")
if "COALESCE(coverage_recalc_requested_at, :receivedAt)" not in tracking_repository_source:
    errors.append("Continuous GPS ingestion must not postpone coverage recalculation indefinitely")
if re.search(r"for \(int i = 1; i < candidates\.size\(\); i\+\+\)\s*for \(int i = 1", coverage_service_source):
    errors.append("GPS gap counting contains a duplicated nested loop")
if "effectiveFinalCoveragePercent" not in coverage_service_source or "List<WorkSessionRoadScope> scopes" not in report_service_source:
    errors.append("Draft/published report summaries must use final coverage and frozen road scope")
if "requireCanViewEvidence(authentication, id)" not in evidence_controller_source or "requireCanViewEvidence" not in access_control_source:
    errors.append("Read-only settlement viewers must be able to open evidence they are allowed to list")
if '@GetMapping("/work-sessions/{id}/reports")' not in controller_source or "reportHistory" not in frontend_source:
    errors.append("Published report revision history must be available in the admin workflow")

if "coverage_recalc_generation bigint NOT NULL DEFAULT 0" not in v32_source:
    errors.append("V32 must add the monotonic coverage recalculation generation")
if "FOR UPDATE SKIP LOCKED" not in media_object_repository_source or "claimed_until" not in media_object_repository_source:
    errors.append("Media reconciliation must use lease-based SKIP LOCKED claiming")
if "Remote/local storage I/O intentionally runs without an open database transaction" not in media_finalizer_source:
    errors.append("Media storage I/O must execute outside the database transaction")
if "next_attempt_at" not in v33_source or "idx_media_storage_claimable" not in v33_source:
    errors.append("V33 media storage retry/claim schema is missing")
if "objects.pending(" in media_finalizer_source or "finalizeInTransaction" in media_finalizer_source:
    errors.append("Media reconciliation must not perform storage I/O in the old transactional loop")

if "AND status IN ('ACTIVE','PAUSED','COMPLETED','REVIEWED')" in tracking_repository_source:
    errors.append("Delayed coverage workers must never claim REVIEWED sessions")
if "coverageClaimIsCurrent" not in tracking_repository_source or "coverageClaimIsCurrent" not in coverage_recalc_source:
    errors.append("Coverage workers must revalidate their generation/lease after locking the work session")
if not re.search(r"if \(!trackingRepository\.coverageClaimIsCurrent[^}]+releaseCoverageClaim", coverage_recalc_source, re.S):
    errors.append("Stale coverage workers must release their obsolete claim immediately")
if "coverageFinalizationService.synchronize(session)" not in review_source    or "public void synchronize(WorkSession session)" not in coverage_finalization_source:
    errors.append("Administrative review must synchronously drain pending GPS coverage work")
if 'stateMachine.transition(session, WorkSessionStatus.REVIEWED, "зафиксировать крупную корректировку")' not in review_source:
    errors.append("First-stage large financial approval must freeze driver input by moving the session to REVIEWED")
if "coverage_claimed_by = NULL" not in tracking_repository_source or "coverage_claimed_until = NULL" not in tracking_repository_source:
    errors.append("Immediate coverage completion must invalidate delayed worker claims")
if coverage_finalization_source.count("session.setCoverageRecalcRequestedAt(null)") < 2    or java_source.count("session.setCoverageRecalcRequestedAt(null)") < 3:
    errors.append("Native coverage completion must synchronize the managed WorkSession entity before Hibernate flush")
for required in ["trg_work_sessions_current_coverage_before_final_status",
                 "coverage recalculation is pending",
                 "coverage_recalc_requested_at IS NOT NULL"]:
    if required not in v34_source:
        errors.append(f"V34 coverage review barrier is missing: {required}")
if "failed; continuing batch" not in media_finalizer_source:
    errors.append("One failed media object must not stop the reconciliation batch")
if "trimFallbackWindows" not in rate_limit_source or "MAX_LOCAL_KEYS" not in rate_limit_source:
    errors.append("Local rate-limit fallback must remain bounded under unique-key floods")
if "INCREMENT_WITH_EXPIRY" not in rate_limit_source or "PEXPIRE" not in rate_limit_source:
    errors.append("Redis rate-limit increment and expiry must remain atomic")
if '"public-ip"' not in public_controller_source or '"public-ip"' not in evidence_controller_source:
    errors.append("Public endpoints must retain a shared per-IP rate limit in addition to resource buckets")
if '"driver-bootstrap-ip"' not in driver_controller_source:
    errors.append("Driver bootstrap must retain a shared per-IP rate limit")
if '"driver-session-ip"' not in driver_controller_source or '"driver-session-ip"' not in evidence_controller_source:
    errors.append("Driver cookie/evidence endpoints must retain a shared per-IP rate limit")
if 'response.setHeader("Cache-Control", "no-store")' not in driver_guard_source:
    errors.append("All driver cookie responses, including GET, must remain non-cacheable")

if "DRIVER_INPUT_CLOSED_FOR_FINANCIAL_REVIEW" not in driver_input_policy_source:
    errors.append("Buffered driver input must close once large financial review has started")
if "driverInputPolicy.requireInputOpen(session)" not in tracking_service_source:
    errors.append("GPS ingestion must recheck the financial-review input barrier after locking the session")
if "driverInputPolicy.requireInputOpen(session)" not in evidence_service_source:
    errors.append("Evidence upload must recheck the financial-review input barrier after locking the session")
if "claimExpiredEvidence" not in retention_repository_source or "FOR UPDATE SKIP LOCKED" not in retention_repository_source:
    errors.append("Evidence retention must claim expired rows safely across backend instances")
if "completeS3Configuration" not in media_storage_service_source or "this.s3 = completeS3Configuration" not in media_storage_service_source:
    errors.append("Legacy S3 objects must remain accessible when new uploads switch to LOCAL")
if operations_source.count("reportService.generateDrafts(session);") < 3:
    errors.append("Financial-dispute decisions must refresh report drafts after pending, final and rejected outcomes")
for required in [
    "driverLinkService.revoke(session, Instant.now());",
    "driverWebSessionService.revokeForWorkSession(session.getId());",
]:
    if required not in operations_source:
        errors.append(f"Large financial-dispute review must revoke driver access: {required}")

# v20 comprehensive lifecycle contracts.
if "approval_basis_calculated_kopecks" not in migration_sql or "approvalBasisCalculatedKopecks" not in java_source:
    errors.append("Financial approvals must be bound to the exact calculated basis")
if "SECOND_APPROVER_MUST_DIFFER" not in financial_decision_source    or "cost.setSecondApprovedBy(null)" not in financial_decision_source:
    errors.append("Changing a large financial decision must reset the previous second approval")
if "financialDecisionService.isBoundToCurrentCalculation(cost)" not in review_source:
    errors.append("Publication must reject a financial decision made against a stale calculated basis")
if "nextAcceptedPoint" not in tracking_repository_source or "GPS_FORWARD_TELEPORT_DETECTED" not in java_source:
    errors.append("Out-of-order GPS points must be checked against both temporal neighbours")
if "closestScopeRoads" not in evidence_service_source or "trackingRepository.closestRoad(session.getSettlement()" in evidence_service_source:
    errors.append("Evidence road matching must use the frozen work-session scope")
if "frozenRoadNames.getOrDefault" in snapshot_service_source or "EVIDENCE_ROAD_OUT_OF_FROZEN_SCOPE" not in snapshot_service_source:
    errors.append("Signed evidence snapshots must fail closed outside frozen road scope")
public_view_source = (ROOT / "backend/src/main/java/com/snowops/service/PublicViewService.java").read_text(encoding="utf-8", errors="ignore")
if "publicScopeRoad" not in public_view_source or "operationsRepository.roadScope(current.getId())" not in public_view_source:
    errors.append("Public live maps must use frozen road scope when a session exists")
if "FOR UPDATE OF p SKIP LOCKED" not in retention_repository_source:
    errors.append("GPS retention must use multi-instance-safe row claiming")
if "FOR UPDATE OF r SKIP LOCKED" not in retention_source or "LIMIT :limit" not in retention_source:
    errors.append("Report retention must be bounded and multi-instance safe")
if "REPORT_REVOKE_STATUS_INVALID" not in report_service_source:
    errors.append("Report revocation must reject non-published work sessions")
if "operationLifecycleService.synchronize(session)" not in review_source    or "operationLifecycleService.synchronize(session)" not in operations_source:
    errors.append("Session financial transitions must persist the parent operation lifecycle")
if "openIncidentCount(operationId)" not in operation_lifecycle_source:
    errors.append("An operation with open incidents must not become fully published")
for required in ["snowops_prevent_reviewed_coverage_mutation", "snowops_prevent_reviewed_cost_basis_mutation",
                 "approval_basis_calculated_kopecks", "PENDING_SECOND_APPROVAL", "open_incidents"]:
    if required not in v35_source:
        errors.append(f"V35 comprehensive lifecycle migration is missing: {required}")


# v20 broad-pass contracts: keep the linked lifecycle, performance and role fixes together.
operations_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/OperationsRepository.java").read_text(encoding="utf-8", errors="ignore")
work_session_service_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionService.java").read_text(encoding="utf-8", errors="ignore")
work_session_creation_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionCreationService.java").read_text(encoding="utf-8", errors="ignore")
telemetry_source = (ROOT / "backend/src/main/java/com/snowops/service/TelemetryQualityService.java").read_text(encoding="utf-8", errors="ignore")
tracking_service_source = (ROOT / "backend/src/main/java/com/snowops/service/TrackingService.java").read_text(encoding="utf-8", errors="ignore")
security_source = (ROOT / "backend/src/main/java/com/snowops/config/SecurityConfig.java").read_text(encoding="utf-8", errors="ignore")
permissions_source = (ROOT / "frontend/src/permissions.ts").read_text(encoding="utf-8", errors="ignore")
ci_source = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8", errors="ignore")
package_source = (ROOT / "frontend/package.json").read_text(encoding="utf-8", errors="ignore")

if "sessionsForSettlementOperations" not in operations_repository_source or "operationSummaries" not in operations_repository_source:
    errors.append("Operation lists must use batch session/financial summaries instead of per-operation N+1 queries")
if "approvedSpentByBudget" not in operations_repository_source or "approvedSpentByBudget(settlementId)" not in operations_source:
    errors.append("Season budget lists must aggregate approved spend in one batch query")
if "Comparator.comparing(GpsPointInput::recordedAt)" not in tracking_service_source:
    errors.append("GPS batches must be processed in timestamp order")
if "nextAcceptedPoint" not in telemetry_source or "GPS_FORWARD_TELEPORT_DETECTED" not in telemetry_source:
    errors.append("Telemetry quality must check the next temporal neighbour for out-of-order inserts")
for required in ["VEHICLE_INACTIVE", "ROAD_SCOPE_EMPTY"]:
    if required not in work_session_service_source:
        errors.append(f"Work-session creation integrity guard is missing: {required}")
if "CONTRACTOR_FINANCE_WINDOW_CLOSED" not in operations_source:
    errors.append("Contractor claims must be immutable once administrative review starts")
if "finalizedPublicReportCount" not in operation_lifecycle_source or "everyPublishedSessionHasFinalReport" not in operation_lifecycle_source:
    errors.append("Operation publication state must depend on a current finalized public report")
if '.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").hasRole("SYSTEM_ADMIN")' not in security_source:
    errors.append("API documentation must be restricted to system administrators")
if "canManageSettlement" not in permissions_source or "SETTLEMENT_VIEWER" in re.search(r"MANAGE_ROLES[^\n]+", permissions_source).group(0):
    errors.append("Frontend settlement management roles must stay centralized and exclude viewers")
if ("npm run test:permissions" not in ci_source and "run: npm test" not in ci_source) or '"test:permissions"' not in package_source:
    errors.append("Frontend role gating must have an executable CI contract test")
for page in ["AdminDashboard.tsx", "AdminMapPage.tsx", "OperationsPage.tsx"]:
    source = (ROOT / "frontend/src/pages" / page).read_text(encoding="utf-8", errors="ignore")
    if "canManageSettlement" not in source:
        errors.append(f"{page} must use the centralized read-only permission contract")
for required in ["snowops_prevent_reviewed_coverage_mutation", "snowops_prevent_reviewed_cost_basis_mutation",
                 "approval_basis_calculated_kopecks", "finalized_published"]:
    if required not in v35_source:
        errors.append(f"V35 comprehensive integrity migration is missing: {required}")


# v21 comprehensive integrity/runtime contracts.
service_worker_source = (ROOT / "frontend/public/sw.js").read_text(encoding="utf-8", errors="ignore")
work_session_controller_source = (ROOT / "backend/src/main/java/com/snowops/web/WorkSessionController.java").read_text(encoding="utf-8", errors="ignore")
media_storage_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/MediaStorageObjectRepository.java").read_text(encoding="utf-8", errors="ignore")
money_support_source = (ROOT / "backend/src/main/java/com/snowops/common/MoneySupport.java").read_text(encoding="utf-8", errors="ignore")
v36_source = (MIGRATIONS / "V36__media_integrity_and_input_bounds.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V36__media_integrity_and_input_bounds.sql").exists() else ""
if "snowops-shell-v10" in service_worker_source or "snowops-shell-v44" not in service_worker_source:
    errors.append("Service worker cache generation must advance with the v44 shell")
for private_prefix in ["'/api/'", "'/public/'", "'/actuator/'", "'/swagger-ui'"]:
    if private_prefix not in service_worker_source:
        errors.append(f"Service worker must never cache private/dynamic prefix: {private_prefix}")
if 'onclick="window.print()"' in work_session_controller_source:
    errors.append("Printable reports must not use inline JavaScript blocked by CSP")
if 'src="/print-report.js"' not in work_session_controller_source or "CacheControl.noStore()" not in work_session_controller_source:
    errors.append("Printable reports must use a CSP-compatible external action and no-store headers")
if "storage.verifyIntegrity(evidence.getStorageKey()" not in evidence_service_source:
    errors.append("Evidence delivery must verify the actual stored payload, not only signed metadata")
if "expected_sha256, expected_size_bytes" not in media_storage_repository_source:
    errors.append("Media reconciliation claims must carry expected integrity metadata")
if "storage.finalizeStaged(work.storageKey(), work.storageBackend()," not in media_finalizer_source:
    errors.append("Media finalization must verify content before marking storage READY")
if "EVIDENCE_MODERATED" not in java_source or "auditService.workSession(evidence.getWorkSession()" not in evidence_service_source:
    errors.append("Evidence moderation and visibility changes must be audited with the actor")
for required in ["ALTER COLUMN expected_sha256 SET NOT NULL", "chk_media_storage_sha256",
                 "uk_evidence_storage_object", "integrity metadata conflicts with evidence rows",
                 "gps_points_work_session_id_fkey", "evidence_media_work_session_id_fkey"]:
    if required not in v36_source:
        errors.append(f"V36 media/history integrity migration is missing: {required}")
if "MONEY_AMOUNT_TOO_LARGE" not in money_support_source or "MATERIAL_TOTAL_TOO_LARGE" not in money_support_source:
    errors.append("Oversized money/material inputs must fail as domain validation instead of 500")
manifest_source = (ROOT / "frontend/public/manifest.webmanifest").read_text(encoding="utf-8", errors="ignore")
production_nginx_source = (ROOT / "deploy/nginx/default.conf.template").read_text(encoding="utf-8", errors="ignore")
frontend_nginx_source = (ROOT / "frontend/nginx/default.conf").read_text(encoding="utf-8", errors="ignore")
for icon in ["snowops-192.png", "snowops-512.png", "snowops-maskable-192.png", "snowops-maskable-512.png"]:
    if icon not in manifest_source or not (ROOT / "frontend/public/icons" / icon).exists():
        errors.append(f"Installable PWA manifest/icon is missing: {icon}")
if "client_max_body_size 210m" not in production_nginx_source:
    errors.append("Production nginx envelope must accept the 200 MB recovery package while service-level evidence limits remain bounded")
for timeout_contract in ["proxy_read_timeout 120s", "proxy_send_timeout 120s"]:
    if timeout_contract not in production_nginx_source:
        errors.append(f"Production evidence proxy timeout is missing: {timeout_contract}")
for source_name, source in [("frontend", frontend_nginx_source), ("production", production_nginx_source)]:
    legacy_start = source.find("location ~ ^/driver/[^/]+$")
    legacy_end = source.find("}", legacy_start)
    legacy_block = source[legacy_start:legacy_end + 1] if legacy_start >= 0 and legacy_end >= 0 else ""
    if "access_log off" not in legacy_block or "Content-Security-Policy" not in legacy_block:
        errors.append(f"{source_name} nginx legacy driver redirect must be unlogged and retain security headers")
if "EVIDENCE_REPORT_CORRECTION_REQUIRED" not in evidence_service_source:
    errors.append("Evidence approved after publication must require a corrected signed report")


# v22 production configuration and financial period integrity contracts.
v37_source = (MIGRATIONS / "V37__production_config_and_financial_period_integrity.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V37__production_config_and_financial_period_integrity.sql").exists() else ""
api_models_source = (ROOT / "backend/src/main/java/com/snowops/web/ApiModels.java").read_text(encoding="utf-8", errors="ignore")
prod_env_source = (ROOT / ".env.prod.example").read_text(encoding="utf-8", errors="ignore")
if "max-file-size: ${SNOWOPS_PROD_MAX_FILE_SIZE:200MB}" not in production_source or "max-request-size: ${SNOWOPS_PROD_MAX_REQUEST_SIZE:210MB}" not in production_source:
    errors.append("Production Spring multipart limits must accept the bounded 200 MB recovery envelope")
configured_production_variables = set(re.findall(r"\$\{(SNOWOPS_[A-Z0-9_]+)", application_source + "\n" + production_source))
fixed_production_variables = {
    "SNOWOPS_DRIVER_SESSION_SECURE_COOKIE", "SNOWOPS_TELEMETRY_REQUIRE_SIGNATURE",
    "SNOWOPS_TRUST_FORWARDED_FOR", "SNOWOPS_FEATURE_TEST_ROUTE_ENABLED", "SNOWOPS_FEATURE_MEDIA_CAPTURE_ENABLED",
    "SNOWOPS_OPENAPI_ENABLED", "SNOWOPS_SWAGGER_ENABLED", "SNOWOPS_MEDIA_STORAGE_PATH",
    "SNOWOPS_MEDIA_MAX_FILE_SIZE_BYTES", "SNOWOPS_PROD_MAX_FILE_SIZE", "SNOWOPS_PROD_MAX_REQUEST_SIZE",
    "SNOWOPS_METRICS_TOKEN_PATH", "SNOWOPS_NOTIFICATION_LEGACY_FALLBACK_ENABLED",
    "SNOWOPS_WEBHOOK_ALLOW_HTTP",
}
for variable in sorted(configured_production_variables):
    if f"{variable}:" not in prod_compose_source:
        errors.append(f"Production compose does not define configured variable: {variable}")
    if variable not in fixed_production_variables:
        if not re.search(rf"{re.escape(variable)}:\s*\"?\$\{{{re.escape(variable)}", prod_compose_source):
            errors.append(f"Production compose does not pass through configured variable: {variable}")
        if f"{variable}=" not in prod_env_source:
            errors.append(f"Production environment example does not document variable: {variable}")
for variable in sorted(fixed_production_variables):
    if f"{variable}=" in prod_env_source:
        errors.append(f"Fixed production policy must not be presented as configurable: {variable}")
if "SNOWOPS_FRONTEND_ORIGIN: ${SNOWOPS_FRONTEND_ORIGIN:?set SNOWOPS_FRONTEND_ORIGIN}" not in prod_compose_source:
    errors.append("Production frontend origin must use the documented environment value instead of silently deriving another one")
for required in [
    "CREATE EXTENSION IF NOT EXISTS btree_gist", "ex_contractor_rates_active_period",
    "ex_season_budgets_period", "chk_contractors_min_billable_minutes",
    "chk_work_sessions_min_billable_minutes", "chk_cost_min_billable_minutes",
    "chk_work_sessions_rounding_minutes", "chk_cost_calculations_rounding_minutes",
    "response_sla_minutes BETWEEN 0 AND 10080", "DROP TRIGGER IF EXISTS trg_season_budget_no_overlap",
]:
    if required not in v37_source:
        errors.append(f"V37 production/financial integrity migration is missing: {required}")
if api_models_source.count("@Min(0) @Max(10080) int minBillableMinutes") < 2:
    errors.append("Contractor and work-session minimum billable minutes must be API-bounded")
if "@Min(0) @Max(10080) Integer responseSlaMinutes" not in api_models_source:
    errors.append("Operation response SLA must be API-bounded")
if "INCIDENT_COORDINATES_INCOMPLETE" not in operations_source:
    errors.append("Incident coordinates must reject one-sided latitude/longitude input")
api_handler_source = (ROOT / "backend/src/main/java/com/snowops/common/ApiExceptionHandler.java").read_text(encoding="utf-8", errors="ignore")
for required in ["ex_contractor_rates_active_period", "CONTRACTOR_RATE_PERIOD_OVERLAP",
                 "ex_season_budgets_period", "SEASON_BUDGET_PERIOD_OVERLAP"]:
    if required not in api_handler_source:
        errors.append(f"Concurrent financial-period conflicts must retain a stable API code: {required}")
telemetry_quality_source = (ROOT / "backend/src/main/java/com/snowops/service/TelemetryQualityService.java").read_text(encoding="utf-8", errors="ignore")
gps_health_source = (ROOT / "backend/src/main/java/com/snowops/service/GpsHealthMonitorService.java").read_text(encoding="utf-8", errors="ignore")
coverage_worker_source = (ROOT / "backend/src/main/java/com/snowops/service/CoverageRecalculationService.java").read_text(encoding="utf-8", errors="ignore")
for required, source in [
    ("GPS accuracy thresholds must satisfy", telemetry_quality_source),
    ("GPS speed thresholds must satisfy", telemetry_quality_source),
    ("Road matching thresholds must satisfy", telemetry_quality_source),
    ("GPS health thresholds must satisfy", gps_health_source),
    ("Coverage recalculation batch size must be between", coverage_worker_source),
    ("Coverage recalculation claim lease must be at least", coverage_worker_source),
]:
    if required not in source:
        errors.append(f"Production GPS/worker configuration must fail fast: {required}")

if 'test: ["CMD", "curl", "-fsS", "http://localhost:8080/actuator/health/readiness"]' not in prod_compose_source:
    errors.append("Production backend healthcheck must use curl installed in the runtime image")
if "VITE_ENABLE_MEDIA_CAPTURE: ${SNOWOPS_FEATURE_MEDIA_CAPTURE_ENABLED:-false}" not in compose_source:
    errors.append("Local frontend and backend media feature flags must share one source of truth")
if "VITE_ENABLE_MEDIA_CAPTURE=false" not in ci_source:
    errors.append("Release frontend image must disable media capture unless a separately verified image is built")


# v23/v24 pilot-candidate contracts.
if re.search(r"window\.(?:prompt|confirm)\s*\(", frontend_source):
    errors.append("Administrative decisions must use validated in-product forms, not browser prompt/confirm dialogs")
for required in ["driverCommandQueue", "completedAt", "pausedAt", "MAX_GPS_QUEUE_POINTS", "MAX_EVIDENCE_QUEUE_BYTES"]:
    if required not in frontend_source + java_source:
        errors.append(f"Offline driver lifecycle protection is missing: {required}")
if "SnowOpsOperationalMetrics" not in java_source or "/api/admin/system" not in java_source:
    errors.append("Operational metrics and system diagnostics must remain available")
for required_path in ["scripts/backup-snowops.sh", "scripts/verify-backup.sh", "scripts/restore-snowops.sh", "deploy/systemd/snowops-backup.timer"]:
    if not (ROOT / required_path).exists():
        errors.append(f"Verified backup lifecycle is missing: {required_path}")
if "postgis/postgis:17-3.5" not in (ROOT / "backend/src/test/java/com/snowops/integration/FlywayPostgisIT.java").read_text(encoding="utf-8", errors="ignore"):
    errors.append("PostGIS integration tests must match the production major/image line")
if "USER snowops" not in (ROOT / "backend/Dockerfile").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Backend container must run as a non-root user")
if "nginx-unprivileged" not in (ROOT / "frontend/Dockerfile").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Frontend container must run on an unprivileged nginx image")
gps_queue_source = (ROOT / "frontend/src/gpsQueue.ts").read_text(encoding="utf-8", errors="ignore")
driver_page_source = (ROOT / "frontend/src/pages/DriverPage.tsx").read_text(encoding="utf-8", errors="ignore")
ci_source = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8", errors="ignore")
if "queuedGpsPoints(queueKey, 200)" not in driver_page_source or "index.getAll(queueKey, limit)" not in gps_queue_source:
    errors.append("Large offline GPS buffers must be flushed in bounded IndexedDB batches")
if "const count = await enqueueGpsPoint(point)" not in driver_page_source or "await refreshQueueStatus()" in driver_page_source[driver_page_source.find("gpsWriteChain.current ="):driver_page_source.find("gpsWriteChain.current =") + 600]:
    errors.append("Every GPS callback must not rescan the complete IndexedDB queue")
if not (ROOT / "frontend/e2e/pilot.cdp.mjs").exists() or "Desktop and mobile browser acceptance" not in ci_source:
    errors.append("Desktop/mobile browser acceptance must be a blocking CI gate")

# v23/v24 release-regression contracts added after independent review of the hardening itself.
backup_source = (ROOT / "scripts/backup-snowops.sh").read_text(encoding="utf-8", errors="ignore")
restore_source = (ROOT / "scripts/restore-snowops.sh").read_text(encoding="utf-8", errors="ignore")
restore_ps_source = (ROOT / "scripts/restore-snowops.ps1").read_text(encoding="utf-8", errors="ignore")
list_limits_source = (ROOT / "backend/src/main/java/com/snowops/common/ListLimits.java").read_text(encoding="utf-8", errors="ignore")
for required in ["CONSISTENCY_MODE=BACKEND_STOPPED", 'compose stop "$BACKEND_SERVICE"', "Media backend is $MEDIA_BACKEND"]:
    if required not in backup_source:
        errors.append(f"Consistent local-media backup contract is missing: {required}")
for required in ["--single-transaction", "--exit-on-error", "CONFIRM_RESTORE", "verify-backup.sh", "DB_SWAP_STARTED", "MEDIA_SWAP_STARTED", "rollback_media"]:
    if required not in restore_source:
        errors.append(f"Destructive restore safety contract is missing: {required}")
if "legacy PowerShell restore path is disabled" not in restore_ps_source or "restore-snowops.sh" not in restore_ps_source:
    errors.append("The legacy non-atomic PowerShell restore path must fail closed and direct operators to the atomic Linux restore")
if "latestClosedPauseEnd" not in tracking_repository_source or "начала текущего активного периода" not in work_session_service_source:
    errors.append("Offline pause/completion timestamps must not precede the latest resume boundary")
if "trackingGeneration.current += 1" not in driver_page_source or "generation !== trackingGeneration.current" not in driver_page_source:
    errors.append("Late geolocation callbacks must be rejected after local pause/completion")
if "ENV_FILE=${ENV_FILE:-.env.prod}" not in backup_source or "EnvironmentFile=/opt/snowops/.env.prod" not in (ROOT / "deploy/systemd/snowops-backup.service").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Scheduled production backups must load the production Compose environment explicitly")
if "ListLimits.resolve" not in work_session_controller_source or "ListLimits.resolve" not in (ROOT / "backend/src/main/java/com/snowops/web/OperationsController.java").read_text(encoding="utf-8", errors="ignore"):
    errors.append("High-volume work-session and operation lists must have validated upper bounds")
if "value < 1 || value > maxLimit" not in list_limits_source:
    errors.append("List limits must reject both zero/negative and oversized requests")
if "pruneExpiredGpsPoints" not in gps_queue_source or "pruneExpiredEvidence" not in (ROOT / "frontend/src/mediaQueue.ts").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Expired data from abandoned driver sessions must be globally pruned")
if "pruneDriverCommands" not in (ROOT / "frontend/src/driverCommandQueue.ts").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Expired durable driver commands must be globally pruned")
if 'SNOWOPS_DOMAIN: ${SNOWOPS_DOMAIN:?set SNOWOPS_DOMAIN}' not in prod_compose_source:
    errors.append("TLS nginx template must receive the required production domain")
for capability in ["CHOWN", "DAC_OVERRIDE", "SETGID", "SETUID", "NET_BIND_SERVICE"]:
    if f"      - {capability}" not in prod_compose_source:
        errors.append(f"TLS edge is missing required minimal capability: {capability}")
if "@types/leaflet" in package_source or not (ROOT / "frontend/src/leaflet.d.ts").exists():
    errors.append("Leaflet types must be provided locally instead of the unavailable external type package")
for manifest_section in ["dependencies", "devDependencies"]:
    match = re.search(rf'"{manifest_section}"\s*:\s*\{{(.*?)\n  \}}', package_source, re.S)
    if match and re.search(r'"[^"]+"\s*:\s*"[~^*]|latest', match.group(1)):
        errors.append(f"Frontend {manifest_section} must pin direct versions exactly")
mvnw_source = (ROOT / "backend/mvnw").read_text(encoding="utf-8", errors="ignore")
mvnw_properties_source = (ROOT / "backend/.mvn/wrapper/maven-wrapper.properties").read_text(encoding="utf-8", errors="ignore")
for required in ["wrapperVersion=3.3.4", "apache-maven/3.9.11/apache-maven-3.9.11-bin.zip", "distributionSha256Sum="]:
    if required not in mvnw_properties_source:
        errors.append(f"Pinned Maven Wrapper contract is missing: {required}")
if not re.search(r"distributionSha256Sum=[0-9a-f]{64}", mvnw_properties_source):
    errors.append("Maven distribution must have an exact SHA-256 checksum")
if "sha256_file" not in mvnw_source or 'exec "$MAVEN_HOME/bin/mvn"' not in mvnw_source:
    errors.append("Maven wrapper must verify and execute only its pinned Maven distribution")
if re.search(r"(?:command -v|which)\s+mvn(?:\s|$)", mvnw_source) or re.search(r"exec\s+mvn(?:\s|$)", mvnw_source):
    errors.append("Maven wrapper must never fall back to an arbitrary system Maven")

# v24 MVP hardening contracts.
lock_path = ROOT / "frontend/package-lock.json"
if not lock_path.exists():
    errors.append("Frontend package-lock.json must be committed")
else:
    try:
        lock = json.loads(lock_path.read_text(encoding="utf-8"))
        manifest = json.loads(package_source)
        root_lock = lock.get("packages", {}).get("", {})
        if lock.get("lockfileVersion") != 3 or len(lock.get("packages", {})) < 50:
            errors.append("Frontend lockfile must contain a complete npm v3 dependency graph")
        for section in ["dependencies", "devDependencies"]:
            if root_lock.get(section, {}) != manifest.get(section, {}):
                errors.append(f"Frontend lockfile root {section} must exactly match package.json")
        for dependency in ["node_modules/react", "node_modules/vite", "node_modules/esbuild", "node_modules/rollup"]:
            if dependency not in lock.get("packages", {}):
                errors.append(f"Frontend lockfile dependency graph is incomplete: {dependency}")
        for location, entry in lock.get("packages", {}).items():
            if not location:
                continue
            if not str(entry.get("resolved", "")).startswith("https://registry.npmjs.org/"):
                errors.append(f"Frontend lockfile has an untrusted or missing resolved URL: {location}")
            integrity = str(entry.get("integrity", ""))
            if not integrity.startswith("sha512-"):
                errors.append(f"Frontend lockfile has no SHA-512 integrity: {location}")
            else:
                try:
                    if len(base64.b64decode(integrity.removeprefix("sha512-"), validate=True)) != 64:
                        errors.append(f"Frontend lockfile has malformed SHA-512 integrity: {location}")
                except ValueError:
                    errors.append(f"Frontend lockfile has malformed SHA-512 integrity: {location}")
        if "react-leaflet" in json.dumps(lock):
            errors.append("React-Leaflet must be absent from the commercial frontend dependency graph")
    except (json.JSONDecodeError, OSError) as exception:
        errors.append(f"Frontend lockfile is unreadable: {exception}")
frontend_docker_source = (ROOT / "frontend/Dockerfile").read_text(encoding="utf-8", errors="ignore")
verify_all_source = (ROOT / "scripts/verify-all.sh").read_text(encoding="utf-8", errors="ignore") + (ROOT / "scripts/verify-all.ps1").read_text(encoding="utf-8", errors="ignore")
if "cache: npm" in ci_source or "cache-dependency-path" in ci_source:
    errors.append("Frontend CI must not restore npm cache before the fail-closed lockfile verifier")
if "npm install --package-lock-only" in ci_source + frontend_docker_source + verify_all_source:
    errors.append("CI, Docker and local release gates must never generate a dependency graph during verification")
if "COPY package.json package-lock.json ./" not in frontend_docker_source or "RUN npm ci" not in frontend_docker_source:
    errors.append("Frontend Docker build must require the committed lockfile and use npm ci")
if "else npm install" in frontend_docker_source or "package-lock.json*" in frontend_docker_source:
    errors.append("Frontend Docker build must fail closed when package-lock.json is absent")
idempotency_source = (ROOT / "backend/src/main/java/com/snowops/service/IdempotencyService.java").read_text(encoding="utf-8", errors="ignore")
idempotency_cipher_source = (ROOT / "backend/src/main/java/com/snowops/service/IdempotencyCipher.java").read_text(encoding="utf-8", errors="ignore")
for required in ["LIMIT 500", "expires_at <= :now", "DELETE FROM api_idempotency_keys target"]:
    if required not in idempotency_source:
        errors.append(f"Expired idempotency receipts require bounded opportunistic cleanup: {required}")
command_queue_source = (ROOT / "frontend/src/driverCommandQueue.ts").read_text(encoding="utf-8", errors="ignore")
command_core_source = (ROOT / "frontend/src/driverCommandQueueCore.ts").read_text(encoding="utf-8", errors="ignore")
if "indexedDB.open" not in command_queue_source or "localStorage.setItem" in command_queue_source + command_core_source:
    errors.append("Authoritative driver lifecycle commands must be stored in IndexedDB, not localStorage")
if "recorded_at >= ws.started_at" not in tracking_repository_source or "recorded_at <= ws.ended_at" not in tracking_repository_source:
    errors.append("Coverage and cost GPS queries must stay inside the actual work-session interval")
if not (ROOT / "backend/src/main/resources/db/migration/V38__api_idempotency_and_pilot_concurrency.sql").exists():
    errors.append("API idempotency persistence migration V38 is missing")
for required in ["VersionGuard.require", "Idempotency-Key", "expectedVersion"]:
    if required not in java_source + frontend_source:
        errors.append(f"Pilot command concurrency protection is missing: {required}")
if "response_ciphertext" not in idempotency_source + (ROOT / "backend/src/main/resources/db/migration/V38__api_idempotency_and_pilot_concurrency.sql").read_text(encoding="utf-8", errors="ignore") or "response_json" in idempotency_source:
    errors.append("Idempotency responses must be stored as ciphertext, never plaintext JSON")
for required in ["AES/GCM/NoPadding", "SecureRandom", "IDEMPOTENCY_RECEIPT_TAMPERED"]:
    if required not in idempotency_cipher_source:
        errors.append(f"Idempotency response encryption contract is missing: {required}")
for required_path in ["scripts/upload-backup-offsite.sh", "scripts/tls-init.sh", "scripts/tls-renew.sh",
                      "deploy/systemd/snowops-tls-renew.timer", "docker-compose.prod.ci.yml"]:
    if not (ROOT / required_path).exists():
        errors.append(f"Production lifecycle hardening is missing: {required_path}")
if "pilot.cdp.mjs" not in package_source or "npm run test:e2e" not in ci_source:
    errors.append("Dependency-free browser acceptance must remain wired into package scripts and CI")

production_safety_source = (ROOT / "backend/src/main/java/com/snowops/config/ProductionSafetyVerifier.java").read_text(encoding="utf-8", errors="ignore")
for required in ["bootstrapAdminPassword", "PasswordEncoder", "SNOWOPS_BOOTSTRAP_ADMIN_PASSWORD_FILE", "SNOWOPS_IDEMPOTENCY_ENCRYPTION_SECRET", "SNOWOPS_SENSITIVE_DATA_ENCRYPTION_SECRET"]:
    if required not in production_safety_source + prod_compose_source:
        errors.append(f"Fresh production databases require secure first-start admin bootstrap: {required}")

security_config_source = (ROOT / "backend/src/main/java/com/snowops/config/SecurityConfig.java").read_text(encoding="utf-8", errors="ignore")
if '"Idempotency-Key"' not in security_config_source:
    errors.append("CORS must allow the Idempotency-Key header used by the admin frontend")
if "snowops_admin_password:" not in prod_compose_source or "SNOWOPS_ADMIN_PASSWORD_FILE" not in prod_compose_source or "deploy/secrets/" not in (ROOT / ".gitignore").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Production admin bootstrap must use ignored mounted secret material")

verify_backup_source = (ROOT / "scripts/verify-backup.sh").read_text(encoding="utf-8", errors="ignore")
offsite_backup_source = (ROOT / "scripts/upload-backup-offsite.sh").read_text(encoding="utf-8", errors="ignore")
if "Unsafe path in media archive" not in verify_backup_source or "non-regular entry" not in verify_backup_source:
    errors.append("Backup media archives must reject traversal, symbolic links and other non-regular members before restore")
for required in ["remote_manifest", "Remote checksum mismatch", "read back"]:
    if required not in offsite_backup_source:
        errors.append(f"Off-site backup must be downloaded and checksum-verified after upload: {required}")


# v25 final MVP reliability contracts.
gps_batch_core_source = (ROOT / "frontend/src/gpsBatchCore.ts").read_text(encoding="utf-8", errors="ignore")
action_idempotency_source = (ROOT / "frontend/src/actionIdempotency.ts").read_text(encoding="utf-8", errors="ignore")
driver_controller_source_v25 = (ROOT / "backend/src/main/java/com/snowops/web/DriverController.java").read_text(encoding="utf-8", errors="ignore")
api_models_source = (ROOT / "backend/src/main/java/com/snowops/web/ApiModels.java").read_text(encoding="utf-8", errors="ignore")
v39_source = (MIGRATIONS / "V39__gps_batch_receipts.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V39__gps_batch_receipts.sql").exists() else ""
v40_source = (MIGRATIONS / "V40__active_system_admin_guard.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V40__active_system_admin_guard.sql").exists() else ""

for required in ["DriverHeartbeatView", "state.status !== 'ACTIVE'", "stopTrackingLocally()", "window.setInterval(() => { void checkRemoteState() }, 10000)"]:
    if required not in api_models_source + driver_controller_source_v25 + driver_page_source:
        errors.append(f"Remote driver stop contract is missing: {required}")
for required in ["ws.started_at IS NOT NULL", "p.recorded_at >= ws.started_at", "p.recorded_at <= ws.ended_at", "work_session_pauses"]:
    if required not in tracking_repository_source:
        errors.append(f"GPS analytics must remain bounded by active work intervals: {required}")
for method_name in ["gpsPoints", "latestAcceptedPoint", "nextAcceptedPoint", "closestRoadToLatestPoint", "coverageCandidates", "coverageCandidatesForSession", "lowAccuracyCountsForSession", "countQuality"]:
    method_start = tracking_repository_source.find(f" {method_name}(")
    method_end = tracking_repository_source.find("\n    public ", method_start + 1)
    method_source = tracking_repository_source[method_start:method_end if method_end >= 0 else None]
    if method_start < 0 or "work_session_pauses" not in method_source:
        errors.append(f"GPS analytics method must exclude explicit pauses: {method_name}")
for required in ["EVIDENCE_BEFORE_SESSION", "EVIDENCE_OUTSIDE_SESSION", "EVIDENCE_DURING_PAUSE", "intervalOverlapsPause"]:
    if required not in evidence_service_source:
        errors.append(f"Evidence capture interval protection is missing: {required}")
for required in ["payload_sha256", "completed_at"]:
    if required not in v39_source:
        errors.append(f"GPS batch receipt migration is missing: {required}")
for required in ["clientBatchId", "payloadSha256", "receiptId", "duplicate"]:
    if required not in api_models_source:
        errors.append(f"GPS batch DTO receipt contract is missing: {required}")
for required in ["crypto.randomUUID", "gpsPayloadSha256", "verifyGpsBatchReceipt", "canonicalInstant"]:
    if required not in gps_batch_core_source + gps_queue_source + driver_page_source:
        errors.append(f"GPS client receipt verification is missing: {required}")
receipt_verify_index = driver_page_source.find("verifyGpsBatchReceipt(receipt")
confirmed_remove_index = driver_page_source.find("await removeGpsPoints(batch.points", receipt_verify_index)
if receipt_verify_index < 0 or confirmed_remove_index < receipt_verify_index:
    errors.append("GPS points must be deleted only after the exact server receipt is verified")
if "const capturedAt = new Date().toISOString()" not in driver_page_source or "actualDurationSeconds" not in driver_page_source:
    errors.append("Video evidence must preserve its real capture start and measured duration")
for required in ["snowops_require_active_system_admin", "DEFERRABLE INITIALLY DEFERRED", "user_accounts", "user_memberships"]:
    if required not in v40_source:
        errors.append(f"Database-level final system administrator guard is missing: {required}")
if "pg_advisory_xact_lock" not in (ROOT / "backend/src/main/java/com/snowops/data/UserAccessRepository.java").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Application-level last-admin transitions must remain serialized")
if "PERFORM pg_advisory_xact_lock(8432751902146)" not in v40_source:
    errors.append("Database final-admin trigger must serialize direct concurrent transactions")
for required in ["path.startsWith('/api/driver/')", "path.startsWith('/api/auth/')", "completeAdminAction", "IDEMPOTENCY_REQUEST_IN_PROGRESS"]:
    if required not in action_idempotency_source:
        errors.append(f"Action-level frontend idempotency is missing: {required}")
if ci_source.count("--no-build") < 2 or "docker save" not in ci_source or "snowops-release-images-${{ github.sha }}" not in ci_source:
    errors.append("Dev and production acceptance must reuse one exported release image bundle without rebuilding")
if re.search(r"docker compose[^\n]*up[^\n]*--build", ci_source):
    errors.append("Acceptance jobs must not rebuild the already scanned release images")
for required in ["SNOWOPS_BACKEND_IMAGE", "SNOWOPS_FRONTEND_IMAGE"]:
    if required not in compose_source or required not in prod_compose_source:
        errors.append(f"Compose must accept the immutable CI image reference: {required}")
for required in ["SNOWOPS_E2E_PRODUCTION", "SNOWOPS_E2E_IGNORE_CERTIFICATE_ERRORS", "https://localhost:18443"]:
    if required not in ci_source:
        errors.append(f"Production TLS/CSP browser acceptance is missing: {required}")


# v26 MVP observability, browser lifecycle and supply-chain contracts.
pilot_metrics_source = (ROOT / "backend/src/main/java/com/snowops/operations/SnowOpsPilotMetrics.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/operations/SnowOpsPilotMetrics.java").exists() else ""
system_diagnostics_source = (ROOT / "backend/src/main/java/com/snowops/web/SystemDiagnosticsController.java").read_text(encoding="utf-8", errors="ignore")
e2e_source = (ROOT / "frontend/e2e/pilot.cdp.mjs").read_text(encoding="utf-8", errors="ignore")
for required in ["snowops_pilot_sessions_completed_30d", "snowops_pilot_sessions_manual_coverage_30d", "snowops_pilot_publication_delay_p50_seconds_30d", "session_mode = 'REAL'"]:
    if required not in pilot_metrics_source:
        errors.append(f"Pilot scorecard contract is missing: {required}")
if 'result.put("pilot", pilotMetrics.snapshot())' not in system_diagnostics_source:
    errors.append("System diagnostics must expose the pilot scorecard")
for required in ["Network.emulateNetworkConditions", "Завершение сохранено на телефоне", "Browser.setPermission", "assertAccessibleControls", "Browser E2E driver lifecycle"]:
    if required not in e2e_source:
        errors.append(f"Full browser driver lifecycle contract is missing: {required}")
for required_path in ["docker-compose.alerting.yml", "deploy/monitoring/prometheus-alerting.yml", "deploy/monitoring/alertmanager.example.yml", "docs/CURRENT_STATE.md", "backend/src/main/resources/db/migration/V41__pilot_scorecard_indexes.sql"]:
    if not (ROOT / required_path).exists():
        errors.append(f"MVP operations/documentation contract is missing: {required_path}")
for required in ["npm sbom --sbom-format cyclonedx", "snowops-backend.cdx.json", "scanners: vuln,secret,misconfig", "severity: HIGH,CRITICAL", "promtool", "amtool"]:
    if required not in ci_source:
        errors.append(f"Supply-chain release contract is missing: {required}")

# v27 explicit session mode, map-provider and dependency-integrity contracts.
map_source = (ROOT / "frontend/src/components/MapView.tsx").read_text(encoding="utf-8", errors="ignore")
leaflet_declarations = (ROOT / "frontend/src/leaflet.d.ts").read_text(encoding="utf-8", errors="ignore")
lock_verifier_source = (ROOT / "frontend/scripts/verify-lockfile.mjs").read_text(encoding="utf-8", errors="ignore") if (ROOT / "frontend/scripts/verify-lockfile.mjs").exists() else ""
v42_path = ROOT / "backend/src/main/resources/db/migration/V42__explicit_work_session_mode.sql"
v42_source = v42_path.read_text(encoding="utf-8", errors="ignore") if v42_path.exists() else ""
for forbidden in ["react-leaflet", "MapContainer", "TileLayer"]:
    if forbidden in package_source + map_source:
        errors.append(f"Direct Leaflet map must not retain React-Leaflet artifact: {forbidden}")
for required in ["L.map", "L.tileLayer", "VITE_TILE_URL", "VITE_TILE_ATTRIBUTION", "https://tile.openstreetmap.org/{z}/{x}/{y}.png"]:
    if required not in map_source + leaflet_declarations:
        errors.append(f"Configurable direct Leaflet map contract is missing: {required}")
for nginx_contract in [nginx_source, (ROOT / "frontend/nginx/default.conf").read_text(encoding="utf-8", errors="ignore")]:
    if "strict-origin-when-cross-origin" not in nginx_contract or "no-referrer" in nginx_contract:
        errors.append("Map-serving nginx must preserve an origin referrer for tile-provider policy compliance")
if "__SNOWOPS_TILE_CSP_SOURCE__" not in (ROOT / "frontend/nginx/default.conf").read_text(encoding="utf-8", errors="ignore"):
    errors.append("Frontend CSP tile source must remain a build-time provider placeholder")
for required in ["VITE_TILE_URL", "VITE_TILE_ATTRIBUTION", "SNOWOPS_TILE_CSP_SOURCE"]:
    if required not in compose_source or required not in ci_source:
        errors.append(f"Build-time map-provider configuration is missing: {required}")
if "SNOWOPS_TILE_CSP_SOURCE" not in prod_compose_source:
    errors.append("Production TLS edge must retain the runtime tile CSP source")
if not v42_path.exists():
    errors.append("Explicit work-session mode migration V42 is missing")
else:
    for required in ["session_mode", "CHECK (session_mode IN ('REAL', 'TEST'))", "OLD.status <> 'PLANNED' OR NEW.status <> 'PLANNED'", "regexp_replace(reason"]:
        if required not in v42_source:
            errors.append(f"Work-session mode database invariant is missing: {required}")
demo_v6_source = (ROOT / "backend/src/main/resources/db/demo/V6__lesnye_morkvashi_pilot.sql").read_text(encoding="utf-8", errors="ignore")
if "session_mode" in demo_v6_source:
    errors.append("Historical demo migration V6 must remain executable before session_mode is introduced by V42")
for required in ["WorkSessionMode", "sessionMode", "session_mode = 'REAL'"]:
    if required not in java_source:
        errors.append(f"Explicit REAL/TEST application contract is missing: {required}")
for obsolete in ['reason = "[TEST]', 'reason = "[ТЕСТ]']:
    if obsolete in (ROOT / "scripts/smoke.ps1").read_text(encoding="utf-8", errors="ignore") + (ROOT / "scripts/qa.ps1").read_text(encoding="utf-8", errors="ignore"):
        errors.append("Automated test sessions must use sessionMode=TEST, not a reason prefix")
for required in ["sha512-", "registry.npmjs.org", "react-leaflet", "lockfile: PASS"]:
    if required not in lock_verifier_source:
        errors.append(f"Fail-closed lockfile verifier is incomplete: {required}")
for required_path in ["THIRD_PARTY_NOTICES.md", "docs/DEPENDENCY_POLICY.md"]:
    if not (ROOT / required_path).exists():
        errors.append(f"Dependency/legal notice is missing: {required_path}")


# v28 aggregate weather and command replay contracts.
v43_path = MIGRATIONS / "V43__operation_weather_and_command_integrity.sql"
v43_source = v43_path.read_text(encoding="utf-8", errors="ignore") if v43_path.exists() else ""
idempotency_source = (ROOT / "backend/src/main/java/com/snowops/service/IdempotencyService.java").read_text(encoding="utf-8", errors="ignore")
work_session_service_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionService.java").read_text(encoding="utf-8", errors="ignore")
work_session_creation_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionCreationService.java").read_text(encoding="utf-8", errors="ignore")
if not v43_path.exists():
    errors.append("Operation weather/command integrity migration V43 is missing")
else:
    for required in [
        "trg_work_operation_weather_scope",
        "trg_work_operation_weather_inheritance",
        "trg_work_session_operation_scope",
        "Bound work operation weather is immutable after session creation",
        "Work session weather must match the operation weather",
        "UPDATE work_operations o",
        "status <> 'PUBLISHED'",
    ]:
        if required not in v43_source:
            errors.append(f"V43 operation weather protection is missing: {required}")
if "requireOperationForUpdate(request.operationId())" not in work_session_creation_source:
    errors.append("Session creation must lock an existing operation before checking/binding aggregate state")
if "operation.setWeatherEvent(weather)" not in work_session_creation_source:
    errors.append("The first explicit session weather must bind the parent operation")
if not re.search(r"operation\.setWeatherEvent\(weather\);[\s\S]{0,700}operations\.flush\(\);", work_session_creation_source):
    errors.append("The bound parent weather must flush before Hibernate inserts the new session")
if "public void executeVoid(" not in idempotency_source or "return Boolean.TRUE" not in idempotency_source:
    errors.append("Void administrative commands must support encrypted idempotency receipts")
for required in [
    "work-session:start:",
    "work-session:pause:",
    "work-session:complete:",
    "work-session:cancel:",
    "work-session:driver-link:rotate:",
    "work-session:driver-link:revoke:",
    "work-session:recalculate:",
    "work-session:publish:",
    "work-session:report:correct:",
    "work-session:report:revoke:",
    "work-session:coverage:override:",
]:
    if required not in controller_source:
        errors.append(f"Critical administrative command lacks server idempotency: {required}")
smoke_source = (ROOT / "scripts/smoke.ps1").read_text(encoding="utf-8", errors="ignore")
if "smoke-publish-" not in smoke_source or "Idempotent publication replay returned a different result" not in smoke_source:
    errors.append("Release smoke must send and replay the publication Idempotency-Key")



# v30 product/code maximization contracts.
release_preflight = (ROOT / "scripts/release_manifest.py").read_text(encoding="utf-8", errors="ignore") if (ROOT / "scripts/release_manifest.py").exists() else ""
metrics_filter_source = (ROOT / "backend/src/main/java/com/snowops/security/MetricsTokenFilter.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/security/MetricsTokenFilter.java").exists() else ""
rate_limit_source = (ROOT / "backend/src/main/java/com/snowops/service/RateLimitService.java").read_text(encoding="utf-8", errors="ignore")
upgrade_it_source = (ROOT / "backend/src/test/java/com/snowops/integration/FlywayUpgradeIT.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/test/java/com/snowops/integration/FlywayUpgradeIT.java").exists() else ""
security_it_source = (ROOT / "backend/src/test/java/com/snowops/integration/SecurityBoundaryIT.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/test/java/com/snowops/integration/SecurityBoundaryIT.java").exists() else ""
flyway_it_source = (ROOT / "backend/src/test/java/com/snowops/integration/FlywayPostgisIT.java").read_text(encoding="utf-8", errors="ignore")
for required_path in [
    "scripts/release_manifest.py", "scripts/verify-production-release.sh", "scripts/verify-production-release.ps1",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v39.json", "scripts/restore-rehearsal.sh",
    "scripts/capture-performance-baseline.sh", "scripts/performance-baseline.sql",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current release artifact is missing: {required_path}")
if "build:" in prod_compose_source or "snowops-backend:local" in prod_compose_source or "snowops-frontend:local" in prod_compose_source:
    errors.append("Production compose must not rebuild or silently fall back to local application images")
for required in ["SNOWOPS_RELEASE_VERSION", "SNOWOPS_RELEASE_COMMIT", "SNOWOPS_SOURCE_ZIP_SHA256", "SNOWOPS_METRICS_TOKEN_FILE"]:
    if required not in prod_compose_source + prod_env_source + ci_source:
        errors.append(f"Release identity/security passthrough is missing: {required}")
for required in ["@sha256:", "TIERED_FAIL_SECURE", "runtimeFiles"]:
    if required not in prod_env_source + release_preflight:
        errors.append(f"Immutable release preflight is incomplete: {required}")
for required in ["/actuator/prometheus", "MessageDigest.isEqual", "WWW-Authenticate", "snowops.metrics.token-file"]:
    if required not in metrics_filter_source + application_source:
        errors.append(f"Application-level metrics protection is incomplete: {required}")
if "TIERED_FAIL_SECURE" not in production_source or "RATE_LIMIT_BACKEND_UNAVAILABLE" not in rate_limit_source:
    errors.append("Production rate limiting must fail secure for sensitive buckets and degrade locally for operational traffic")
for required in ["concurrentIdempotencyReplayExecutesActionExactlyOnce", "concurrentSessionCreationCannotSplitOperationWeather", "v43DatabaseGuardsOperationWeatherAndSettlementBoundaries"]:
    if required not in flyway_it_source:
        errors.append(f"v28 executable integration proof is missing: {required}")
for required in ["v43NormalizesOneConsistentLegacyWeatherEvent", "v43FailsClosedForAmbiguousLegacyWeatherEvents"]:
    if required not in upgrade_it_source:
        errors.append(f"V42-to-V43 upgrade proof is missing: {required}")
for required in ["authenticatedViewerCannotCrossSettlementBoundaryOrOpenAdminDiagnostics", "administrativeMutationWithoutCsrfIsRejected", "prometheusEndpointRequiresDedicatedBearerTokenAtApplicationBoundary"]:
    if required not in security_it_source:
        errors.append(f"Security boundary integration proof is missing: {required}")
if "0.44.0" not in (ROOT / "backend/pom.xml").read_text(encoding="utf-8", errors="ignore") or '"version": "0.44.0"' not in package_source:
    errors.append("Backend and frontend release versions must be synchronized at 0.44.0")
rbac_runbook_source = (ROOT / "docs/ops/rbac-setup.md").read_text(encoding="utf-8", errors="ignore")
if "SnowOps v7" in rbac_runbook_source or "{noop}change-me" in rbac_runbook_source:
    errors.append("Current RBAC runbook must not retain obsolete version labels or unsafe noop password examples")

# v31 lifecycle integrity and operation workspace contracts.
v44_source = (MIGRATIONS / "V44__driver_input_sync_and_corrective_sessions.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V44__driver_input_sync_and_corrective_sessions.sql").exists() else ""
driver_policy_source = (ROOT / "backend/src/main/java/com/snowops/service/DriverInputPolicyService.java").read_text(encoding="utf-8", errors="ignore")
review_source = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionReviewService.java").read_text(encoding="utf-8", errors="ignore")
workspace_source = (ROOT / "backend/src/main/java/com/snowops/service/OperationWorkspaceService.java").read_text(encoding="utf-8", errors="ignore")
operations_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/OperationsRepository.java").read_text(encoding="utf-8", errors="ignore")
driver_recovery_source = (ROOT / "frontend/src/driverRecovery.ts").read_text(encoding="utf-8", errors="ignore")
driver_terminal_source = (ROOT / "frontend/src/hooks/useDriverTerminalRecovery.ts").read_text(encoding="utf-8", errors="ignore")
driver_command_source = (ROOT / "frontend/src/driverCommandQueueCore.ts").read_text(encoding="utf-8", errors="ignore")
for required in [
    "driver_input_deadline_at", "chk_terminal_driver_input_closed", "Closed driver input state is immutable",
    "corrective_parent_session_id", "Corrective parent session is immutable",
]:
    if required not in v44_source:
        errors.append(f"V44 lifecycle protection is missing: {required}")
for required in ["DRIVER_SYNC_CONFIRMED", "closeForReview", "requireInputOpen", "driverInputClosedAt"]:
    if required not in driver_policy_source:
        errors.append(f"Driver input policy is incomplete: {required}")
if "CORRECTIVE_SESSION_UNRESOLVED" not in review_source or "unresolvedCorrectiveChildCount" not in operations_repository_source:
    errors.append("Publication must wait for unresolved corrective sessions")
for required in ["OperationWorkspaceView", "sessionsForWorkspace", "costs(sessionIds)", "disputesForSessions"]:
    if required not in workspace_source:
        errors.append(f"Bounded operation workspace is incomplete: {required}")
for required in ["effective_forecast", "unpriced_materials", "sessions_awaiting_driver_sync", "session_mode = 'REAL'"]:
    if required not in operations_repository_source:
        errors.append(f"Operation financial/attention aggregate is incomplete: {required}")
for required in ["SNOWOPS-RECOVERY-V5", "payloadSha256", "clearDriverRecovery"]:
    if required not in driver_recovery_source:
        errors.append(f"Driver recovery export is incomplete: {required}")
if "recoveryExported" not in driver_terminal_source or "Удаление без сохранённой копии заблокировано" not in driver_terminal_source:
    errors.append("Local driver recovery must be exported before explicit deletion")
for required in ["LOCAL_RETENTION_EXPIRED", "LOCAL_COMMAND_CORRUPTED", "recoveryRawPayload"]:
    if required not in driver_command_source:
        errors.append(f"Lifecycle command recovery preservation is incomplete: {required}")
if "Redis rate-limit script returned no counter" not in rate_limit_source:
    errors.append("Null Redis script responses must follow the configured outage policy")
for required_path in [
    "docs/releases/THIRTY_FIRST_LIFECYCLE_INTEGRITY_PASS.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v38.json",
    "frontend/tests/v31-contracts.test.mjs",
    "RELEASE_VERIFICATION_v38.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current lifecycle/operational artifact is missing: {required_path}")



# v32 operational completeness contracts (execution remains part of pre-MVP gate).
v45_source = (MIGRATIONS / "V45__operational_completeness.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V45__operational_completeness.sql").exists() else ""
recovery_intake_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageService.java").read_text(encoding="utf-8", errors="ignore")
notification_settings_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationSettingsService.java").read_text(encoding="utf-8", errors="ignore")
onboarding_source = (ROOT / "backend/src/main/java/com/snowops/service/OnboardingService.java").read_text(encoding="utf-8", errors="ignore")
for required in ["recovery_packages", "settlement_notification_targets", "uk_season_budget_one_active", "total_material_amount_kopecks"]:
    if required not in v45_source:
        errors.append(f"V45 operational completeness is missing: {required}")
recovery_v32_inspector_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java").exists() else ""
for required in ["RECOVERY_DIGEST_MISMATCH", "RECOVERY_SESSION_MISMATCH"]:
    if required not in recovery_intake_source + recovery_v32_inspector_source:
        errors.append(f"Recovery quarantine contract is incomplete: {required}")
if "storage.stage" not in recovery_intake_source and "payloadCiphertext" not in recovery_intake_source:
    errors.append("Recovery quarantine must persist encrypted content or stage it in protected object storage")
for required in ["destinationFingerprint", "eventCategories", "requireAllowedWebhook"]:
    if required not in notification_settings_source:
        errors.append(f"Tenant notification contract is incomplete: {required}")
if "readyForRealOperation" not in onboarding_source or "readyForTestRun" not in onboarding_source:
    errors.append("Computed onboarding readiness contract is incomplete")


# v33 season integrity, notification isolation and recovery completion contracts.
v46_source = (MIGRATIONS / "V46__season_integrity_notification_isolation_and_recovery_storage.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V46__season_integrity_notification_isolation_and_recovery_storage.sql").exists() else ""
notification_event_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationService.java").read_text(encoding="utf-8", errors="ignore")
notification_fanout_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationFanoutService.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/service/NotificationFanoutService.java").exists() else ""
recovery_inspector_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageInspector.java").exists() else ""
recovery_payload_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPayloadCipher.java").read_text(encoding="utf-8", errors="ignore") if (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPayloadCipher.java").exists() else ""
onboarding_repository_source = (ROOT / "backend/src/main/java/com/snowops/data/OnboardingRepository.java").read_text(encoding="utf-8", errors="ignore")
readiness_page_source = (ROOT / "frontend/src/pages/OperationalReadinessPage.tsx").read_text(encoding="utf-8", errors="ignore")
for required in [
    "ALTER COLUMN season_budget_id SET NOT NULL", "ex_season_budget_no_overlap",
    "chk_closed_season_snapshot", "Every work operation must belong to a season",
    "notification_events", "LEGACY_TARGET_UNBOUND", "storage_object_id",
    "DRIVER_SESSION_SIGNED", "content_expires_at", "Recovery package decision is immutable",
]:
    if required not in v46_source:
        errors.append(f"V46 season/notification/recovery integrity is missing: {required}")
for required in ["performs no target", "NotificationEventRepository", "events.enqueue"]:
    if required not in notification_event_source:
        errors.append(f"Notification business transaction isolation is incomplete: {required}")
for required in ["NotificationFanoutService", "enqueueFailedTarget", "requireAllowedWebhook"]:
    if required not in notification_fanout_source + notification_settings_source:
        errors.append(f"Notification fan-out isolation is incomplete: {required}")
for required in ["JsonParser", "payloadHmacSha256", "snowops-driver-recovery-v3"]:
    if required not in recovery_inspector_source + driver_recovery_source:
        errors.append(f"Streamed signed recovery inspection is incomplete: {required}")
for required in ["CipherInputStream", "snowops-recovery-object-v1"]:
    if required not in recovery_payload_source:
        errors.append(f"Recovery object encryption is incomplete: {required}")
for required in ["compatibleVehicleRateChains", "driver_sync_confirmed_at", "quality_status = 'ACCEPTED'", "QUARANTINED"]:
    if required not in onboarding_repository_source + onboarding_source:
        errors.append(f"Operational readiness proof is too shallow: {required}")
for required in ["canManageSettlement", "api<AuthUser>('/api/auth/me')", "подписан сессией", "minLength={32}"]:
    if required not in readiness_page_source:
        errors.append(f"Role-aware readiness/recovery UI is incomplete: {required}")
for required_path in [
    "docs/releases/THIRTY_THIRD_SEASON_INTEGRITY_PASS.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v33.json",
    "frontend/tests/v33-contracts.test.mjs",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current v33 release artifact is missing: {required_path}")


# v34 closed-season consistency, recovery durability and notification lifecycle contracts.
v47_source = (MIGRATIONS / "V47__closed_season_consistency_recovery_and_notification_lifecycle.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V47__closed_season_consistency_recovery_and_notification_lifecycle.sql").exists() else ""
season_aggregate_v34_source = (ROOT / "backend/src/main/java/com/snowops/service/SeasonAggregateService.java").read_text(encoding="utf-8", errors="ignore")
notification_outbox_v34_source = (ROOT / "backend/src/main/java/com/snowops/data/NotificationOutboxRepository.java").read_text(encoding="utf-8", errors="ignore")
notification_retention_v34_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationRetentionService.java").read_text(encoding="utf-8", errors="ignore")
incremental_sha_source = (ROOT / "frontend/src/incrementalSha256.ts").read_text(encoding="utf-8", errors="ignore") if (ROOT / "frontend/src/incrementalSha256.ts").exists() else ""
for required in [
    "season_adjustments", "snowops_lock_mutable_season", "content_revision",
    "send_started_at", "payload_redacted_at", "status IN ('PENDING','RETRY','SENDING')",
]:
    if required not in v47_source:
        errors.append(f"V47 closed-season/recovery/notification lifecycle is missing: {required}")
for required in ["operation.season_budget_id = :seasonBudgetId", "adjustmentTotalKopecks", "closedSnapshot"]:
    if required not in season_aggregate_v34_source:
        errors.append(f"Season aggregate is not bound to the configured season/amendments: {required}")
for required in ["SNOWOPS-RECOVERY-V4", "sha256BlobIncrementally", "payloadHmacSha256"]:
    if required not in driver_recovery_source + incremental_sha_source:
        errors.append(f"Recovery bundle v4 is incomplete: {required}")
for required in ["MAX_MEDIA_ITEMS", "safeHeaderValue", "RECOVERY_GPS_TOO_MANY"]:
    if required not in recovery_inspector_source:
        errors.append(f"Recovery bundle server validation is incomplete: {required}")
for required in ["status = 'SENDING'", "send_started_at", "purgeTerminalBefore", "redactFailedBefore"]:
    if required not in notification_outbox_v34_source + notification_retention_v34_source:
        errors.append(f"Notification lifecycle/retention is incomplete: {required}")
for required_path in [
    "docs/releases/THIRTY_FOURTH_CLOSED_SEASON_CONSISTENCY_PASS.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v34.json",
    "frontend/tests/v34-contracts.test.mjs",
    "docs/releases/RELEASE_VERIFICATION_v34.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current v34 release artifact is missing: {required_path}")


# v35 UX safety, governance and maintainability finish contracts.
v48_source = (MIGRATIONS / "V48__ux_governance_and_lifecycle_finish.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V48__ux_governance_and_lifecycle_finish.sql").exists() else ""
recovery_v35_source = (ROOT / "frontend/src/driverRecovery.ts").read_text(encoding="utf-8", errors="ignore") + (ROOT / "frontend/src/gpsQueue.ts").read_text(encoding="utf-8", errors="ignore")
recovery_service_v35_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryPackageService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/service/RecoveryStorageReplacementService.java").read_text(encoding="utf-8", errors="ignore")
adjustment_v35_source = (ROOT / "backend/src/main/java/com/snowops/service/SeasonAdjustmentService.java").read_text(encoding="utf-8", errors="ignore")
notification_settings_v35_source = (ROOT / "backend/src/main/java/com/snowops/data/NotificationSettingsRepository.java").read_text(encoding="utf-8", errors="ignore")
for required in ["close_homes_count", "PENDING_APPROVAL", "public_explanation", "review_due_at", "hard_expire_at", "storage_repair_count"]:
    if required not in v48_source:
        errors.append(f"V48 governance/retention boundary is missing: {required}")
for required in ["SNOWOPS-RECOVERY-V5", "exportGpsJsonl", "USER_CONFIRMED_DOWNLOAD"]:
    if required not in recovery_v35_source + driver_terminal_source:
        errors.append(f"Recovery v5 safe export is incomplete: {required}")
for required in ["requestDeleteObject", "RECOVERY_STORAGE_REPAIRED"]:
    if required not in recovery_service_v35_source + (ROOT / "backend/src/main/java/com/snowops/service/MediaStorageFinalizer.java").read_text(encoding="utf-8", errors="ignore"):
        errors.append(f"Recovery storage repair boundary is incomplete: {required}")
for required in ["second-approval-threshold-rub", "SEASON_ADJUSTMENT_SELF_APPROVAL_FORBIDDEN", "publicExplanation"]:
    if required not in adjustment_v35_source + (ROOT / "backend/src/main/java/com/snowops/model/SeasonAdjustment.java").read_text(encoding="utf-8", errors="ignore"):
        errors.append(f"Season adjustment governance is incomplete: {required}")
for required in ["deliveryCounts", "purgeRedactedFailedBefore"]:
    if required not in notification_settings_v35_source + notification_retention_v34_source:
        errors.append(f"Notification queue lifecycle finish is incomplete: {required}")
for required_path in [
    "docs/releases/THIRTY_FIFTH_UX_GOVERNANCE_FINISH.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v35.json",
    "frontend/tests/v35-contracts.test.mjs",
    "RELEASE_VERIFICATION_v35.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current v35 release artifact is missing: {required_path}")



# v36 transactional governance contracts.
v49_source = (MIGRATIONS / "V49__transactional_governance_and_dlq.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V49__transactional_governance_and_dlq.sql").exists() else ""
recovery_v36_source = (ROOT / "backend/src/main/java/com/snowops/service/RecoveryStorageReplacementService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/service/RecoveryStorageReplacementCoordinator.java").read_text(encoding="utf-8", errors="ignore")
notification_v36_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationFanoutService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/data/NotificationSettingsRepository.java").read_text(encoding="utf-8", errors="ignore")
finance_v36_source = (ROOT / "backend/src/main/java/com/snowops/service/FinancialDecisionService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/service/SeasonAdjustmentService.java").read_text(encoding="utf-8", errors="ignore") + operations_repository_source
for required in ["recovery_storage_replacements", "dead_lettered_at", "replayed_from_id", "approval_scope_exposure_kopecks", "created_by_user_id"]:
    if required not in v49_source:
        errors.append(f"V49 transactional governance boundary is missing: {required}")
for required in ["getBaseContentRevision", "package -> replacement", "promote"]:
    if required not in recovery_v36_source:
        errors.append(f"Recovery two-phase promotion is incomplete: {required}")
for required in ["enabledForFanoutForShare", "replayWithCurrentTarget", "replay_count"]:
    if required not in notification_v36_source:
        errors.append(f"Notification atomic snapshot/DLQ is incomplete: {required}")
for required in ["priorOperationExposureKopecks", "splitGuardTriggered", "financialAdjustmentExposure", "governedExposure"]:
    if required not in finance_v36_source:
        errors.append(f"Financial anti-splitting governance is incomplete: {required}")
for required_path in [
    "docs/releases/THIRTY_SIXTH_TRANSACTIONAL_GOVERNANCE.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v36.json",
    "frontend/tests/v36-contracts.test.mjs",
    "RELEASE_VERIFICATION_v36.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current v36 release artifact is missing: {required_path}")

# v37 first-snowfall activation contracts.
v50_source = (MIGRATIONS / "V50__first_snowfall_activation.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V50__first_snowfall_activation.sql").exists() else ""
activation_v37_source = (ROOT / "backend/src/main/java/com/snowops/service/ActivationService.java").read_text(encoding="utf-8", errors="ignore")
telegram_v37_source = (ROOT / "backend/src/main/java/com/snowops/service/TelegramPairingService.java").read_text(encoding="utf-8", errors="ignore")
frontend_activation_v37_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in [
    "frontend/src/pages/FirstSnowfallPage.tsx",
    "frontend/src/pages/SettlementHomePage.tsx",
    "frontend/src/pages/AdminMapPage.tsx",
    "frontend/src/components/admin/SettlementForms.tsx",
])
for required in ["product_mode", "activation_campaigns", "telegram_pairing_tokens", "ux_activation_campaign_open_per_settlement"]:
    if required not in v50_source:
        errors.append(f"V50 first-snowfall activation boundary is missing: {required}")
for required in ["WorkSessionMode.TEST", "ensureActiveSeason", "ProductMode.FIRST_SNOWFALL", "completed, 5"]:
    if required not in activation_v37_source:
        errors.append(f"First-snowfall activation service is incomplete: {required}")
for required in ["PAIRING_TTL_SECONDS", "X-Telegram-Bot-Api-Secret-Token", "setTokenHash", "TELEGRAM_PAIRED"]:
    if required not in telegram_v37_source + (ROOT / "backend/src/main/java/com/snowops/web/ActivationController.java").read_text(encoding="utf-8", errors="ignore"):
        errors.append(f"Telegram pairing boundary is incomplete: {required}")
for required in ["Первый снегопад", "Сейчас важно", "Запросить продолжение", "Предпросмотр OSM", "Моё местоположение"]:
    if required not in frontend_activation_v37_source:
        errors.append(f"Customer-first activation UX is incomplete: {required}")
for required_path in [
    "docs/releases/THIRTY_SEVENTH_FIRST_SNOWFALL_ACTIVATION.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v37.json",
    "frontend/tests/v37-contracts.test.mjs",
    "RELEASE_VERIFICATION_v37.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"v37 release artifact is missing: {required_path}")

# v38 result-delivery and public-pilot boundary.
notification_v38_source = (ROOT / "backend/src/main/java/com/snowops/service/NotificationService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/service/NotificationDispatcher.java").read_text(encoding="utf-8", errors="ignore")
public_v38_source = (ROOT / "backend/src/main/java/com/snowops/service/PublicViewService.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/service/PublicReportAccessPolicy.java").read_text(encoding="utf-8", errors="ignore") + (ROOT / "backend/src/main/java/com/snowops/data/SnowOpsRepository.java").read_text(encoding="utf-8", errors="ignore")
frontend_public_v38_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in [
    "frontend/src/pages/PublicPage.tsx",
    "frontend/src/publicShare.ts",
    "frontend/src/pages/FirstSnowfallPage.tsx",
    "frontend/src/pages/SettlementHomePage.tsx",
])
for required in ["inline_keyboard", "reply_markup", "sharePublicAction", "adminAction", "Only absolute HTTP(S)"]:
    if required not in notification_v38_source:
        errors.append(f"Actionable Telegram result delivery is incomplete: {required}")
for required in ["PublicRoadSummary", "PublicShareView", "latestPublishedActivationSession", "isActivationFirstSession", "PublicReportAccessPolicy"]:
    if required not in public_v38_source + (ROOT / "backend/src/main/java/com/snowops/web/ApiModels.java").read_text(encoding="utf-8", errors="ignore"):
        errors.append(f"Public activation-result boundary is incomplete: {required}")
for required in ["Поделиться статусом", "Участки без подтверждённого результата", "navigator.share", "Отправить жителям", "Отправить в чат"]:
    if required not in frontend_public_v38_source:
        errors.append(f"Customer-facing result delivery UX is incomplete: {required}")
for source, required, label in [
    (application_source, "version: ${SNOWOPS_RELEASE_VERSION:44}", "application release default"),
    (prod_env_source, "SNOWOPS_RELEASE_VERSION=44", "production environment release"),
    (ci_source, "SNOWOPS_RELEASE_VERSION=44", "CI release identity"),
]:
    if required not in source:
        errors.append(f"v44 release identity is stale: {label}")
for required_path in [
    "docs/releases/FORTY_SECOND_PRE_MVP_STATIC_FREEZE.md",
    "docs/releases/RELEASE_MANIFEST_SCHEMA_v42.json",
    "frontend/tests/v42-contracts.test.mjs",
    "frontend/tests/v44-contracts.test.mjs",
    "RELEASE_VERIFICATION_v42.txt",
    "RELEASE_VERIFICATION_v44_RECOVERED.txt",
]:
    if not (ROOT / required_path).exists():
        errors.append(f"current recovered release artifact is missing: {required_path}")


# v39 resident response, public profiles and non-city commercial completion.
v51_source = (MIGRATIONS / "V51__resident_issues_and_public_profiles.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V51__resident_issues_and_public_profiles.sql").exists() else ""
resident_issue_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in [
    "backend/src/main/java/com/snowops/model/ResidentIssue.java",
    "backend/src/main/java/com/snowops/data/ResidentIssueRepository.java",
    "backend/src/main/java/com/snowops/service/ResidentIssueService.java",
    "backend/src/main/java/com/snowops/service/ResidentRepeatRunService.java",
    "backend/src/main/java/com/snowops/web/ResidentIssueController.java",
])
public_v39_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in [
    "backend/src/main/java/com/snowops/service/PublicViewService.java",
    "backend/src/main/java/com/snowops/service/PublicRoadPresentationService.java",
    "backend/src/main/java/com/snowops/service/PublicVisibilityService.java",
    "frontend/src/pages/PublicPage.tsx",
])
commercial_v39_source = "\n".join((ROOT / path).read_text(encoding="utf-8", errors="ignore") for path in [
    "frontend/src/pages/FirstSnowfallPage.tsx",
    "frontend/src/pages/ContractorPage.tsx",
    "frontend/src/pages/AdminDashboard.tsx",
])
for required in ["resident_issues", "support_count", "repeat_session_id", "public_visibility_profile", "public_compact_default"]:
    if required not in v51_source:
        errors.append(f"V51 resident/public profile migration is incomplete: {required}")
for required in ["duplicateForUpdate", "PUBLIC_VISIBLE", "createRepeatRun", "RESIDENT_REPEAT_RUN_CREATED", "latestRelevantSession", "publicDescription", "publicPhotoVisible"]:
    if required not in resident_issue_source:
        errors.append(f"Resident response lifecycle is incomplete: {required}")
for required in ["Зимний план ещё не настроен", "Проверить своё обращение", "Показать подробности выезда", "зафиксирован проход", "publicVisibilityProfile"]:
    if required not in public_v39_source:
        errors.append(f"Compact public response UX is incomplete: {required}")
for required in ["seasonOfferRub", "Оплата сейчас не списывается", "Выгода подрядчика", "Сводка нескольких территорий"]:
    if required not in commercial_v39_source + (ROOT / "backend/src/main/java/com/snowops/service/ActivationService.java").read_text(encoding="utf-8", errors="ignore"):
        errors.append(f"Non-city commercial completion is incomplete: {required}")


# v40 governed settlement lifecycle and commercial truth.
v52_source = (MIGRATIONS / "V52__resident_issue_governance_and_commercial_lifecycle.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V52__resident_issue_governance_and_commercial_lifecycle.sql").exists() else ""
resident_lifecycle_v40 = (ROOT / "backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java").read_text(encoding="utf-8", errors="ignore")
activation_v40 = (ROOT / "backend/src/main/java/com/snowops/service/ActivationService.java").read_text(encoding="utf-8", errors="ignore")
contractor_v40 = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionQueryService.java").read_text(encoding="utf-8", errors="ignore")
for required in ["resident_issue_intake_mode", "public_description", "public_photo_visible", "interest_confirmed_at", "contracted_at", "SEASON_ACTIVE"]:
    if required not in v52_source:
        errors.append(f"V52 governed settlement migration is incomplete: {required}")
for required in ["onStarted", "onCancelled", "onPublished", "byRepeatSessionForUpdate"]:
    if required not in resident_lifecycle_v40 + resident_issue_source:
        errors.append(f"Resident issue event lifecycle is incomplete: {required}")
for required in ["INTEREST_CONFIRMED", "COMMERCIAL_REVIEW", "CONTRACTED", "SEASON_ACTIVE", "markContracted"]:
    if required not in activation_v40:
        errors.append(f"Commercial activation truth is incomplete: {required}")
for required in ["ContractorFinancialStatus", "resultPublished"]:
    if required not in contractor_v40 + api_models_source:
        errors.append(f"Contractor financial/publication separation is incomplete: {required}")


# v41 resident resolution, resource and activation truth.
v53_source = (MIGRATIONS / "V53__resident_issue_resolution_and_repeat_truth.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V53__resident_issue_resolution_and_repeat_truth.sql").exists() else ""
resident_lifecycle_v41 = (ROOT / "backend/src/main/java/com/snowops/service/ResidentIssueLifecycleService.java").read_text(encoding="utf-8", errors="ignore")
resident_service_v41 = (ROOT / "backend/src/main/java/com/snowops/service/ResidentIssueService.java").read_text(encoding="utf-8", errors="ignore")
creation_v41 = (ROOT / "backend/src/main/java/com/snowops/service/WorkSessionCreationService.java").read_text(encoding="utf-8", errors="ignore")
activation_v41 = (ROOT / "backend/src/main/java/com/snowops/service/ActivationService.java").read_text(encoding="utf-8", errors="ignore")
for required in ["public_resolution_comment", "publication_review_required", "public_description = description", "public_photo_visible = false"]:
    if required not in v53_source:
        errors.append(f"V53 resident privacy migration is incomplete: {required}")
for required in ["issue.getType() == ResidentIssueType.NOT_CLEANED", "manualConfirmationMessage", "issue.setRepeatSession(null)"]:
    if required not in resident_lifecycle_v41:
        errors.append(f"Resident repeat result truth is incomplete: {required}")
for required in ["RESIDENT_ISSUE_VEHICLE_CONTRACTOR_MISMATCH", "publicResolutionComment", "publicationReviewRequired"]:
    if required not in resident_service_v41 + resident_issue_source:
        errors.append(f"Resident issue v41 governance is incomplete: {required}")
for required in ["explicitNonBillableTest", "TEST-выезд может быть неоплачиваемым"]:
    if required not in creation_v41:
        errors.append(f"Non-billable TEST tariff boundary is incomplete: {required}")
if "ACTIVATION_SEASON_ALREADY_ACTIVE" not in activation_v41:
    errors.append("An active paid season must not restart the first-snowfall campaign")


# v42 final settlement source freeze before the pre-MVP execution gate.
v54_source = (MIGRATIONS / "V54__pre_mvp_resident_truth_freeze.sql").read_text(encoding="utf-8", errors="ignore") if (MIGRATIONS / "V54__pre_mvp_resident_truth_freeze.sql").exists() else ""
repeat_billing_v42 = (ROOT / "backend/src/main/java/com/snowops/service/ResidentRepeatRunBillingService.java").read_text(encoding="utf-8", errors="ignore")
repeat_service_v42 = (ROOT / "backend/src/main/java/com/snowops/service/ResidentRepeatRunService.java").read_text(encoding="utf-8", errors="ignore")
resident_frontend_v42 = (ROOT / "frontend/src/pages/ResidentIssuesPage.tsx").read_text(encoding="utf-8", errors="ignore")
activation_repository_v42 = (ROOT / "backend/src/main/java/com/snowops/data/ActivationRepository.java").read_text(encoding="utf-8", errors="ignore")
for required in ["ux_activation_campaign_season_active_per_settlement", "publication_review_required"]:
    if required not in v54_source + v53_source:
        errors.append(f"V42 freeze migration boundary is incomplete: {required}")
for required in ["ResidentRepeatRunPreview", "tariffFingerprint", "ACTIVE_CONTRACTOR_RATE", "forceExplicitTariff"]:
    if required not in repeat_billing_v42 + repeat_service_v42 + api_models_source + creation_v41:
        errors.append(f"V42 repeat-run financial preview is incomplete: {required}")
for required in ["ResidentIssueType.NOT_CLEANED", "manualConfirmationMessage"]:
    if required not in resident_lifecycle_v41:
        errors.append(f"V42 issue-type resolution policy is incomplete: {required}")
for required in ["publication-review", "publicationReviewRequired", "Повторно проверить публикацию"]:
    if required not in resident_service_v41 + resident_issue_source + resident_frontend_v42:
        errors.append(f"V42 recoverable publication review is incomplete: {required}")
for required in ["seasonActiveExists", "ACTIVATION_SEASON_ALREADY_ACTIVE"]:
    if required not in activation_repository_v42 + activation_v41:
        errors.append(f"V42 active-season restart guard is incomplete: {required}")


if errors:
    print("Static repository contracts failed:")
    for error in errors:
        print(f" - {error}")
    sys.exit(1)

print(f"Static contracts passed: {len(migration_files)} migrations, {len(list(MODELS.glob('*.java')))} models")
