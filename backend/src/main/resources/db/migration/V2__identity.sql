CREATE TABLE users (
    id uuid PRIMARY KEY,
    email text NOT NULL UNIQUE CHECK (char_length(email) BETWEEN 3 AND 254),
    password_hash text,
    state text NOT NULL CHECK (state IN ('PENDING', 'ACTIVE', 'DISABLED')),
    credential_version bigint NOT NULL DEFAULT 0 CHECK (credential_version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    email_verified_at timestamptz,
    CONSTRAINT active_user_has_credentials CHECK (
        state <> 'ACTIVE' OR (password_hash IS NOT NULL AND email_verified_at IS NOT NULL)
    )
);

CREATE TABLE auth_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    last_used_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz,
    revoke_reason text,
    CHECK (expires_at > created_at),
    CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);
CREATE INDEX auth_sessions_user_idx ON auth_sessions(user_id, created_at DESC);
CREATE INDEX auth_sessions_expiry_idx ON auth_sessions(expires_at);

CREATE TABLE refresh_tokens (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES auth_sessions(id) ON DELETE CASCADE,
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    issued_at timestamptz NOT NULL DEFAULT now(),
    consumed_at timestamptz,
    UNIQUE (session_id, id),
    predecessor_id uuid UNIQUE,
    FOREIGN KEY (session_id, predecessor_id) REFERENCES refresh_tokens(session_id, id)
);
CREATE UNIQUE INDEX refresh_tokens_one_current_idx ON refresh_tokens(session_id)
    WHERE consumed_at IS NULL;

CREATE TABLE account_tokens (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    purpose text NOT NULL CHECK (purpose IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    invalidated_at timestamptz,
    CHECK (expires_at > created_at),
    CHECK (consumed_at IS NULL OR invalidated_at IS NULL)
);
CREATE INDEX account_tokens_user_purpose_idx ON account_tokens(user_id, purpose);
CREATE INDEX account_tokens_expiry_idx ON account_tokens(expires_at);

CREATE TABLE security_events (
    id uuid PRIMARY KEY,
    event_type text NOT NULL,
    correlation_id uuid NOT NULL,
    user_id uuid REFERENCES users(id),
    session_id uuid REFERENCES auth_sessions(id) ON DELETE SET NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX security_events_time_idx ON security_events(occurred_at);

CREATE TABLE auth_rate_limits (
    bucket_key bytea NOT NULL CHECK (octet_length(bucket_key) = 32),
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (bucket_key, window_start)
);
CREATE INDEX auth_rate_limits_window_idx ON auth_rate_limits(window_start);
