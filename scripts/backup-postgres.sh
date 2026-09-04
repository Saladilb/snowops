#!/usr/bin/env bash
set -euo pipefail
echo "Deprecated wrapper: creating the complete SnowOps backup bundle." >&2
exec "$(dirname "$0")/backup-snowops.sh" "$@"
