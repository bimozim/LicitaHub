CREATE TABLE commercial_opportunities (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id),
    responsible_user_id uuid REFERENCES users(id),
    source varchar(16) NOT NULL CHECK (source IN ('PNCP','MONITORING','MANUAL','SIMULATION')),
    source_procurement_id uuid REFERENCES pncp_public_procurements(id),
    source_monitoring_match_id uuid REFERENCES monitoring_matches(id),
    source_simulation_id uuid REFERENCES bid_simulations(id),
    source_item_key varchar(100),
    title varchar(160) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 160),
    description varchar(3000) NOT NULL DEFAULT '',
    contracting_authority varchar(180) NOT NULL DEFAULT '',
    estimated_value numeric(14,2) CHECK (estimated_value >= 0),
    estimated_value_source varchar(12) NOT NULL DEFAULT 'INTERNAL' CHECK (estimated_value_source IN ('OFFICIAL','INTERNAL')),
    proposed_value numeric(14,2) CHECK (proposed_value >= 0),
    proposal_deadline timestamptz,
    priority varchar(10) NOT NULL DEFAULT 'MEDIUM' CHECK (priority IN ('LOW','MEDIUM','HIGH','URGENT')),
    labels jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(labels) = 'array'),
    notes varchar(5000) NOT NULL DEFAULT '',
    stage varchar(20) NOT NULL DEFAULT 'IDENTIFIED' CHECK (stage IN (
        'IDENTIFIED','ANALYSIS','PREPARATION','PROPOSAL_SENT','IN_DISPUTE','WAITING_RESULT','WON','LOST','DISCARDED')),
    sort_order integer NOT NULL DEFAULT 0 CHECK (sort_order >= 0),
    archived_at timestamptz,
    archived_by uuid REFERENCES users(id),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id) = 1),
    CHECK ((source='PNCP' AND source_procurement_id IS NOT NULL AND source_monitoring_match_id IS NULL AND source_simulation_id IS NULL)
        OR (source='MONITORING' AND source_procurement_id IS NOT NULL AND source_monitoring_match_id IS NOT NULL AND source_simulation_id IS NULL)
        OR (source='SIMULATION' AND source_simulation_id IS NOT NULL AND source_procurement_id IS NULL AND source_monitoring_match_id IS NULL)
        OR (source='MANUAL' AND source_procurement_id IS NULL AND source_monitoring_match_id IS NULL AND source_simulation_id IS NULL)),
    CHECK ((archived_at IS NULL) = (archived_by IS NULL))
);
CREATE INDEX commercial_opportunities_personal_board_idx
    ON commercial_opportunities(personal_workspace_id, archived_at, stage, sort_order, updated_at DESC)
    WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX commercial_opportunities_business_board_idx
    ON commercial_opportunities(business_id, archived_at, stage, sort_order, updated_at DESC)
    WHERE business_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_opportunities_personal_procurement_idx
    ON commercial_opportunities(personal_workspace_id, source_procurement_id, coalesce(source_item_key,''))
    WHERE personal_workspace_id IS NOT NULL AND source_procurement_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_opportunities_business_procurement_idx
    ON commercial_opportunities(business_id, source_procurement_id, coalesce(source_item_key,''))
    WHERE business_id IS NOT NULL AND source_procurement_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_opportunities_personal_simulation_idx
    ON commercial_opportunities(personal_workspace_id, source_simulation_id)
    WHERE personal_workspace_id IS NOT NULL AND source_simulation_id IS NOT NULL;
CREATE UNIQUE INDEX commercial_opportunities_business_simulation_idx
    ON commercial_opportunities(business_id, source_simulation_id)
    WHERE business_id IS NOT NULL AND source_simulation_id IS NOT NULL;
CREATE INDEX commercial_opportunities_due_idx
    ON commercial_opportunities(proposal_deadline, id)
    WHERE archived_at IS NULL AND stage NOT IN ('WON','LOST','DISCARDED') AND proposal_deadline IS NOT NULL;

CREATE TABLE opportunity_history (
    id uuid PRIMARY KEY,
    opportunity_id uuid NOT NULL REFERENCES commercial_opportunities(id) ON DELETE CASCADE,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    event_type varchar(24) NOT NULL CHECK (event_type IN ('CREATED','UPDATED','STAGE_CHANGED','REOPENED','COMMENTED','ARCHIVED','RESTORED')),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX opportunity_history_timeline_idx ON opportunity_history(opportunity_id, created_at DESC, id);

CREATE TABLE opportunity_notifications (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    recipient_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    opportunity_id uuid NOT NULL REFERENCES commercial_opportunities(id) ON DELETE CASCADE,
    notification_type varchar(20) NOT NULL CHECK (notification_type IN ('ASSIGNED','DEADLINE_APPROACHING')),
    dedupe_key varchar(180) NOT NULL UNIQUE,
    title varchar(180) NOT NULL,
    body varchar(500) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    CHECK (num_nonnulls(personal_workspace_id,business_id) = 1)
);
CREATE INDEX opportunity_notifications_inbox_idx
    ON opportunity_notifications(recipient_user_id, created_at DESC, read_at);
