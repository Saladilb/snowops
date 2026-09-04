-- v22: enforce financial/input bounds and concurrency-safe non-overlapping periods.
-- Fail closed on legacy rows that cannot satisfy the new runtime contracts.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM contractors WHERE min_billable_minutes NOT BETWEEN 0 AND 10080) THEN
        RAISE EXCEPTION 'V37 cannot bound contractor min_billable_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM work_sessions WHERE min_billable_minutes NOT BETWEEN 0 AND 10080) THEN
        RAISE EXCEPTION 'V37 cannot bound work-session min_billable_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM cost_calculations WHERE min_billable_minutes NOT BETWEEN 0 AND 10080) THEN
        RAISE EXCEPTION 'V37 cannot bound cost min_billable_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM work_sessions WHERE rounding_minutes NOT BETWEEN 0 AND 1440) THEN
        RAISE EXCEPTION 'V37 cannot bound work-session rounding_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM cost_calculations WHERE rounding_minutes NOT BETWEEN 0 AND 1440) THEN
        RAISE EXCEPTION 'V37 cannot bound cost rounding_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM contractor_rates WHERE min_billable_minutes NOT BETWEEN 0 AND 10080) THEN
        RAISE EXCEPTION 'V37 cannot bound contractor-rate min_billable_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM contractor_rates WHERE rounding_minutes NOT BETWEEN 0 AND 1440) THEN
        RAISE EXCEPTION 'V37 cannot bound contractor-rate rounding_minutes: out-of-range rows exist';
    END IF;
    IF EXISTS (SELECT 1 FROM work_operations WHERE response_sla_minutes IS NOT NULL AND response_sla_minutes NOT BETWEEN 0 AND 10080) THEN
        RAISE EXCEPTION 'V37 cannot bound operation response SLA: out-of-range rows exist';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM contractor_rates left_rate
        JOIN contractor_rates right_rate
          ON left_rate.id < right_rate.id
         AND left_rate.active AND right_rate.active
         AND left_rate.contractor_id = right_rate.contractor_id
         AND COALESCE(left_rate.settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)
             = COALESCE(right_rate.settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)
         AND tstzrange(left_rate.valid_from, COALESCE(left_rate.valid_to, 'infinity'::timestamptz), '[)')
             && tstzrange(right_rate.valid_from, COALESCE(right_rate.valid_to, 'infinity'::timestamptz), '[)')
    ) THEN
        RAISE EXCEPTION 'V37 cannot enforce contractor-rate periods: overlapping active rows exist';
    END IF;
    IF EXISTS (
        SELECT 1
        FROM season_budgets left_budget
        JOIN season_budgets right_budget
          ON left_budget.id < right_budget.id
         AND left_budget.settlement_id = right_budget.settlement_id
         AND daterange(left_budget.season_start, left_budget.season_end, '[]')
             && daterange(right_budget.season_start, right_budget.season_end, '[]')
    ) THEN
        RAISE EXCEPTION 'V37 cannot enforce season-budget periods: overlapping rows exist';
    END IF;
END;
$$;

ALTER TABLE contractors DROP CONSTRAINT IF EXISTS chk_contractors_min_billable_minutes;
ALTER TABLE contractors ADD CONSTRAINT chk_contractors_min_billable_minutes
    CHECK (min_billable_minutes BETWEEN 0 AND 10080);

ALTER TABLE work_sessions DROP CONSTRAINT IF EXISTS chk_work_sessions_min_billable_minutes;
ALTER TABLE work_sessions ADD CONSTRAINT chk_work_sessions_min_billable_minutes
    CHECK (min_billable_minutes BETWEEN 0 AND 10080);
ALTER TABLE work_sessions DROP CONSTRAINT IF EXISTS chk_work_sessions_rounding_minutes;
ALTER TABLE work_sessions ADD CONSTRAINT chk_work_sessions_rounding_minutes
    CHECK (rounding_minutes BETWEEN 0 AND 1440);

ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS chk_cost_min_billable_minutes;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_min_billable_minutes
    CHECK (min_billable_minutes BETWEEN 0 AND 10080);
ALTER TABLE cost_calculations DROP CONSTRAINT IF EXISTS chk_cost_calculations_rounding_minutes;
ALTER TABLE cost_calculations ADD CONSTRAINT chk_cost_calculations_rounding_minutes
    CHECK (rounding_minutes BETWEEN 0 AND 1440);

ALTER TABLE contractor_rates DROP CONSTRAINT IF EXISTS chk_contractor_rate_values;
ALTER TABLE contractor_rates ADD CONSTRAINT chk_contractor_rate_values CHECK (
    hourly_rate_kopecks >= 0 AND fixed_fee_kopecks >= 0
    AND min_billable_minutes BETWEEN 0 AND 10080
    AND rounding_minutes BETWEEN 0 AND 1440
    AND night_rate_multiplier_bps BETWEEN 1000 AND 100000
);

ALTER TABLE work_operations DROP CONSTRAINT IF EXISTS chk_work_operation_sla;
ALTER TABLE work_operations ADD CONSTRAINT chk_work_operation_sla
    CHECK (response_sla_minutes IS NULL OR response_sla_minutes BETWEEN 0 AND 10080);

CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE contractor_rates DROP CONSTRAINT IF EXISTS ex_contractor_rates_active_period;
ALTER TABLE contractor_rates ADD CONSTRAINT ex_contractor_rates_active_period
    EXCLUDE USING gist (
        contractor_id WITH =,
        (COALESCE(settlement_id, '00000000-0000-0000-0000-000000000000'::uuid)) WITH =,
        (tstzrange(valid_from, COALESCE(valid_to, 'infinity'::timestamptz), '[)')) WITH &&
    ) WHERE (active);

ALTER TABLE season_budgets DROP CONSTRAINT IF EXISTS ex_season_budgets_period;
ALTER TABLE season_budgets ADD CONSTRAINT ex_season_budgets_period
    EXCLUDE USING gist (
        settlement_id WITH =,
        (daterange(season_start, season_end, '[]')) WITH &&
    );

-- The exclusion constraint supersedes the older advisory-lock trigger from V28.
DROP TRIGGER IF EXISTS trg_season_budget_no_overlap ON season_budgets;
DROP FUNCTION IF EXISTS prevent_season_budget_overlap();
