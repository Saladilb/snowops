# Sixth audit and pilot hardening

This pass focuses on the remaining pilot blockers rather than cosmetic changes.

## Fixed / added

### 1. Driver consent before GPS work starts
Driver start is now blocked until the driver explicitly accepts the working geolocation notice.

Stored on the work session:
- `driver_consent_accepted_at`
- `driver_consent_name`
- `driver_consent_text_version`
- `driver_consent_remote_addr`

The consent text is shown on the driver page and captured through `/api/driver/session/{token}/consent` before `/start` is allowed. This is not a replacement for a lawyer-reviewed contract, but it prevents the MVP from silently tracking a driver without an explicit acknowledgement.

### 2. Quality warnings on work sessions
Admin session details now include `qualityWarnings` generated from GPS/coverage/cost facts:
- no GPS at all;
- disputed or partially covered segments;
- manual overrides;
- excluded pauses;
- suspiciously low active movement relative to total time.

The frontend displays these warnings before the operator reviews/publishes the report. The goal is to stop bad reports from being published as if they were clean evidence.

### 3. Production safety guard
Added `ProductionSafetyVerifier` and `application-prod.yml`.

When the `prod` profile is active, the backend refuses to start with:
- demo admin password;
- weak/default driver token secret;
- localhost frontend origin;
- driver links longer than 48 hours.

This protects against the common pilot mistake of deploying a demo build as production.

### 4. QA and smoke scripts updated
The smoke and hard-QA scripts now include the driver consent step before starting a driver session.

## Still not fully solved

- Full multi-user/RBAC with per-organization/per-settlement access is still not implemented. Current auth remains suitable for a controlled pilot, not for many independent customers in one shared production instance.
- Open weather API integration is still not implemented. Weather events remain manual.
- npm lock generation still needs to be done locally because dependency resolution timed out in this environment.
- Maven/Docker execution was not available in this environment, so local test runs remain mandatory.

## Required local checks

```powershell
cd backend
mvn test
```

```powershell
cd frontend
npm install
npm run build
```

```powershell
docker compose up --build
```

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ./scripts/smoke.ps1 -BaseUrl http://localhost:8080
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ./scripts/qa.ps1 -BaseUrl http://localhost:8080
```
