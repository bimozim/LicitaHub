CREATE TABLE workspace_document_alert_settings (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    alert_days smallint[] NOT NULL DEFAULT ARRAY[30,15,7,1]::smallint[],
    notify_email boolean NOT NULL DEFAULT false,
    CHECK (num_nonnulls(personal_workspace_id,business_id) = 1),
    CHECK (alert_days <@ ARRAY[30,15,7,1]::smallint[])
);
CREATE UNIQUE INDEX workspace_document_alert_settings_personal_idx ON workspace_document_alert_settings(personal_workspace_id) WHERE personal_workspace_id IS NOT NULL;
CREATE UNIQUE INDEX workspace_document_alert_settings_business_idx ON workspace_document_alert_settings(business_id) WHERE business_id IS NOT NULL;

CREATE TABLE workspace_documents (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id),
    responsible_user_id uuid REFERENCES users(id),
    title varchar(180) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 180),
    category varchar(40) NOT NULL CHECK (category IN ('LEGAL','FISCAL','TECHNICAL','ECONOMIC','DECLARATIONS','COMPLEMENTARY')),
    description varchar(2000) NOT NULL DEFAULT '',
    issuer varchar(180) NOT NULL DEFAULT '',
    reference_number varchar(120),
    issued_on date,
    expires_on date,
    labels jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(labels)='array'),
    notes varchar(4000) NOT NULL DEFAULT '',
    archived_at timestamptz,
    archived_by uuid REFERENCES users(id),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    CHECK ((archived_at IS NULL)=(archived_by IS NULL))
);
CREATE INDEX workspace_documents_personal_idx ON workspace_documents(personal_workspace_id,archived_at,category,expires_on,title) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX workspace_documents_business_idx ON workspace_documents(business_id,archived_at,category,expires_on,title) WHERE business_id IS NOT NULL;

CREATE TABLE workspace_document_versions (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES workspace_documents(id) ON DELETE CASCADE,
    version_number integer NOT NULL CHECK (version_number > 0),
    storage_key uuid NOT NULL UNIQUE,
    original_name varchar(180) NOT NULL,
    media_type varchar(40) NOT NULL CHECK (media_type IN ('application/pdf','image/png','image/jpeg')),
    byte_size bigint NOT NULL CHECK (byte_size BETWEEN 1 AND 10485760),
    sha256 char(64) NOT NULL,
    scan_status varchar(20) NOT NULL DEFAULT 'NOT_SCANNED' CHECK (scan_status IN ('NOT_SCANNED','CLEAN','REJECTED')),
    uploaded_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(document_id,version_number)
);
CREATE INDEX workspace_document_versions_latest_idx ON workspace_document_versions(document_id,version_number DESC);

CREATE TABLE workspace_document_history (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES workspace_documents(id) ON DELETE CASCADE,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    event_type varchar(24) NOT NULL CHECK (event_type IN ('CREATED','METADATA_UPDATED','VERSION_UPLOADED','ARCHIVED','RESTORED','CHECKLIST_UPDATED')),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details)='object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workspace_document_history_idx ON workspace_document_history(document_id,created_at DESC,id);

CREATE TABLE opportunity_document_checklists (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    opportunity_id uuid NOT NULL REFERENCES commercial_opportunities(id) ON DELETE CASCADE,
    title varchar(180) NOT NULL,
    template_key varchar(40) NOT NULL DEFAULT 'CUSTOM',
    created_by uuid NOT NULL REFERENCES users(id),
    version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    UNIQUE(opportunity_id,template_key)
);
CREATE INDEX opportunity_document_checklists_workspace_idx ON opportunity_document_checklists(personal_workspace_id,updated_at DESC) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX opportunity_document_checklists_business_idx ON opportunity_document_checklists(business_id,updated_at DESC) WHERE business_id IS NOT NULL;

CREATE TABLE opportunity_document_requirements (
    id uuid PRIMARY KEY,
    checklist_id uuid NOT NULL REFERENCES opportunity_document_checklists(id) ON DELETE CASCADE,
    title varchar(180) NOT NULL,
    category varchar(40) NOT NULL CHECK (category IN ('LEGAL','FISCAL','TECHNICAL','ECONOMIC','DECLARATIONS','COMPLEMENTARY')),
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','ATTACHED','EXPIRED','IN_REVIEW','REVIEWED')),
    document_id uuid REFERENCES workspace_documents(id) ON DELETE SET NULL,
    responsible_user_id uuid REFERENCES users(id),
    due_at timestamptz,
    notes varchar(1000) NOT NULL DEFAULT '',
    sort_order integer NOT NULL DEFAULT 0 CHECK(sort_order>=0),
    version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX opportunity_document_requirements_order_idx ON opportunity_document_requirements(checklist_id,sort_order,id);

CREATE TABLE document_expiry_notifications (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    document_id uuid NOT NULL REFERENCES workspace_documents(id) ON DELETE CASCADE,
    document_version_id uuid NOT NULL REFERENCES workspace_document_versions(id) ON DELETE CASCADE,
    expires_on date NOT NULL,
    recipient_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    days_before smallint NOT NULL CHECK(days_before IN (30,15,7,1)),
    dedupe_key varchar(180) NOT NULL UNIQUE,
    title varchar(180) NOT NULL,
    body varchar(500) NOT NULL,
    email_queued boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    CHECK(num_nonnulls(personal_workspace_id,business_id)=1)
);
CREATE INDEX document_expiry_notifications_inbox_idx ON document_expiry_notifications(recipient_user_id,created_at DESC,read_at);

ALTER TABLE notification_outbox DROP CONSTRAINT notification_outbox_event_type_check;
ALTER TABLE notification_outbox ADD CONSTRAINT notification_outbox_event_type_check CHECK (event_type IN (
    'EMAIL_VERIFICATION','EMAIL_VERIFICATION_RESENT','PASSWORD_RECOVERY_OTP','PASSWORD_CHANGED',
    'BUSINESS_INVITATION','MONITORING_MATCH','MONITORING_DIGEST','DOCUMENT_EXPIRY'
));
