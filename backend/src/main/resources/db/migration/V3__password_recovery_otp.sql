CREATE TABLE password_recovery_challenges (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    purpose text NOT NULL CHECK (purpose = 'PASSWORD_RESET'),
    code_mac bytea NOT NULL CHECK (octet_length(code_mac) = 32),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    failed_attempts integer NOT NULL DEFAULT 0 CHECK (failed_attempts BETWEEN 0 AND 3),
    consumed_at timestamptz,
    invalidated_at timestamptz,
    CHECK (expires_at > created_at),
    CHECK (consumed_at IS NULL OR invalidated_at IS NULL)
);
CREATE UNIQUE INDEX password_recovery_one_active_challenge_idx
    ON password_recovery_challenges(user_id, purpose)
    WHERE consumed_at IS NULL AND invalidated_at IS NULL;
CREATE INDEX password_recovery_challenges_user_time_idx
    ON password_recovery_challenges(user_id, created_at DESC);
CREATE INDEX password_recovery_challenges_expiry_idx
    ON password_recovery_challenges(expires_at);

CREATE TABLE password_recovery_authorizations (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    challenge_id uuid NOT NULL UNIQUE REFERENCES password_recovery_challenges(id),
    authorization_hash bytea NOT NULL UNIQUE CHECK (octet_length(authorization_hash) = 32),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    CHECK (expires_at > created_at)
);
CREATE INDEX password_recovery_authorizations_user_idx
    ON password_recovery_authorizations(user_id, expires_at);
CREATE INDEX password_recovery_authorizations_expiry_idx
    ON password_recovery_authorizations(expires_at);

CREATE TABLE password_recovery_limits (
    bucket_key bytea NOT NULL CHECK (octet_length(bucket_key) = 32),
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (bucket_key, window_start)
);
CREATE INDEX password_recovery_limits_window_idx ON password_recovery_limits(window_start);

-- Password-reset links are no longer accepted after the OTP flow is deployed.
UPDATE account_tokens SET invalidated_at = now()
WHERE purpose = 'PASSWORD_RESET' AND consumed_at IS NULL AND invalidated_at IS NULL;
