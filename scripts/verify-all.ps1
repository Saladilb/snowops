$ErrorActionPreference = 'Stop'
$Root = Resolve-Path (Join-Path $PSScriptRoot '..')
Push-Location $Root
try {
  python scripts/static_contracts.py
  Push-Location frontend
  try {
    npm run test:runtime-assets
    npm run test:permissions
    npm run test:driver-queue
    if (-not (Test-Path package-lock.json)) { throw "frontend/package-lock.json is required" }
    npm ci --no-audit --no-fund
    npm run lint
    npm run build
    if ($env:SNOWOPS_E2E_BASE_URL) { npm run test:e2e }
  } finally { Pop-Location }
  Push-Location backend
  try { .\mvnw.cmd -B verify } finally { Pop-Location }
} finally { Pop-Location }
