\set ON_ERROR_STOP on

DO $$
DECLARE latest_version integer;
BEGIN
    SELECT max(version::integer) INTO latest_version
    FROM flyway_schema_history
    WHERE success;
    IF latest_version <> 48 THEN
        RAISE EXCEPTION 'Expected Flyway version 48, got %', latest_version;
    END IF;

    IF EXISTS (
        SELECT 1 FROM work_operations o
        JOIN weather_events e ON e.id=o.weather_event_id
        WHERE e.settlement_id<>o.settlement_id
    ) THEN RAISE EXCEPTION 'Operation/weather settlement invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM work_sessions w
        JOIN work_operations o ON o.id=w.operation_id
        WHERE w.settlement_id<>o.settlement_id
           OR w.weather_event_id IS DISTINCT FROM o.weather_event_id
    ) THEN RAISE EXCEPTION 'Session/operation aggregate invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM work_operations o
        LEFT JOIN season_budgets b ON b.id = o.season_budget_id
        WHERE o.season_budget_id IS NULL OR b.id IS NULL OR b.settlement_id <> o.settlement_id
    ) THEN RAISE EXCEPTION 'Mandatory operation/season invariant failed'; END IF;

    IF EXISTS (
        SELECT 1
        FROM season_budgets left_budget
        JOIN season_budgets right_budget
          ON right_budget.settlement_id = left_budget.settlement_id
         AND right_budget.id > left_budget.id
         AND daterange(right_budget.season_start, right_budget.season_end, '[]')
             && daterange(left_budget.season_start, left_budget.season_end, '[]')
    ) THEN RAISE EXCEPTION 'Season periods overlap'; END IF;

    IF EXISTS (
        SELECT settlement_id
        FROM season_budgets
        WHERE status = 'ACTIVE'
        GROUP BY settlement_id
        HAVING count(*) > 1
    ) THEN RAISE EXCEPTION 'More than one active season exists for a settlement'; END IF;

    IF EXISTS (
        SELECT 1 FROM season_budgets
        WHERE (status = 'DRAFT' AND (activated_at IS NOT NULL OR activated_by IS NOT NULL OR closed_at IS NOT NULL OR closed_by IS NOT NULL))
           OR (status = 'ACTIVE' AND (activated_at IS NULL OR activated_by IS NULL OR closed_at IS NOT NULL OR closed_by IS NOT NULL))
           OR (status = 'CLOSED' AND (
                activated_at IS NULL OR activated_by IS NULL OR closed_at IS NULL OR closed_by IS NULL
                OR close_snapshot_at IS NULL OR close_snapshot_source IS NULL
                OR close_published_sessions IS NULL OR close_completed_operations IS NULL
                OR close_total_billable_minutes IS NULL OR close_total_calculated_amount_kopecks IS NULL
                OR close_total_approved_amount_kopecks IS NULL OR close_total_material_amount_kopecks IS NULL
                OR close_total_operation_spend_kopecks IS NULL OR close_priority_coverage_percent IS NULL
                OR close_residential_coverage_percent IS NULL OR close_incident_count IS NULL
           ))
    ) THEN RAISE EXCEPTION 'Season lifecycle/snapshot invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM reports r
        WHERE r.status='PUBLISHED'
          AND (r.published_at IS NULL OR r.snapshot_json IS NULL OR r.snapshot_sha256 IS NULL)
    ) THEN RAISE EXCEPTION 'Published report snapshot invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM recovery_packages
        WHERE payload_sha256 !~ '^[0-9a-f]{64}$'
           OR payload_size_bytes <= 0
           OR gps_points_count < 0
           OR media_items_count < 0
           OR content_expires_at IS NULL
           OR provenance NOT IN ('DRIVER_SESSION_SIGNED','UNVERIFIED_IMPORT')
           OR (provenance = 'DRIVER_SESSION_SIGNED' AND payload_hmac_sha256 !~ '^[0-9a-f]{64}$')
           OR (status = 'QUARANTINED' AND (decided_at IS NOT NULL OR decided_by IS NOT NULL))
           OR (status <> 'QUARANTINED' AND (decided_at IS NULL OR decided_by IS NULL OR decision_reason IS NULL))
           OR (purged_at IS NULL AND payload_ciphertext IS NULL AND storage_object_id IS NULL)
           OR (purged_at IS NOT NULL AND (payload_ciphertext IS NOT NULL OR storage_object_id IS NOT NULL OR storage_key IS NOT NULL))
    ) THEN RAISE EXCEPTION 'Recovery storage/provenance/decision invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM recovery_packages p
        JOIN work_sessions source ON source.id = p.work_session_id
        LEFT JOIN work_sessions corrective ON corrective.id = p.corrective_session_id
        WHERE source.settlement_id <> p.settlement_id
           OR (corrective.id IS NOT NULL AND (
                corrective.settlement_id <> p.settlement_id
                OR corrective.operation_id <> source.operation_id
                OR corrective.corrective_parent_session_id IS DISTINCT FROM source.id
           ))
    ) THEN RAISE EXCEPTION 'Recovery package session scope invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM settlement_notification_targets
        WHERE destination_ciphertext IS NULL OR btrim(destination_ciphertext) = ''
           OR destination_mask IS NULL OR btrim(destination_mask) = ''
           OR destination_fingerprint !~ '^[0-9a-f]{64}$'
           OR event_categories IS NULL OR btrim(event_categories) = ''
           OR (channel = 'WEBHOOK' AND (secret_ciphertext IS NULL OR btrim(secret_ciphertext) = ''))
    ) THEN RAISE EXCEPTION 'Notification target encryption/HMAC invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM notification_outbox
        WHERE status IN ('PENDING','RETRY','SENDING')
          AND (target_id IS NULL OR destination_ciphertext IS NULL OR btrim(destination_ciphertext) = '')
    ) THEN RAISE EXCEPTION 'Pending notification delivery is not target-bound/encrypted'; END IF;

    IF EXISTS (
        SELECT 1 FROM notification_outbox
        WHERE target_id IS NULL AND destination <> 'legacy-redacted'
    ) THEN RAISE EXCEPTION 'Legacy notification destination was not redacted'; END IF;

    IF EXISTS (
        SELECT 1 FROM season_adjustments adjustment
        JOIN season_budgets budget ON budget.id = adjustment.season_budget_id
        WHERE budget.status <> 'CLOSED' OR budget.close_snapshot_at IS NULL
           OR adjustment.amount_kopecks = 0
           OR (adjustment.reverses_adjustment_id IS NOT NULL AND NOT EXISTS (
               SELECT 1 FROM season_adjustments original
               WHERE original.id = adjustment.reverses_adjustment_id
                 AND original.season_budget_id = adjustment.season_budget_id
                 AND original.category = adjustment.category
                 AND original.amount_kopecks = -adjustment.amount_kopecks
           ))
    ) THEN RAISE EXCEPTION 'Closed-season adjustment invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM notification_outbox
        WHERE status = 'SENDING' AND send_started_at IS NULL
           OR status <> 'SENDING' AND send_started_at IS NOT NULL
    ) THEN RAISE EXCEPTION 'Notification sending lifecycle invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM recovery_packages
        WHERE content_revision < 1
           OR (restored_at IS NULL) <> (restored_by IS NULL)
           OR (purged_at IS NULL AND storage_object_id IS NULL AND payload_ciphertext IS NULL)
    ) THEN RAISE EXCEPTION 'Recovery content revision invariant failed'; END IF;

    IF EXISTS (
        SELECT 1 FROM season_aggregates
        WHERE total_material_amount_kopecks < 0
           OR total_operation_spend_kopecks < 0
           OR total_operation_spend_kopecks <> total_approved_amount_kopecks + total_material_amount_kopecks
    ) THEN RAISE EXCEPTION 'Season aggregate spend invariant failed'; END IF;
END $$;

SELECT 'MIGRATION_INVARIANTS_PASS' AS status;
