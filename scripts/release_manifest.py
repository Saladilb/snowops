#!/usr/bin/env python3
"""Validate immutable production release inputs and emit a machine-readable manifest."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

IMAGE_KEYS = (
    "SNOWOPS_BACKEND_IMAGE",
    "SNOWOPS_FRONTEND_IMAGE",
    "SNOWOPS_POSTGIS_IMAGE",
    "SNOWOPS_REDIS_IMAGE",
    "SNOWOPS_NGINX_IMAGE",
    "SNOWOPS_CERTBOT_IMAGE",
)
SECRET_KEYS = (
    "SNOWOPS_DRIVER_TOKEN_SECRET",
    "SNOWOPS_REPORT_HMAC_SECRET",
    "SNOWOPS_TELEMETRY_HMAC_SECRET",
    "SNOWOPS_IDEMPOTENCY_ENCRYPTION_SECRET",
    "SNOWOPS_SENSITIVE_DATA_ENCRYPTION_SECRET",
)
DIGEST_REF = re.compile(r"^[^\s@]+@sha256:[0-9a-fA-F]{64}$")
HEX_64 = re.compile(r"^[0-9a-fA-F]{64}$")
FULL_COMMIT = re.compile(r"^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$")
DEFAULT_RUNTIME_FILES = (
    "docker-compose.prod.yml",
    "docker-compose.observability.yml",
    "docker-compose.alerting.yml",
    "deploy/nginx/default.conf.template",
    "scripts/assert-migration-invariants.sql",
    "scripts/restore-rehearsal.sh",
)


def read_env(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise ValueError(f"{path}:{number}: expected KEY=VALUE")
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def validate(values: dict[str, str], version_file: Path, allow_mutable: bool,
             source_archive: Path | None) -> list[str]:
    errors: list[str] = []
    expected_version = version_file.read_text(encoding="utf-8").strip()
    if values.get("SNOWOPS_RELEASE_VERSION") != expected_version:
        errors.append(f"SNOWOPS_RELEASE_VERSION must equal VERSION ({expected_version})")
    if not FULL_COMMIT.fullmatch(values.get("SNOWOPS_RELEASE_COMMIT", "")):
        errors.append("SNOWOPS_RELEASE_COMMIT must be a full 40 or 64 character hexadecimal commit id")
    configured_source_sha = values.get("SNOWOPS_SOURCE_ZIP_SHA256", "")
    if not HEX_64.fullmatch(configured_source_sha):
        errors.append("SNOWOPS_SOURCE_ZIP_SHA256 must be a 64 character SHA-256")
    elif source_archive is not None:
        if not source_archive.is_file():
            errors.append(f"source archive does not exist: {source_archive}")
        elif file_sha256(source_archive).lower() != configured_source_sha.lower():
            errors.append("SNOWOPS_SOURCE_ZIP_SHA256 does not match the supplied source archive")
    for key in IMAGE_KEYS:
        value = values.get(key, "")
        if not value:
            errors.append(f"{key} is required")
        elif not allow_mutable and not DIGEST_REF.fullmatch(value):
            errors.append(f"{key} must use repository@sha256:<64 hex>, got {value!r}")
    secret_values: list[str] = []
    for key in SECRET_KEYS:
        value = values.get(key, "")
        if len(value) < 48 or "change-me" in value or "replace-with" in value or "local-" in value:
            errors.append(f"{key} must contain an independent production secret of at least 48 characters")
        secret_values.append(value)
    if all(secret_values) and len(set(secret_values)) != len(secret_values):
        errors.append("SnowOps production secrets must be independent")
    if values.get("SNOWOPS_NOTIFICATION_LEGACY_FALLBACK_ENABLED", "false").lower() not in {"false", "0", "no"}:
        errors.append("SNOWOPS_NOTIFICATION_LEGACY_FALLBACK_ENABLED must be false in production")
    for key in ("SNOWOPS_ADMIN_PASSWORD_FILE", "SNOWOPS_METRICS_TOKEN_FILE"):
        value = values.get(key, "")
        if not value:
            errors.append(f"{key} is required")
        elif not Path(value).is_file():
            errors.append(f"{key} does not point to a readable file: {value}")
    failure_mode = values.get("SNOWOPS_RATE_LIMIT_REDIS_FAILURE_MODE", "TIERED_FAIL_SECURE").upper()
    if failure_mode not in {"TIERED_FAIL_SECURE", "FAIL_CLOSED"}:
        errors.append("SNOWOPS_RATE_LIMIT_REDIS_FAILURE_MODE must be TIERED_FAIL_SECURE or FAIL_CLOSED in production")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--env-file", default=".env.prod")
    parser.add_argument("--version-file", default="VERSION")
    parser.add_argument("--compose-file", default="docker-compose.prod.yml")
    parser.add_argument("--source-archive", help="actual release ZIP whose SHA-256 must match the environment")
    parser.add_argument("--runtime-file", action="append", default=[], help="additional runtime file to hash")
    parser.add_argument("--output", default="deploy/release-manifest.json")
    parser.add_argument("--allow-mutable-images", action="store_true", help="CI-only: image IDs are verified separately")
    args = parser.parse_args()

    env_path = Path(args.env_file)
    version_path = Path(args.version_file)
    compose_path = Path(args.compose_file)
    source_archive = Path(args.source_archive) if args.source_archive else None
    if not env_path.is_file() or not version_path.is_file() or not compose_path.is_file():
        print("release preflight: required input file is missing", file=sys.stderr)
        return 2

    compose = compose_path.read_text(encoding="utf-8")
    errors: list[str] = []
    if re.search(r"(?m)^\s+build\s*:", compose):
        errors.append(f"{compose_path} contains build: production must never rebuild source")
    if re.search(r"SNOWOPS_(?:BACKEND|FRONTEND)_IMAGE:-", compose):
        errors.append(f"{compose_path} contains mutable fallback application images")

    runtime_paths = [Path(value) for value in dict.fromkeys((*DEFAULT_RUNTIME_FILES, *args.runtime_file))]
    missing_runtime = [str(path) for path in runtime_paths if not path.is_file()]
    errors.extend(f"runtime file is missing: {path}" for path in missing_runtime)

    try:
        values = read_env(env_path)
        errors.extend(validate(values, version_path, args.allow_mutable_images, source_archive))
    except ValueError as error:
        errors.append(str(error))
        values = {}

    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1

    manifest = {
        "schemaVersion": 2,
        "product": "SnowOps",
        "releaseVersion": values["SNOWOPS_RELEASE_VERSION"],
        "sourceCommit": values["SNOWOPS_RELEASE_COMMIT"].lower(),
        "sourceZipSha256": values["SNOWOPS_SOURCE_ZIP_SHA256"].lower(),
        "sourceArchive": source_archive.name if source_archive else None,
        "runtimeFiles": {str(path): file_sha256(path) for path in runtime_paths},
        "images": {key.removeprefix("SNOWOPS_").removesuffix("_IMAGE").lower(): values[key] for key in IMAGE_KEYS},
        "rateLimitRedisFailureMode": values.get("SNOWOPS_RATE_LIMIT_REDIS_FAILURE_MODE", "TIERED_FAIL_SECURE").upper(),
        "generatedAt": datetime.now(timezone.utc).isoformat(),
    }
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(manifest, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    digest_path = output.with_suffix(output.suffix + ".sha256")
    digest_path.write_text(f"{file_sha256(output)}  {output.name}\n", encoding="utf-8")
    print(f"release preflight PASS: {output} ({digest_path})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
