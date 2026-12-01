-- ============================================================================
-- V2: Bloque 2 Business Modules (PostgreSQL / Supabase & H2 PG-compat)
-- CMD-01..03, CRM-01..05, FIN-01..04, PRJ-01..03, EQP-01..02, REP-01..02
-- ============================================================================

-- Enhance existing CRM / Finance / Projects tables with optimistic lock & domain links
ALTER TABLE leads ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE leads ADD COLUMN IF NOT EXISTS loss_reason VARCHAR(500);
ALTER TABLE leads ADD COLUMN IF NOT EXISTS converted_opportunity_id VARCHAR(64);
ALTER TABLE leads ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

ALTER TABLE oportunidades ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE oportunidades ADD COLUMN IF NOT EXISTS lead_id VARCHAR(64);
ALTER TABLE oportunidades ADD COLUMN IF NOT EXISTS loss_reason VARCHAR(500);
ALTER TABLE oportunidades ADD COLUMN IF NOT EXISTS closed_at TIMESTAMP NULL;
ALTER TABLE oportunidades ADD COLUMN IF NOT EXISTS archived BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE finanzas ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE finanzas ADD COLUMN IF NOT EXISTS invoice_number VARCHAR(64);
ALTER TABLE finanzas ADD COLUMN IF NOT EXISTS linked_invoice_id VARCHAR(64);
ALTER TABLE finanzas ADD COLUMN IF NOT EXISTS payment_reference VARCHAR(255);
ALTER TABLE finanzas ADD COLUMN IF NOT EXISTS currency VARCHAR(8) NOT NULL DEFAULT 'COP';

ALTER TABLE proyectos ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE proyectos ADD COLUMN IF NOT EXISTS opportunity_id VARCHAR(64);
ALTER TABLE proyectos ADD COLUMN IF NOT EXISTS responsible_user_id VARCHAR(64);
ALTER TABLE proyectos ADD COLUMN IF NOT EXISTS closed_at TIMESTAMP NULL;

-- CRM-05: Contacts & Activities
CREATE TABLE IF NOT EXISTS contactos (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    email VARCHAR(200) NOT NULL,
    phone VARCHAR(50),
    company VARCHAR(200),
    owner_user_id VARCHAR(64),
    do_not_contact BOOLEAN NOT NULL DEFAULT FALSE,
    merged_into_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_contactos_org ON contactos (organizacion_id);

CREATE TABLE IF NOT EXISTS actividades_crm (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    lead_id VARCHAR(64),
    contact_id VARCHAR(64),
    opportunity_id VARCHAR(64),
    channel VARCHAR(50) NOT NULL DEFAULT 'note',
    summary VARCHAR(1000) NOT NULL,
    actor_id VARCHAR(64) NOT NULL,
    actor_email VARCHAR(150) NOT NULL,
    occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_actividades_crm_org ON actividades_crm (organizacion_id, occurred_at DESC);

-- FIN-04: Budgets
CREATE TABLE IF NOT EXISTS presupuestos (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    category VARCHAR(120) NOT NULL,
    period VARCHAR(16) NOT NULL,
    amount NUMERIC(15,2) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    updated_by VARCHAR(150),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_presupuesto_org_cat_per UNIQUE (organizacion_id, category, period)
);
CREATE INDEX IF NOT EXISTS idx_presupuestos_org ON presupuestos (organizacion_id);

-- PRJ-03: Tasks & Milestones
CREATE TABLE IF NOT EXISTS tareas_proyecto (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(64) NOT NULL,
    title VARCHAR(300) NOT NULL,
    assignee_user_id VARCHAR(64),
    status VARCHAR(32) NOT NULL DEFAULT 'todo',
    priority VARCHAR(32) NOT NULL DEFAULT 'medium',
    due_date DATE,
    estimated_hours INT NOT NULL DEFAULT 4,
    depends_on_task_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_tareas_proyecto_org ON tareas_proyecto (organizacion_id, project_id);

CREATE TABLE IF NOT EXISTS hitos_proyecto (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(64) NOT NULL,
    title VARCHAR(300) NOT NULL,
    due_date DATE,
    completed_at TIMESTAMP NULL,
    evidence VARCHAR(1000),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_hitos_proyecto_org ON hitos_proyecto (organizacion_id, project_id);

-- EQP-01..02: Team Availability
CREATE TABLE IF NOT EXISTS disponibilidad_equipo (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    weekly_capacity_hours INT,
    status VARCHAR(32) NOT NULL DEFAULT 'available',
    absence_start DATE,
    absence_end DATE,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_disp_org_user UNIQUE (organizacion_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_disp_org ON disponibilidad_equipo (organizacion_id);

-- CMD-02: Operational Actions (assigned to people, no AI agents)
CREATE TABLE IF NOT EXISTS acciones_operativas (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    title VARCHAR(300) NOT NULL,
    description VARCHAR(1000),
    assignee_user_id VARCHAR(64),
    assignee_name VARCHAR(150),
    priority VARCHAR(32) NOT NULL DEFAULT 'medium',
    status VARCHAR(32) NOT NULL DEFAULT 'open',
    idempotency_key VARCHAR(128),
    created_by VARCHAR(150) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMP NULL
);
CREATE INDEX IF NOT EXISTS idx_acciones_op_org ON acciones_operativas (organizacion_id);
