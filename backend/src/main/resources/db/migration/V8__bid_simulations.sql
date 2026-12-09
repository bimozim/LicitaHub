CREATE TABLE bid_simulations (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id),
    business_id uuid REFERENCES businesses(id),
    created_by uuid NOT NULL REFERENCES users(id),
    mode varchar(12) NOT NULL CHECK (mode IN ('FICTIONAL','COMPANY')),
    title varchar(160) NOT NULL CHECK (length(trim(title)) > 0),
    status varchar(10) NOT NULL CHECK (status IN ('DRAFT','READY','ARCHIVED')),
    details jsonb NOT NULL CHECK (jsonb_typeof(details) = 'object'),
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id) = 1),
    CHECK (mode <> 'COMPANY' OR business_id IS NOT NULL)
);
CREATE INDEX bid_sim_personal_history ON bid_simulations(personal_workspace_id,updated_at DESC,id) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX bid_sim_company_history ON bid_simulations(business_id,updated_at DESC,id) WHERE business_id IS NOT NULL;
