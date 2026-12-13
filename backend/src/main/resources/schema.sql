CREATE TABLE IF NOT EXISTS wards (
    ward_id UUID PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    time_zone VARCHAR(100) NOT NULL
);

-- Hospital chosen when the ward was created (A4): official-list id plus the name/address shown at that time.
-- Null for wards created before hospital selection existed. The demo-only bootstrap_state table of older
-- databases is no longer used and is left untouched.
ALTER TABLE wards ADD COLUMN IF NOT EXISTS hospital_source VARCHAR(20);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS hospital_external_id VARCHAR(255);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS hospital_name VARCHAR(200);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS hospital_address VARCHAR(500);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS created_by VARCHAR(255);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS created_at VARCHAR(40);
-- A7: formerly the ward demo mode that made unlinked staff rosterable. Unlinked active staff are now always
-- rosterable, so the column is no longer read or written; it stays so older databases need no migration.
ALTER TABLE wards ADD COLUMN IF NOT EXISTS demo_mode BOOLEAN DEFAULT FALSE NOT NULL;
ALTER TABLE wards ADD COLUMN IF NOT EXISTS max_consecutive_work_days INT DEFAULT 5 NOT NULL
    CHECK (max_consecutive_work_days BETWEEN 1 AND 31);
-- A12 (decision 15): per-nurse monthly preferred-day-off limit and the day of the previous month that closes requests.
ALTER TABLE wards ADD COLUMN IF NOT EXISTS max_off_requests_per_month INT DEFAULT 4 NOT NULL
    CHECK (max_off_requests_per_month BETWEEN 0 AND 31);
ALTER TABLE wards ADD COLUMN IF NOT EXISTS off_request_deadline_day INT DEFAULT 15 NOT NULL
    CHECK (off_request_deadline_day BETWEEN 1 AND 28);
CREATE INDEX IF NOT EXISTS ix_wards_created_by ON wards(created_by);

CREATE TABLE IF NOT EXISTS ward_memberships (
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    subject VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('WARD_ADMIN', 'WARD_MEMBER')),
    can_view_ward_calendar BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (ward_id, subject, role)
);
-- A6: a deactivated member keeps the row (history, reactivation) but every access check ignores it.
ALTER TABLE ward_memberships ADD COLUMN IF NOT EXISTS active BOOLEAN DEFAULT TRUE NOT NULL;

CREATE TABLE IF NOT EXISTS nurses (
    nurse_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    subject VARCHAR(255),
    display_name VARCHAR(100) NOT NULL,
    qualifications VARCHAR(2000) NOT NULL DEFAULT '[]',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (ward_id, subject)
);

CREATE TABLE IF NOT EXISTS shift_types (
    shift_type_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    code VARCHAR(32) NOT NULL,
    display_name VARCHAR(64) NOT NULL,
    kind VARCHAR(10) NOT NULL CHECK (kind IN ('DAY', 'EVENING', 'NIGHT', 'OTHER')),
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    spans_midnight BOOLEAN NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (ward_id, code)
);

