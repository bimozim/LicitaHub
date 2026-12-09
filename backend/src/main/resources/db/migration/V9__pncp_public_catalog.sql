CREATE TABLE pncp_public_procurements (
    id UUID PRIMARY KEY,
    control_number VARCHAR(40) NOT NULL UNIQUE,
    agency_cnpj VARCHAR(14) NOT NULL,
    purchase_year INTEGER NOT NULL,
    purchase_sequence INTEGER NOT NULL,
    purchase_number VARCHAR(50),
    modality_id INTEGER NOT NULL,
    modality_name VARCHAR(120),
    object_text TEXT NOT NULL,
    organization_name VARCHAR(500),
    municipality_name VARCHAR(160),
    uf CHAR(2),
    estimated_total NUMERIC(20,4),
    proposal_open_at TIMESTAMPTZ,
    proposal_close_at TIMESTAMPTZ,
    published_on DATE,
    source_url TEXT,
    raw_data JSONB NOT NULL,
    items JSONB NOT NULL DEFAULT '[]'::jsonb,
    documents JSONB NOT NULL DEFAULT '[]'::jsonb,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pncp_public_control_number_shape CHECK (control_number ~ '^[A-Z0-9]{14}-1-[0-9]{6}/[0-9]{4}$'),
    CONSTRAINT pncp_public_modality_range CHECK (modality_id BETWEEN 1 AND 13)
);

CREATE INDEX pncp_public_filter_idx ON pncp_public_procurements
    (modality_id, uf, proposal_close_at DESC, id);
CREATE INDEX pncp_public_object_search_idx ON pncp_public_procurements
    USING GIN (to_tsvector('simple', lower(object_text)));

ALTER TABLE bid_simulations
    ADD COLUMN source_pncp_procurement_id UUID REFERENCES pncp_public_procurements(id) ON DELETE SET NULL;

CREATE INDEX bid_sim_source_pncp_idx ON bid_simulations(source_pncp_procurement_id)
    WHERE source_pncp_procurement_id IS NOT NULL;
