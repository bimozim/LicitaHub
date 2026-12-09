CREATE TABLE proposal_workspace_counters (
    personal_workspace_id uuid PRIMARY KEY REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    last_number bigint NOT NULL DEFAULT 0 CHECK (last_number >= 0)
);
CREATE TABLE proposal_business_counters (
    business_id uuid PRIMARY KEY REFERENCES businesses(id) ON DELETE CASCADE,
    last_number bigint NOT NULL DEFAULT 0 CHECK (last_number >= 0)
);

CREATE TABLE commercial_proposals (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    proposal_number bigint NOT NULL CHECK (proposal_number > 0),
    source varchar(16) NOT NULL CHECK (source IN ('MANUAL','OPPORTUNITY','PROCUREMENT','SIMULATION')),
    opportunity_id uuid REFERENCES commercial_opportunities(id),
    procurement_id uuid REFERENCES pncp_public_procurements(id),
    simulation_id uuid REFERENCES bid_simulations(id),
    title varchar(180) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 180),
    proponent_name varchar(200) NOT NULL CHECK (char_length(btrim(proponent_name)) BETWEEN 2 AND 200),
    proponent_tax_id varchar(20),
    contracting_authority varchar(180) NOT NULL DEFAULT '',
    procurement_reference varchar(120) NOT NULL DEFAULT '',
    object_description varchar(2000) NOT NULL,
    responsible_user_id uuid NOT NULL REFERENCES users(id),
    issued_on date NOT NULL,
    valid_until date,
    delivery_terms varchar(1000) NOT NULL DEFAULT '',
    payment_terms varchar(1000) NOT NULL DEFAULT '',
    guarantees varchar(1000) NOT NULL DEFAULT '',
    notes varchar(4000) NOT NULL DEFAULT '',
    internal_notes varchar(4000) NOT NULL DEFAULT '',
    financials jsonb NOT NULL CHECK (jsonb_typeof(financials)='object'),
    status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','IN_PREPARATION','IN_REVIEW','APPROVED','SENT','ACCEPTED','REJECTED','CANCELLED')),
    simulated boolean NOT NULL DEFAULT false,
    archived_at timestamptz,
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    CHECK ((source='MANUAL' AND opportunity_id IS NULL AND procurement_id IS NULL AND simulation_id IS NULL)
        OR (source='OPPORTUNITY' AND opportunity_id IS NOT NULL AND procurement_id IS NULL AND simulation_id IS NULL)
        OR (source='PROCUREMENT' AND procurement_id IS NOT NULL AND opportunity_id IS NULL AND simulation_id IS NULL)
        OR (source='SIMULATION' AND simulation_id IS NOT NULL AND opportunity_id IS NULL AND procurement_id IS NULL AND simulated)),
    CHECK (valid_until IS NULL OR valid_until >= issued_on)
);
CREATE UNIQUE INDEX commercial_proposals_personal_number_idx ON commercial_proposals(personal_workspace_id,proposal_number) WHERE personal_workspace_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_proposals_business_number_idx ON commercial_proposals(business_id,proposal_number) WHERE business_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_proposals_personal_opportunity_idx ON commercial_proposals(personal_workspace_id,opportunity_id) WHERE personal_workspace_id IS NOT NULL AND opportunity_id IS NOT NULL AND archived_at IS NULL;
CREATE UNIQUE INDEX commercial_proposals_business_opportunity_idx ON commercial_proposals(business_id,opportunity_id) WHERE business_id IS NOT NULL AND opportunity_id IS NOT NULL AND archived_at IS NULL;
CREATE INDEX commercial_proposals_personal_history_idx ON commercial_proposals(personal_workspace_id,updated_at DESC,id) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX commercial_proposals_business_history_idx ON commercial_proposals(business_id,updated_at DESC,id) WHERE business_id IS NOT NULL;

CREATE TABLE commercial_proposal_items (
    id uuid PRIMARY KEY,
    proposal_id uuid NOT NULL REFERENCES commercial_proposals(id) ON DELETE CASCADE,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    description varchar(300) NOT NULL,
    unit varchar(30) NOT NULL,
    quantity numeric(14,4) NOT NULL CHECK (quantity > 0),
    unit_cost numeric(14,4) NOT NULL CHECK (unit_cost >= 0),
    unit_price numeric(14,4) NOT NULL CHECK (unit_price >= 0),
    discount_percent numeric(5,2) NOT NULL DEFAULT 0 CHECK (discount_percent BETWEEN 0 AND 100),
    UNIQUE(proposal_id,sort_order)
);
CREATE INDEX commercial_proposal_items_proposal_idx ON commercial_proposal_items(proposal_id,sort_order);

CREATE TABLE commercial_proposal_versions (
    id uuid PRIMARY KEY,
    proposal_id uuid NOT NULL REFERENCES commercial_proposals(id) ON DELETE CASCADE,
    version_number bigint NOT NULL CHECK (version_number > 0),
    status varchar(20) NOT NULL,
    snapshot jsonb NOT NULL CHECK (jsonb_typeof(snapshot)='object'),
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(proposal_id,version_number)
);
CREATE TABLE commercial_proposal_events (
    id uuid PRIMARY KEY,
    proposal_id uuid NOT NULL REFERENCES commercial_proposals(id) ON DELETE CASCADE,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    event_type varchar(30) NOT NULL CHECK (event_type IN ('CREATED','UPDATED','DUPLICATED','STATUS_CHANGED','ARCHIVED','RESTORED','DOCUMENT_LINKED','DOCUMENT_UNLINKED')),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details)='object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX commercial_proposal_events_timeline_idx ON commercial_proposal_events(proposal_id,created_at DESC,id);
CREATE TABLE commercial_proposal_documents (
    proposal_id uuid NOT NULL REFERENCES commercial_proposals(id) ON DELETE CASCADE,
    document_id uuid NOT NULL REFERENCES workspace_documents(id),
    linked_by uuid NOT NULL REFERENCES users(id),
    linked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(proposal_id,document_id)
);
CREATE INDEX commercial_proposal_documents_document_idx ON commercial_proposal_documents(document_id);
