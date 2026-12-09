CREATE TABLE administrative_contracts (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    contract_number varchar(80) NOT NULL,
    source varchar(16) NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','OPPORTUNITY','PROPOSAL')),
    opportunity_id uuid REFERENCES commercial_opportunities(id),
    proposal_id uuid REFERENCES commercial_proposals(id),
    pncp_procurement_id uuid REFERENCES pncp_public_procurements(id),
    simulated boolean NOT NULL DEFAULT false,
    contractor_name varchar(200) NOT NULL,
    contractor_tax_id varchar(20),
    contracting_authority varchar(200) NOT NULL DEFAULT '',
    object_description varchar(4000) NOT NULL,
    responsible_user_id uuid NOT NULL REFERENCES users(id),
    manager_name varchar(200) NOT NULL DEFAULT '',
    inspector_name varchar(200) NOT NULL DEFAULT '',
    signed_on date,
    starts_on date,
    ends_on date,
    original_amount numeric(16,2) NOT NULL CHECK (original_amount >= 0),
    current_amount numeric(16,2) NOT NULL CHECK (current_amount >= 0),
    payment_terms varchar(2000) NOT NULL DEFAULT '',
    guarantees varchar(2000) NOT NULL DEFAULT '',
    observations varchar(5000) NOT NULL DEFAULT '',
    status varchar(20) NOT NULL DEFAULT 'FORMALIZING' CHECK (status IN ('FORMALIZING','ACTIVE','SUSPENDED','CLOSING','CLOSED','TERMINATED','CANCELLED')),
    archived_at timestamptz,
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    CHECK (source<>'OPPORTUNITY' OR opportunity_id IS NOT NULL),
    CHECK (source<>'PROPOSAL' OR proposal_id IS NOT NULL),
    CHECK (source<>'MANUAL' OR (opportunity_id IS NULL AND proposal_id IS NULL)),
    CHECK (ends_on IS NULL OR starts_on IS NULL OR ends_on >= starts_on)
);
CREATE UNIQUE INDEX administrative_contract_personal_number_idx ON administrative_contracts(personal_workspace_id,contract_number) WHERE personal_workspace_id IS NOT NULL;
CREATE UNIQUE INDEX administrative_contract_business_number_idx ON administrative_contracts(business_id,contract_number) WHERE business_id IS NOT NULL;
CREATE UNIQUE INDEX administrative_contract_personal_opportunity_idx ON administrative_contracts(personal_workspace_id,opportunity_id) WHERE personal_workspace_id IS NOT NULL AND opportunity_id IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX administrative_contract_business_opportunity_idx ON administrative_contracts(business_id,opportunity_id) WHERE business_id IS NOT NULL AND opportunity_id IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX administrative_contract_personal_proposal_idx ON administrative_contracts(personal_workspace_id,proposal_id) WHERE personal_workspace_id IS NOT NULL AND proposal_id IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX administrative_contract_business_proposal_idx ON administrative_contracts(business_id,proposal_id) WHERE business_id IS NOT NULL AND proposal_id IS NOT NULL AND archived_at IS NULL;
CREATE INDEX administrative_contract_personal_list_idx ON administrative_contracts(personal_workspace_id,archived_at,status,ends_on,updated_at DESC) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX administrative_contract_business_list_idx ON administrative_contracts(business_id,archived_at,status,ends_on,updated_at DESC) WHERE business_id IS NOT NULL;

CREATE TABLE administrative_contract_items (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    description varchar(500) NOT NULL,
    unit varchar(40) NOT NULL,
    contracted_quantity numeric(14,4) NOT NULL CHECK (contracted_quantity > 0),
    unit_value numeric(16,4) NOT NULL CHECK (unit_value >= 0),
    UNIQUE(contract_id,sort_order),
    UNIQUE(id,contract_id)
);
CREATE INDEX administrative_contract_items_idx ON administrative_contract_items(contract_id,sort_order);

CREATE TABLE administrative_contract_history (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    event_type varchar(40) NOT NULL,
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details)='object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX administrative_contract_history_idx ON administrative_contract_history(contract_id,created_at DESC,id);

