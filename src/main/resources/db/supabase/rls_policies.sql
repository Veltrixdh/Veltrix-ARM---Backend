-- ============================================================================
-- Supabase / PostgreSQL Row-Level Security (RLS) Policies (TEN-01, OPS-02)
-- Apply in Supabase SQL Editor after running Flyway V1 migration.
-- The backend sets `SET LOCAL app.current_tenant = '<orgId>';` per transaction
-- when DB_RLS=true.
-- ============================================================================

DO $$
DECLARE
    tbl TEXT;
BEGIN
    FOREACH tbl IN ARRAY ARRAY[
        'membresias', 'sesiones_usuario', 'invitaciones', 'auditoria',
        'leads', 'oportunidades', 'finanzas', 'proyectos',
        'agentes', 'reuniones', 'documentos'
    ]
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', tbl);
        EXECUTE format('DROP POLICY IF EXISTS tenant_isolation_%I ON %I', tbl, tbl);
        EXECUTE format(
            'CREATE POLICY tenant_isolation_%I ON %I USING (organizacion_id = current_setting(''app.current_tenant'', true)) WITH CHECK (organizacion_id = current_setting(''app.current_tenant'', true))',
            tbl, tbl
        );
    END LOOP;
END $$;
