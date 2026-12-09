CREATE TABLE monitoring_profiles (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id),
    name varchar(100) NOT NULL CHECK (char_length(btrim(name)) BETWEEN 2 AND 100),
    enabled boolean NOT NULL DEFAULT true,
    criteria jsonb NOT NULL,
    weights jsonb NOT NULL,
    minimum_score smallint NOT NULL DEFAULT 50 CHECK (minimum_score BETWEEN 0 AND 100),
    notify_in_app boolean NOT NULL DEFAULT true,
    notify_email boolean NOT NULL DEFAULT false,
    notification_frequency varchar(12) NOT NULL DEFAULT 'IMMEDIATE'
        CHECK (notification_frequency IN ('IMMEDIATE','DAILY','WEEKLY')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK (num_nonnulls(personal_workspace_id, business_id) = 1)
);
CREATE UNIQUE INDEX monitoring_profiles_personal_name_idx ON monitoring_profiles(personal_workspace_id, lower(name))
    WHERE personal_workspace_id IS NOT NULL;
CREATE UNIQUE INDEX monitoring_profiles_business_name_idx ON monitoring_profiles(business_id, lower(name))
    WHERE business_id IS NOT NULL;
CREATE INDEX monitoring_profiles_personal_idx ON monitoring_profiles(personal_workspace_id, enabled, updated_at DESC)
    WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX monitoring_profiles_business_idx ON monitoring_profiles(business_id, enabled, updated_at DESC)
    WHERE business_id IS NOT NULL;

CREATE TABLE monitoring_matches (
    id uuid PRIMARY KEY,
    profile_id uuid NOT NULL REFERENCES monitoring_profiles(id) ON DELETE CASCADE,
    procurement_id uuid NOT NULL REFERENCES pncp_public_procurements(id) ON DELETE CASCADE,
    score smallint NOT NULL CHECK (score BETWEEN 0 AND 100),
    reasons jsonb NOT NULL,
    state varchar(12) NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW','VIEWED','FAVORITE','DISMISSED')),
    evaluated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (profile_id, procurement_id)
);
CREATE INDEX monitoring_matches_profile_idx ON monitoring_matches(profile_id, score DESC, evaluated_at DESC);

CREATE TABLE monitoring_notifications (
    id uuid PRIMARY KEY,
    recipient_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    profile_id uuid NOT NULL REFERENCES monitoring_profiles(id) ON DELETE CASCADE,
    procurement_id uuid NOT NULL REFERENCES pncp_public_procurements(id) ON DELETE CASCADE,
    notification_type varchar(24) NOT NULL CHECK (notification_type IN ('NEW_MATCH','MATCH_UPDATED','DEADLINE_APPROACHING')),
    dedupe_key varchar(180) NOT NULL UNIQUE,
    title varchar(180) NOT NULL,
    body varchar(500) NOT NULL,
    visible_in_app boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    email_sent_at timestamptz
);
CREATE INDEX monitoring_notifications_inbox_idx ON monitoring_notifications(recipient_user_id, read_at, created_at DESC);

CREATE TABLE monitoring_jobs (
    id uuid PRIMARY KEY,
    job_type varchar(16) NOT NULL CHECK (job_type IN ('PROCUREMENT','PROFILE')),
    procurement_id uuid NOT NULL REFERENCES pncp_public_procurements(id) ON DELETE CASCADE,
    profile_id uuid REFERENCES monitoring_profiles(id) ON DELETE CASCADE,
    dedupe_key varchar(180) NOT NULL UNIQUE,
    state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','DISPATCHED','PROCESSING','RETRY','DONE','FAILED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((job_type='PROFILE' AND profile_id IS NOT NULL) OR job_type='PROCUREMENT')
);
CREATE INDEX monitoring_jobs_due_idx ON monitoring_jobs(state, next_attempt_at, created_at)
    WHERE state IN ('PENDING','RETRY','DISPATCHED','PROCESSING');

ALTER TABLE notification_outbox DROP CONSTRAINT notification_outbox_event_type_check;
ALTER TABLE notification_outbox ADD CONSTRAINT notification_outbox_event_type_check CHECK (event_type IN (
    'EMAIL_VERIFICATION', 'EMAIL_VERIFICATION_RESENT', 'PASSWORD_RECOVERY_OTP', 'PASSWORD_CHANGED',
    'BUSINESS_INVITATION', 'MONITORING_MATCH', 'MONITORING_DIGEST'
));