CREATE TABLE contract_deliveries (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    contract_item_id uuid,
    description varchar(500) NOT NULL,
    unit varchar(40) NOT NULL,
    planned_quantity numeric(14,4) NOT NULL CHECK (planned_quantity > 0),
    executed_quantity numeric(14,4) NOT NULL DEFAULT 0 CHECK (executed_quantity >= 0),
    due_on date,
    completed_on date,
    status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PARTIAL','COMPLETED','OVERDUE')),
    responsible_user_id uuid REFERENCES users(id),
    observations varchar(2000) NOT NULL DEFAULT '',
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (executed_quantity <= planned_quantity),
    FOREIGN KEY(contract_item_id,contract_id) REFERENCES administrative_contract_items(id,contract_id)
);
CREATE INDEX contract_deliveries_due_idx ON contract_deliveries(contract_id,status,due_on);

CREATE TABLE contract_financial_entries (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    entry_type varchar(12) NOT NULL CHECK (entry_type IN ('INVOICE','RECEIPT','REVERSAL')),
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    reference_number varchar(120),
    due_on date,
    occurred_on date NOT NULL,
    reverses_entry_id uuid REFERENCES contract_financial_entries(id),
    document_id uuid REFERENCES workspace_documents(id),
    observations varchar(2000) NOT NULL DEFAULT '',
    actor_user_id uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((entry_type='REVERSAL')=(reverses_entry_id IS NOT NULL)),
    CHECK (entry_type<>'REVERSAL' OR reverses_entry_id<>id)
);
CREATE UNIQUE INDEX contract_financial_reference_unique_idx ON contract_financial_entries(contract_id,entry_type,lower(reference_number)) WHERE reference_number IS NOT NULL AND entry_type IN ('INVOICE','RECEIPT');
CREATE INDEX contract_financial_contract_date_idx ON contract_financial_entries(contract_id,occurred_on DESC,id);

CREATE TABLE contract_amendments (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    amendment_type varchar(24) NOT NULL CHECK (amendment_type IN ('ADDITIVE_TERM','ADMINISTRATIVE_ENTRY','EXTENSION','PRICE_ADJUSTMENT','RENEGOTIATION','REEQUILIBRIUM','QUANTITY_CHANGE')),
    rationale varchar(3000) NOT NULL,
    document_id uuid REFERENCES workspace_documents(id),
    reference_number varchar(120),
    occurred_on date NOT NULL,
    previous_amount numeric(16,2) NOT NULL,
    updated_amount numeric(16,2) NOT NULL,
    previous_starts_on date,
    updated_starts_on date,
    previous_ends_on date,
    updated_ends_on date,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX contract_amendments_contract_date_idx ON contract_amendments(contract_id,occurred_on DESC,id);

CREATE TABLE contract_obligations (
    id uuid PRIMARY KEY,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    title varchar(180) NOT NULL,
    obligation_type varchar(20) NOT NULL DEFAULT 'GENERAL' CHECK (obligation_type IN ('GENERAL','DELIVERY','PAYMENT','WARRANTY','REPORTING')),
    description varchar(2000) NOT NULL DEFAULT '',
    responsible_user_id uuid REFERENCES users(id),
    due_on date,
    status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','IN_PROGRESS','COMPLETED','CANCELLED')),
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX contract_obligations_due_idx ON contract_obligations(contract_id,status,due_on);

CREATE TABLE contract_documents (
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    document_id uuid NOT NULL REFERENCES workspace_documents(id),
    document_role varchar(20) NOT NULL CHECK (document_role IN ('CONTRACT','AMENDMENT','INVOICE','RECEIPT','WARRANTY','EVIDENCE','OTHER')),
    linked_by uuid NOT NULL REFERENCES users(id),
    linked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(contract_id,document_id,document_role)
);

CREATE TABLE contract_alert_settings (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    alert_days smallint[] NOT NULL DEFAULT ARRAY[30,15,7,1]::smallint[],
    notify_email boolean NOT NULL DEFAULT false,
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    CHECK (alert_days <@ ARRAY[30,15,7,1]::smallint[])
);
CREATE UNIQUE INDEX contract_alert_settings_personal_idx ON contract_alert_settings(personal_workspace_id) WHERE personal_workspace_id IS NOT NULL;
CREATE UNIQUE INDEX contract_alert_settings_business_idx ON contract_alert_settings(business_id) WHERE business_id IS NOT NULL;

CREATE TABLE contract_notifications (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    contract_id uuid NOT NULL REFERENCES administrative_contracts(id) ON DELETE CASCADE,
    recipient_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    notification_type varchar(32) NOT NULL,
    dedupe_key varchar(240) NOT NULL UNIQUE,
    title varchar(180) NOT NULL,
    body varchar(500) NOT NULL,
    email_queued boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1)
);
CREATE INDEX contract_notifications_inbox_idx ON contract_notifications(recipient_user_id,created_at DESC,read_at);
