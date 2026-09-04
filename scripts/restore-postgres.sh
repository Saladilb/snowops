#!/usr/bin/env bash
set -euo pipefail
echo "Deprecated wrapper: restore now requires a complete SnowOps backup bundle." >&2
exec "$(dirname "$0")/restore-snowops.sh" "$@"
