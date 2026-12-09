CREATE TABLE businesses (
    id uuid PRIMARY KEY,
    cnpj varchar(14) NOT NULL UNIQUE CHECK (cnpj ~ '^[A-Z0-9]{12}[0-9]{2}$'),
    legal_name varchar(200) NOT NULL CHECK (char_length(btrim(legal_name)) BETWEEN 2 AND 200),
    trade_name varchar(200),
    state_registration varchar(30),
    company_size varchar(20) CHECK (company_size IS NULL OR company_size IN ('MEI','MICRO','PEQUENO','MEDIO','GRANDE')),
    legal_nature varchar(120),
    commercial_email varchar(254),
    phone varchar(20),
    postal_code varchar(8) CHECK (postal_code IS NULL OR postal_code ~ '^[0-9]{8}$'),
    street varchar(180),
    street_number varchar(30),
    address_complement varchar(100),
    district varchar(100),
    municipality varchar(120),
    state_code char(2) CHECK (state_code IS NULL OR state_code IN (
        'AC','AL','AP','AM','BA','CE','DF','ES','GO','MA','MT','MS','MG','PA','PB','PR','PE','PI','RJ','RN','RS','RO','RR','SC','SP','SE','TO'
    )),
    internal_status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (internal_status IN ('ACTIVE','SUSPENDED','ARCHIVED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE TABLE business_cnaes (
    business_id uuid NOT NULL REFERENCES businesses(id) ON DELETE CASCADE,
    cnae_code varchar(7) NOT NULL CHECK (cnae_code ~ '^[0-9]{7}$'),
    kind varchar(10) NOT NULL CHECK (kind IN ('PRIMARY','SECONDARY')),
    PRIMARY KEY (business_id, cnae_code)
);
CREATE UNIQUE INDEX business_cnaes_one_primary_idx ON business_cnaes(business_id) WHERE kind='PRIMARY';

CREATE TABLE business_segments (
    business_id uuid NOT NULL REFERENCES businesses(id) ON DELETE CASCADE,
    segment varchar(60) NOT NULL CHECK (char_length(btrim(segment)) BETWEEN 1 AND 60),
    PRIMARY KEY (business_id, segment)
);

CREATE TABLE business_memberships (
    id uuid PRIMARY KEY,
    business_id uuid NOT NULL REFERENCES businesses(id),
    user_id uuid NOT NULL REFERENCES users(id),
    role varchar(20) NOT NULL CHECK (role IN ('OWNER','ADMIN','MANAGER','ANALYST','VIEWER')),
    state varchar(12) NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE','INACTIVE')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (business_id, user_id)
);
CREATE INDEX business_memberships_user_idx ON business_memberships(user_id, state, business_id);
CREATE INDEX business_memberships_business_idx ON business_memberships(business_id, state, role, created_at);
CREATE UNIQUE INDEX business_memberships_one_active_owner_idx
    ON business_memberships(business_id) WHERE role='OWNER' AND state='ACTIVE';

CREATE TABLE business_invitations (
    id uuid PRIMARY KEY,
    business_id uuid NOT NULL REFERENCES businesses(id),
    invited_email varchar(254) NOT NULL,
    role varchar(20) NOT NULL CHECK (role IN ('ADMIN','MANAGER','ANALYST','VIEWER')),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash)=32),
    delivery_generation uuid NOT NULL,
    invited_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    last_sent_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    accepted_at timestamptz,
    cancelled_at timestamptz,
    CHECK (expires_at > created_at),
    CHECK (accepted_at IS NULL OR cancelled_at IS NULL)
);
CREATE UNIQUE INDEX business_invitations_pending_email_idx
    ON business_invitations(business_id, invited_email)
    WHERE accepted_at IS NULL AND cancelled_at IS NULL;
CREATE INDEX business_invitations_email_idx ON business_invitations(invited_email, expires_at)
    WHERE accepted_at IS NULL AND cancelled_at IS NULL;

CREATE TABLE business_audit_events (
    id uuid PRIMARY KEY,
    business_id uuid NOT NULL REFERENCES businesses(id),
    actor_user_id uuid REFERENCES users(id) ON DELETE SET NULL,
    action varchar(60) NOT NULL,
    subject_id uuid,
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX business_audit_events_tenant_time_idx ON business_audit_events(business_id, occurred_at DESC);

CREATE TABLE business_request_limits (
    bucket_hash bytea NOT NULL CHECK (octet_length(bucket_hash)=32),
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (bucket_hash, window_start)
);

ALTER TABLE notification_outbox DROP CONSTRAINT notification_outbox_event_type_check;
ALTER TABLE notification_outbox ADD CONSTRAINT notification_outbox_event_type_check CHECK (event_type IN (
    'EMAIL_VERIFICATION', 'EMAIL_VERIFICATION_RESENT', 'PASSWORD_RECOVERY_OTP', 'PASSWORD_CHANGED',
    'BUSINESS_INVITATION'
));
