# SnowOps v42 — Pre-MVP Static Freeze

v42 closes the final confirmed non-city P1 package before runtime verification.

## Resident issue truth

- `NOT_CLEANED` can auto-resolve only from a final `COVERED` result.
- Every other issue type requires manual confirmation appropriate to the problem.
- Public and internal comments remain separate.
- Legacy V52 publication cleanup is selective and recoverable through a dedicated publication-review workflow, including closed issues.

## Repeat-run financial truth

- A repeat run cannot be created before a financial preview is generated and explicitly confirmed.
- The preview is fingerprinted over the issue version, selected resources, tariff source and full applied tariff.
- Active contractor rates, inherited relevant-session terms, contractor defaults, manual terms and non-billable TEST runs are identified explicitly.
- Session creation forces the exact previewed tariff rather than re-resolving a possibly changed active rate.
- Paid-season objects default repeat runs to `REAL`, even if the relevant historical context came from a pilot TEST session.

## Activation truth

- Restart protection checks every campaign for `SEASON_ACTIVE`, not only the latest row.
- V54 adds a unique partial index for one active paid-season campaign per settlement.

## Migration boundary

V53 was amended before SnowOps entered its first runtime gate because the project policy explicitly prohibited applying migrations in v41. Therefore the supported verification paths are a clean install and an upgrade from V52 using the v42 source set. If an ad-hoc environment nevertheless applied the original v41 V53, its Flyway checksum and publication data must be handled explicitly during the runtime gate; transparent compatibility is not claimed.

## Scope

No city telemetry, dispatching, municipal hierarchy or new large product surface was added. v42 is the source freeze before the pre-MVP execution gate.
