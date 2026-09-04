#!/usr/bin/env bash
set -euo pipefail
[[ $# -eq 1 ]] || { echo "Usage: $0 /path/to/verified-bundle" >&2; exit 2; }
BUNDLE=$(realpath "$1")
[[ -f "$BUNDLE/SHA256SUMS" ]] || { echo "Not a verified SnowOps bundle: $BUNDLE" >&2; exit 1; }
URI=${SNOWOPS_BACKUP_S3_URI:-}
REQUIRED=${SNOWOPS_REQUIRE_OFFSITE_BACKUP:-false}
if [[ -z "$URI" ]]; then
  [[ "$REQUIRED" == true ]] && { echo "SNOWOPS_BACKUP_S3_URI is required." >&2; exit 1; }
  echo "Off-site backup is not configured; local verified bundle retained."
  exit 0
fi
[[ "$URI" =~ ^s3://[^/]+(/.*)?$ ]] || { echo "SNOWOPS_BACKUP_S3_URI must be s3://bucket/prefix" >&2; exit 1; }
DEST="${URI%/}/$(basename "$BUNDLE")"
AWS_ARGS=()
[[ -n ${SNOWOPS_BACKUP_S3_ENDPOINT:-} ]] && AWS_ARGS+=(--endpoint-url "$SNOWOPS_BACKUP_S3_ENDPOINT")
SSE_ARGS=(--sse AES256)
if [[ -n ${SNOWOPS_BACKUP_KMS_KEY_ID:-} ]]; then
  SSE_ARGS=(--sse aws:kms --sse-kms-key-id "$SNOWOPS_BACKUP_KMS_KEY_ID")
fi
run_aws() {
  if command -v aws >/dev/null 2>&1; then aws "${AWS_ARGS[@]}" "$@"; return; fi
  command -v docker >/dev/null 2>&1 || { echo "Install AWS CLI or Docker for off-site backup." >&2; return 127; }
  DOCKER_ENV=()
  for name in AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_DEFAULT_REGION AWS_REGION; do
    [[ -n ${!name:-} ]] && DOCKER_ENV+=(--env "$name")
  done
  docker run --rm -i "${DOCKER_ENV[@]}" -v "$BUNDLE:/bundle:ro" \
    "${AWS_CLI_IMAGE:-amazon/aws-cli:2.24.12}" "${AWS_ARGS[@]}" "$@"
}
if command -v aws >/dev/null 2>&1; then
  run_aws s3 cp "$BUNDLE" "$DEST" --recursive --only-show-errors "${SSE_ARGS[@]}"
else
  # Container sees the bundle under /bundle.
  run_aws s3 cp /bundle "$DEST" --recursive --only-show-errors "${SSE_ARGS[@]}"
fi
remote_manifest=$(run_aws s3 cp "$DEST/SHA256SUMS" - --only-show-errors)
local_manifest=$(cat "$BUNDLE/SHA256SUMS")
[[ "$remote_manifest" == "$local_manifest" ]] || { echo "Remote SHA256SUMS differs from the local verified manifest." >&2; exit 1; }
while read -r expected name; do
  [[ "$expected" =~ ^[0-9a-f]{64}$ && "$name" =~ ^(database\.dump|media\.tar\.gz|manifest\.env)$ ]] || {
    echo "Unsafe checksum manifest entry: $expected $name" >&2; exit 1;
  }
  actual=$(run_aws s3 cp "$DEST/$name" - --only-show-errors | sha256sum | awk '{print $1}')
  [[ "$actual" == "$expected" ]] || { echo "Remote checksum mismatch for $name" >&2; exit 1; }
done < "$BUNDLE/SHA256SUMS"
printf 'Verified off-site copy uploaded and read back: %s\n' "$DEST"