CREATE TABLE IF NOT EXISTS rosters (
    roster_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    roster_month VARCHAR(7) NOT NULL,
    status VARCHAR(10) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED')),
    active BOOLEAN NOT NULL DEFAULT FALSE,
    revision INT NOT NULL CHECK (revision >= 1),
    published_at VARCHAR(40),
    confirmed_by VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS ix_rosters_ward_month ON rosters(ward_id, roster_month);

CREATE TABLE IF NOT EXISTS roster_rest_days (
    roster_id UUID NOT NULL REFERENCES rosters(roster_id) ON DELETE CASCADE,
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    rest_date DATE NOT NULL,
    kind VARCHAR(3) NOT NULL CHECK (kind IN ('OF','SOF')),
    PRIMARY KEY (roster_id, nurse_id, rest_date)
);
-- A19b: an SOF that automatic placement suggested because the admin had entered none that month.
ALTER TABLE roster_rest_days ADD COLUMN IF NOT EXISTS suggested BOOLEAN DEFAULT FALSE NOT NULL;

-- A12: preferred days off. Ward-scoped (not per draft) so every draft and generation of the month reads them.
-- Only CONFIRMED rows block assignment; SUBMITTED rows are preferences. Decided or withdrawn rows stay as history.
CREATE TABLE IF NOT EXISTS off_requests (
    request_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    off_date DATE NOT NULL,
    status VARCHAR(10) NOT NULL CHECK (status IN ('SUBMITTED','CONFIRMED','REJECTED','WITHDRAWN')),
    source VARCHAR(10) NOT NULL CHECK (source IN ('NURSE','ADMIN')),
    submitted_by VARCHAR(255) NOT NULL,
    submitted_at VARCHAR(40) NOT NULL,
    decided_by VARCHAR(255),
    decided_at VARCHAR(40),
    -- Entered after the month's deadline: a nurse's exception request or an admin's exception entry.
    after_deadline BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS ix_off_requests_ward_date ON off_requests(ward_id, off_date);
-- Optional short note the nurse or admin adds to a preferred day off. Shown only to the nurse and ward admins, never logged.
ALTER TABLE off_requests ADD COLUMN IF NOT EXISTS note VARCHAR(100);

CREATE TABLE IF NOT EXISTS roster_slots (
    slot_id UUID PRIMARY KEY,
    roster_id UUID NOT NULL REFERENCES rosters(roster_id),
    shift_date DATE NOT NULL,
    shift_type_id UUID NOT NULL REFERENCES shift_types(shift_type_id),
    starts_at VARCHAR(40) NOT NULL,
    ends_at VARCHAR(40) NOT NULL,
    required_qualifications VARCHAR(2000) NOT NULL DEFAULT '[]',
    nurse_id UUID REFERENCES nurses(nurse_id),
    locked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS ix_roster_slots_roster ON roster_slots(roster_id);

CREATE TABLE IF NOT EXISTS approved_absences (
    absence_id UUID PRIMARY KEY,
    roster_id UUID NOT NULL REFERENCES rosters(roster_id),
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    kind VARCHAR(30) NOT NULL CHECK (kind IN ('APPROVED_LEAVE', 'APPROVED_HALF_DAY')),
    starts_at VARCHAR(40) NOT NULL,
    ends_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_approved_absences_roster ON approved_absences(roster_id);

CREATE TABLE IF NOT EXISTS mutation_replays (
    idempotency_key UUID PRIMARY KEY,
    operation VARCHAR(80) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json CLOB NOT NULL
);

CREATE TABLE IF NOT EXISTS generation_jobs (
    job_id UUID PRIMARY KEY,
    roster_id UUID NOT NULL REFERENCES rosters(roster_id),
    requested_by VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL,
    source_revision INT NOT NULL,
    result_revision INT,
    preserve_locked BOOLEAN NOT NULL,
    time_limit_seconds INT NOT NULL,
    cancel_requested BOOLEAN NOT NULL DEFAULT FALSE,
    staffing_json CLOB,
    diagnostics_json CLOB,
    created_at VARCHAR(40) NOT NULL,
    finished_at VARCHAR(40)
);
CREATE INDEX IF NOT EXISTS ix_generation_jobs_roster ON generation_jobs(roster_id, status);
-- A19a: ward policy revision when the job was accepted, the engine that placed it, and per-slot unfilled causes.
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS source_policy_revision INT;
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS engine VARCHAR(40);
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS unfilled_json CLOB;
-- A19a: fingerprint of the generation input that does not move the draft revision (nurses, off requests, neighbours).
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS source_input_hash VARCHAR(64);

-- ── Identity: Kakao OIDC users and NurseFlow sessions ──
CREATE TABLE IF NOT EXISTS users (
    user_id UUID PRIMARY KEY,
    provider VARCHAR(20) NOT NULL CHECK (provider IN ('KAKAO')),
    provider_subject VARCHAR(255) NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    last_login_at VARCHAR(40) NOT NULL,
    UNIQUE (provider, provider_subject)
);

CREATE TABLE IF NOT EXISTS auth_refresh_tokens (
    token_id UUID PRIMARY KEY,
    family_id UUID NOT NULL,
    user_id UUID NOT NULL REFERENCES users(user_id),
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at VARCHAR(40) NOT NULL,
    expires_at VARCHAR(40) NOT NULL,
    replaced_at VARCHAR(40),
    revoked_at VARCHAR(40)
);
CREATE INDEX IF NOT EXISTS ix_auth_refresh_tokens_family ON auth_refresh_tokens(family_id);

-- Web Kakao login attempts (authorization code flow). One row per started login; consumed once.
-- Only hashes of state and the browser-binding cookie are stored. Kakao codes and tokens are never stored.
CREATE TABLE IF NOT EXISTS auth_web_login_attempts (
    attempt_id UUID PRIMARY KEY,
    state_hash VARCHAR(64) NOT NULL UNIQUE,
    browser_binding_hash VARCHAR(64) NOT NULL,
    nonce VARCHAR(64) NOT NULL,
    redirect_uri VARCHAR(2048) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    expires_at VARCHAR(40) NOT NULL,
    consumed_at VARCHAR(40)
);
CREATE INDEX IF NOT EXISTS ix_auth_web_login_attempts_created ON auth_web_login_attempts(created_at);

-- ── Audit trail for ward access changes (no tokens, leave reasons or health data) ──
CREATE TABLE IF NOT EXISTS audit_events (
    event_id UUID PRIMARY KEY,
    ward_id UUID REFERENCES wards(ward_id),
    actor VARCHAR(255) NOT NULL,
    action VARCHAR(60) NOT NULL,
    target_id VARCHAR(255),
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_audit_events_ward ON audit_events(ward_id, created_at);

-- ── Ward invitations: single-use, expiring, revocable. Only the token hash is stored. ──
CREATE TABLE IF NOT EXISTS ward_invitations (
    invitation_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    role VARCHAR(20) NOT NULL CHECK (role IN ('WARD_ADMIN', 'WARD_MEMBER')),
    nurse_id UUID REFERENCES nurses(nurse_id),
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_by VARCHAR(255) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    expires_at VARCHAR(40) NOT NULL,
    revoked_at VARCHAR(40),
    redeemed_at VARCHAR(40),
    redeemed_by VARCHAR(255),
    CHECK (role = 'WARD_MEMBER' OR nurse_id IS NULL)
);
CREATE INDEX IF NOT EXISTS ix_ward_invitations_ward ON ward_invitations(ward_id, created_at);

-- ── Teams, career policy and nurse career profiles ──
CREATE TABLE IF NOT EXISTS ward_teams (
    team_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    name VARCHAR(50) NOT NULL,
    sort_order INT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE
);
CREATE INDEX IF NOT EXISTS ix_ward_teams_ward ON ward_teams(ward_id, sort_order);

-- Absent row = defaults (12/36/72/120 months, ranks 팀장·과장·신규). Values are ward settings, not code.
CREATE TABLE IF NOT EXISTS ward_career_policies (
    ward_id UUID PRIMARY KEY REFERENCES wards(ward_id),
    stage_threshold_months VARCHAR(200) NOT NULL,
    ranks VARCHAR(2000) NOT NULL,
    updated_by VARCHAR(255) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

-- Submitted values come from the nurse; confirmed_* are the admin-checked copy used for scoring.
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS team_id UUID REFERENCES ward_teams(team_id);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS hospital_joined_on VARCHAR(7);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS career_started_on VARCHAR(7);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS rank_name VARCHAR(30);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS profile_submitted_at VARCHAR(40);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS confirmed_career_started_on VARCHAR(7);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS confirmed_rank_name VARCHAR(30);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS profile_confirmed_at VARCHAR(40);
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS profile_confirmed_by VARCHAR(255);

-- Admin roster settings (A5). team_order is the admin-dragged relative seniority inside the team (1 = most
-- senior) and wins over hire or career dates; stage_override replaces the computed stage when set.
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS team_order INT;
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS senior_eligible BOOLEAN DEFAULT FALSE NOT NULL;
ALTER TABLE nurses ADD COLUMN IF NOT EXISTS stage_override INT;

-- Who changed a nurse's roster-relevant settings, from what to what. Values are short display strings.
-- seq orders entries exactly (several rows can share one instant); `at` is for display.
CREATE TABLE IF NOT EXISTS staff_adjustments (
    seq BIGINT GENERATED BY DEFAULT AS IDENTITY,
    adjustment_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    kind VARCHAR(30) NOT NULL,
    before_value VARCHAR(200),
    after_value VARCHAR(200),
    actor VARCHAR(255) NOT NULL,
    at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_staff_adjustments_nurse ON staff_adjustments(nurse_id, seq);

-- Local copy of the official HIRA hospital list (data.go.kr 15051059, quarterly). Hospital search reads this
-- table. Institutions missing from a newer file (last_import_id not the newest) are deactivated, not deleted. search_name is the name in
-- lower case without spaces or punctuation; search_rank puts hospital-level institutions before clinics.
CREATE TABLE IF NOT EXISTS hospitals (
    external_id VARCHAR(255) PRIMARY KEY,
    source VARCHAR(20) NOT NULL,
    name VARCHAR(200) NOT NULL,
    search_name VARCHAR(200) NOT NULL,
    search_rank INT NOT NULL,
    category_name VARCHAR(50),
    address VARCHAR(500) NOT NULL,
    active BOOLEAN NOT NULL,
    dataset_version VARCHAR(20) NOT NULL,
    last_import_id UUID NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hospitals_search ON hospitals(active, search_name);

CREATE TABLE IF NOT EXISTS hospital_dataset_imports (
    import_id UUID PRIMARY KEY,
    source VARCHAR(20) NOT NULL,
    dataset_version VARCHAR(20) NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL,
    imported_count INT NOT NULL,
    skipped_count INT NOT NULL,
    deactivated_count INT NOT NULL,
    imported_at VARCHAR(40) NOT NULL
);

-- A8: shift type hours. NULL recognized/target = derived default (duration - break, then recognized); the API always returns resolved values.
ALTER TABLE shift_types ADD COLUMN IF NOT EXISTS break_minutes INT DEFAULT 0 NOT NULL;
ALTER TABLE shift_types ADD COLUMN IF NOT EXISTS recognized_minutes INT;
ALTER TABLE shift_types ADD COLUMN IF NOT EXISTS target_credit_minutes INT;

-- Ward-level counter bumped by every shift type change. Absent row = revision 0.
CREATE TABLE IF NOT EXISTS ward_policy_revisions (
    ward_id UUID PRIMARY KEY REFERENCES wards(ward_id),
    revision INT NOT NULL CHECK (revision >= 0),
    updated_at VARCHAR(40) NOT NULL,
    updated_by VARCHAR(255) NOT NULL
);

-- A8: set on DRAFT rosters whose shift types changed after their slots were created.
ALTER TABLE rosters ADD COLUMN IF NOT EXISTS needs_revalidation BOOLEAN DEFAULT FALSE NOT NULL;
-- A17: the published roster a revision draft was copied from.
ALTER TABLE rosters ADD COLUMN IF NOT EXISTS base_roster_id UUID;

-- A8: a slot keeps the code and kind of its shift type as created, like its start and end, so editing the type
-- never rewrites a published roster or the rest rules checked against it. DRAFT slots follow type edits.
-- Older slots take the type's current values once.
ALTER TABLE roster_slots ADD COLUMN IF NOT EXISTS shift_code VARCHAR(32);
ALTER TABLE roster_slots ADD COLUMN IF NOT EXISTS shift_kind VARCHAR(10);
UPDATE roster_slots s SET
    shift_code = COALESCE(s.shift_code, (SELECT t.code FROM shift_types t WHERE t.shift_type_id = s.shift_type_id)),
    shift_kind = COALESCE(s.shift_kind, (SELECT t.kind FROM shift_types t WHERE t.shift_type_id = s.shift_type_id))
WHERE s.shift_code IS NULL OR s.shift_kind IS NULL;

ALTER TABLE roster_slots ADD COLUMN IF NOT EXISTS team_id UUID;
ALTER TABLE roster_slots ADD COLUMN IF NOT EXISTS senior_required BOOLEAN DEFAULT FALSE NOT NULL;

ALTER TABLE nurses ADD COLUMN IF NOT EXISTS work_pattern VARCHAR(32) DEFAULT 'GENERAL' NOT NULL;

-- A13: monthly target hours. Absent row = demo defaults (8h a day, leave/SOF 8h, half-day 4h). Values are ward
-- settings, never legal limits. NULL Night-dedicated values follow the general target and each shift type's credit.
CREATE TABLE IF NOT EXISTS ward_target_hour_policies (
    ward_id UUID PRIMARY KEY REFERENCES wards(ward_id),
    daily_standard_minutes INT NOT NULL CHECK (daily_standard_minutes BETWEEN 1 AND 1440),
    leave_credit_minutes INT NOT NULL CHECK (leave_credit_minutes BETWEEN 0 AND 1440),
    half_day_credit_minutes INT NOT NULL CHECK (half_day_credit_minutes BETWEEN 0 AND 1440),
    sof_credit_minutes INT NOT NULL CHECK (sof_credit_minutes BETWEEN 0 AND 1440),
    night_dedicated_target_minutes INT CHECK (night_dedicated_target_minutes BETWEEN 0 AND 44640),
    night_dedicated_night_credit_minutes INT CHECK (night_dedicated_night_credit_minutes BETWEEN 0 AND 1440),
    updated_by VARCHAR(255) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

-- A13: ward holiday calendar, one row per date. Weekends are not stored; holidays on a weekend count once.
-- Entered by the ward admin; an entry wins over the imported public_holidays row of the same date.
-- Names are public holiday names, never personal data.
CREATE TABLE IF NOT EXISTS ward_calendar_days (
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    calendar_date DATE NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('PUBLIC_HOLIDAY','SUBSTITUTE_HOLIDAY','WARD_REST_DAY','WARD_WORKDAY')),
    name VARCHAR(50),
    updated_by VARCHAR(255) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (ward_id, calendar_date)
);

-- A13: national public holidays imported from 한국천문연구원 특일 정보 (data.go.kr 15012690). Shared by every ward;
-- a ward entry on the same date in ward_calendar_days wins. Each fetched month is replaced as a whole, so a holiday
-- withdrawn by the source disappears; a failed fetch keeps the stored month.
CREATE TABLE IF NOT EXISTS public_holidays (
    holiday_date DATE PRIMARY KEY,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('PUBLIC_HOLIDAY','SUBSTITUTE_HOLIDAY')),
    name VARCHAR(50)
);

CREATE TABLE IF NOT EXISTS public_holiday_imports (
    holiday_month VARCHAR(7) PRIMARY KEY,
    fetched_at VARCHAR(40) NOT NULL,
    holiday_count INT NOT NULL
);

-- A14: admin-granted cross-team support. start/end are inclusive work dates; shift_type_ids is a JSON array of
-- the ward's shift type ids ('[]' = every shift type). Revocation keeps the row: revoked_at set = permits nothing.
CREATE TABLE IF NOT EXISTS cross_team_support_allowances (
    allowance_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    team_id UUID NOT NULL REFERENCES ward_teams(team_id),
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    shift_type_ids VARCHAR(4000) NOT NULL DEFAULT '[]',
    created_at VARCHAR(40) NOT NULL,
    created_by VARCHAR(255) NOT NULL,
    revoked_at VARCHAR(40),
    revoked_by VARCHAR(255),
    CHECK (start_date <= end_date)
);
CREATE INDEX IF NOT EXISTS ix_support_allowances_ward ON cross_team_support_allowances(ward_id, start_date, end_date);

-- A16: what the admin acknowledged when publishing a roster. One header row per published roster (the revision it
-- became) and one snapshot row per acknowledged item, so the record does not change when slots, nurses or the
-- target-hour policy change later. Only targets, sizes and server reason codes: never leave reasons or health data.
CREATE TABLE IF NOT EXISTS roster_confirmations (
    roster_id UUID PRIMARY KEY REFERENCES rosters(roster_id),
    revision INT NOT NULL,
    confirmed_by VARCHAR(255) NOT NULL,
    confirmed_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS roster_confirmation_items (
    roster_id UUID NOT NULL REFERENCES roster_confirmations(roster_id),
    item_no INT NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('GENERAL_UNFILLED','SENIOR_UNFILLED','HOUR_SHORTFALL')),
    slot_id UUID,
    shift_date DATE,
    shift_type_id UUID,
    shift_code VARCHAR(32),
    team_id UUID,
    nurse_id UUID,
    display_name VARCHAR(100),
    target_minutes INT,
    credit_minutes INT,
    shortfall_minutes INT,
    reason VARCHAR(40) NOT NULL,
    PRIMARY KEY (roster_id, item_no)
);

-- A15: SOF and Night-dedicated settings. Absent row = demo defaults (6 Nights → 1 SOF in the same month, 2 dedicated
-- nurses, 3-month rotation, at least 15 Nights a month). Ward settings, never legal limits; diagnosed, not enforced.
CREATE TABLE IF NOT EXISTS ward_night_policies (
    ward_id UUID PRIMARY KEY REFERENCES wards(ward_id),
    sof_night_threshold INT NOT NULL CHECK (sof_night_threshold BETWEEN 1 AND 31),
    sof_days INT NOT NULL CHECK (sof_days BETWEEN 0 AND 31),
    dedicated_headcount INT NOT NULL CHECK (dedicated_headcount BETWEEN 0 AND 50),
    dedicated_rotation_months INT NOT NULL CHECK (dedicated_rotation_months BETWEEN 1 AND 12),
    dedicated_min_nights INT NOT NULL CHECK (dedicated_min_nights BETWEEN 0 AND 31),
    updated_by VARCHAR(255) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

-- A15: Night-dedicated terms in whole months (YYYY-MM, inclusive). Ending early keeps the row and moves end_month
-- back; end_month before start_month = cancelled before it began. planned_end_month keeps the first recorded end.
CREATE TABLE IF NOT EXISTS night_dedicated_terms (
    term_id UUID PRIMARY KEY,
    ward_id UUID NOT NULL REFERENCES wards(ward_id),
    nurse_id UUID NOT NULL REFERENCES nurses(nurse_id),
    start_month VARCHAR(7) NOT NULL,
    planned_end_month VARCHAR(7) NOT NULL,
    end_month VARCHAR(7) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    created_by VARCHAR(255) NOT NULL,
    ended_at VARCHAR(40),
    ended_by VARCHAR(255),
    CHECK (start_month <= planned_end_month)
);
CREATE INDEX IF NOT EXISTS ix_night_dedicated_terms_ward ON night_dedicated_terms(ward_id, nurse_id);

-- Idempotent career policy transition, with a recovery snapshot.
CREATE TABLE IF NOT EXISTS career_stage_migration (
 migration_key VARCHAR(64) PRIMARY KEY, completed BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS career_policy_v1_backup (ward_id UUID PRIMARY KEY, thresholds VARCHAR(200) NOT NULL);
CREATE TABLE IF NOT EXISTS career_override_v1_backup (nurse_id UUID PRIMARY KEY, stage_override INT NOT NULL);

CREATE TABLE IF NOT EXISTS ward_demand_templates (
 ward_id UUID PRIMARY KEY REFERENCES wards(ward_id), revision INT NOT NULL, rows_json CLOB NOT NULL
);
CREATE TABLE IF NOT EXISTS roster_demand_plans (
 roster_id UUID PRIMARY KEY REFERENCES rosters(roster_id), plan_json CLOB NOT NULL
);
