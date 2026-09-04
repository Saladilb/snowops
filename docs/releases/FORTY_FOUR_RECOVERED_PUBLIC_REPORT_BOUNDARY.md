# SnowOps v44-recovered — public report boundary recovery

The original v43/v44 source handoff was deleted from the temporary workspace. This release reconstructs the last explicitly documented v44 behavior from the canonical v42 source and Codex recovery handoff.

## Restored defect fix

Previously every TEST publication generated Telegram public/share actions even though public access accepted only REAL sessions and the activation campaign first TEST session. Unrelated TEST links therefore opened an unavailable public page.

Recovered behavior:

- REAL session: backend may issue a session public URL and Telegram public/share actions.
- Activation first TEST session: backend may issue the same public/share flow.
- Unrelated TEST session: backend stores the report but sets no session `publicUrl`; notification contains only the authenticated administrative result action.
- `PublicViewService` and publication generation use one `PublicReportAccessPolicy`.
- Frontend never fabricates `/p/{slug}/session/{id}` for a result; session sharing/buttons require a backend-issued `Report.publicUrl`.

## Recovery boundary

This is not the deleted byte-identical original v44. The historical original commit/hash are recorded only for provenance. Full execution evidence must be regenerated before this reconstructed tree is called runtime-verified.
