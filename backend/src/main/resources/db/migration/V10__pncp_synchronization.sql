CREATE TABLE platform_admin_users (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    granted_at timestamptz NOT NULL DEFAULT now(),
    last_sync_requested_at timestamptz
);

CREATE TABLE pncp_sync_runs (
    id uuid PRIMARY KEY,
    modality_id integer NOT NULL CHECK (modality_id BETWEEN 1 AND 13),
    uf char(2) CHECK (uf IS NULL OR uf ~ '^[A-Z]{2}$'),
    reference_date date NOT NULL,
    scheduled_for date,
    state varchar(16) NOT NULL CHECK (state IN ('QUEUED','PROCESSING','RETRY_WAIT','COMPLETED','FAILED')),
    next_page integer NOT NULL DEFAULT 1 CHECK (next_page >= 1),
    page_size integer NOT NULL DEFAULT 500 CHECK (page_size BETWEEN 1 AND 500),
    total_pages integer CHECK (total_pages IS NULL OR total_pages >= 0),
    imported_records bigint NOT NULL DEFAULT 0 CHECK (imported_records >= 0),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_dispatched_at timestamptz,
    lease_until timestamptz,
    failure_code varchar(40),
    requested_by uuid REFERENCES users(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz
);

CREATE UNIQUE INDEX pncp_sync_one_active_scope_idx ON pncp_sync_runs
    (modality_id, reference_date, coalesce(uf, ''))
    WHERE state IN ('QUEUED','PROCESSING','RETRY_WAIT');
CREATE UNIQUE INDEX pncp_sync_scheduled_once_idx ON pncp_sync_runs(modality_id, scheduled_for)
    WHERE scheduled_for IS NOT NULL;
CREATE INDEX pncp_sync_dispatch_idx ON pncp_sync_runs
    (next_attempt_at, updated_at)
    WHERE state IN ('QUEUED','RETRY_WAIT');
CREATE INDEX pncp_sync_recovery_idx ON pncp_sync_runs (lease_until)
    WHERE state='PROCESSING';

CREATE TABLE pncp_sync_control (
    id smallint PRIMARY KEY CHECK (id=1),
    lease_until timestamptz,
    next_request_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO pncp_sync_control(id) VALUES (1);
