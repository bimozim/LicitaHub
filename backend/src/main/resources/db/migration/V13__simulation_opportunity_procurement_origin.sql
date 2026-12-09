DO $$
DECLARE source_constraint text;
BEGIN
    SELECT conname INTO source_constraint
    FROM pg_constraint
    WHERE conrelid = 'commercial_opportunities'::regclass
      AND contype = 'c'
      AND pg_get_constraintdef(oid) LIKE '%source_simulation_id%'
      AND pg_get_constraintdef(oid) LIKE '%source_monitoring_match_id%'
    LIMIT 1;

    IF source_constraint IS NOT NULL THEN
        EXECUTE format('ALTER TABLE commercial_opportunities DROP CONSTRAINT %I', source_constraint);
    END IF;
END $$;

ALTER TABLE commercial_opportunities ADD CONSTRAINT commercial_opportunities_source_reference_check CHECK (
    (source='PNCP' AND source_procurement_id IS NOT NULL AND source_monitoring_match_id IS NULL AND source_simulation_id IS NULL)
    OR (source='MONITORING' AND source_procurement_id IS NOT NULL AND source_monitoring_match_id IS NOT NULL AND source_simulation_id IS NULL)
    OR (source='SIMULATION' AND source_simulation_id IS NOT NULL AND source_monitoring_match_id IS NULL)
    OR (source='MANUAL' AND source_procurement_id IS NULL AND source_monitoring_match_id IS NULL AND source_simulation_id IS NULL)
);
