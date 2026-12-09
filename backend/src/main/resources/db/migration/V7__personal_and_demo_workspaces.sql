CREATE TABLE personal_workspaces (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL UNIQUE REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE businesses ADD COLUMN workspace_kind varchar(12) NOT NULL DEFAULT 'BUSINESS';
ALTER TABLE businesses ADD COLUMN demo_owner_user_id uuid REFERENCES users(id);
ALTER TABLE businesses ALTER COLUMN cnpj DROP NOT NULL;
ALTER TABLE businesses DROP CONSTRAINT businesses_cnpj_check;
ALTER TABLE businesses ADD CONSTRAINT businesses_workspace_kind_check CHECK (workspace_kind IN ('BUSINESS','DEMO'));
ALTER TABLE businesses ADD CONSTRAINT businesses_registration_check CHECK (
    (workspace_kind='BUSINESS' AND cnpj IS NOT NULL AND cnpj ~ '^[A-Z0-9]{12}[0-9]{2}$' AND demo_owner_user_id IS NULL)
    OR (workspace_kind='DEMO' AND cnpj IS NULL AND demo_owner_user_id IS NOT NULL)
);
CREATE UNIQUE INDEX businesses_demo_owner_idx ON businesses(demo_owner_user_id) WHERE workspace_kind='DEMO';
