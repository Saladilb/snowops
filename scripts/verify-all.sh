#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"
python scripts/static_contracts.py
(
  cd frontend
  npm run test:runtime-assets
  npm run test:permissions
  npm run test:driver-queue
  test -f package-lock.json || { echo "frontend/package-lock.json is required" >&2; exit 1; }
  npm ci --no-audit --no-fund
  npm run lint
  npm run build
  if [[ -n ${SNOWOPS_E2E_BASE_URL:-} ]]; then npm run test:e2e; fi
)
(
  cd backend
  ./mvnw -B verify
)
