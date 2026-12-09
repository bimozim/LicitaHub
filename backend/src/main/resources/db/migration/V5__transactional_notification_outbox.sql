CREATE TABLE notification_outbox (
    id uuid PRIMARY KEY,
    user_id uuid REFERENCES users(id) ON DELETE SET NULL,
    event_type text NOT NULL CHECK (event_type IN (
        'EMAIL_VERIFICATION', 'EMAIL_VERIFICATION_RESENT',
        'PASSWORD_RECOVERY_OTP', 'PASSWORD_CHANGED'
    )),
    reference_id uuid,
    encrypted_payload bytea,
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN (
        'PENDING', 'PUBLISHING', 'PUBLISHED', 'PROCESSING', 'RETRY',
        'DELIVERED', 'CANCELLED', 'DEAD'
    )),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_until timestamptz,
    publish_attempts integer NOT NULL DEFAULT 0 CHECK (publish_attempts >= 0),
    delivery_attempts integer NOT NULL DEFAULT 0 CHECK (delivery_attempts >= 0),
    published_at timestamptz,
    processed_at timestamptz,
    last_error_code text CHECK (last_error_code IS NULL OR char_length(last_error_code) <= 64),
    CHECK (expires_at > created_at),
    CHECK ((status IN ('DELIVERED', 'CANCELLED', 'DEAD')) OR encrypted_payload IS NOT NULL),
    CHECK ((status IN ('PUBLISHING', 'PROCESSING')) = (lease_until IS NOT NULL))
);

CREATE INDEX notification_outbox_due_idx
    ON notification_outbox(status, next_attempt_at, created_at)
    WHERE status IN ('PENDING', 'RETRY');
CREATE INDEX notification_outbox_lease_idx
    ON notification_outbox(lease_until)
    WHERE status IN ('PUBLISHING', 'PROCESSING');
CREATE INDEX notification_outbox_retention_idx
    ON notification_outbox(status, processed_at)
    WHERE status IN ('DELIVERED', 'CANCELLED');
