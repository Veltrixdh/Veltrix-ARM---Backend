-- ============================================================================
-- V1: Veltrix Suite Core Schema (PostgreSQL / Supabase & H2 PG-compat)
-- Bloque 1: ACC-01..06, TEN-01..05, SEC-01..05, OPS-02
-- ============================================================================

CREATE TABLE IF NOT EXISTS organizaciones (
    id VARCHAR(64) PRIMARY KEY,
    nombre VARCHAR(150) NOT NULL,
    plan VARCHAR(32) NOT NULL DEFAULT 'starter',
    modules VARCHAR(1000) NOT NULL DEFAULT 'crm,finance,projects,automation,knowledge,reports,integrations,security',
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    deletion_scheduled_for TIMESTAMP NULL,
    deletion_requested_by VARCHAR(64) NULL,
    max_members INT NOT NULL DEFAULT 50,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS usuarios (
    id VARCHAR(64) PRIMARY KEY,
    nombre VARCHAR(100) NOT NULL,
    email VARCHAR(150) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    rol VARCHAR(30) NOT NULL DEFAULT 'owner',
    organizacion_id VARCHAR(64),
    organizacion_nombre VARCHAR(150),
    activo BOOLEAN NOT NULL DEFAULT TRUE,
    email_verificado BOOLEAN NOT NULL DEFAULT FALSE,
    platform_admin BOOLEAN NOT NULL DEFAULT FALSE,
    foto_perfil VARCHAR(500),
    telefono VARCHAR(30),
    proveedor VARCHAR(20) NOT NULL DEFAULT 'LOCAL',
    google_id VARCHAR(100),
    mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    mfa_secret_encrypted VARCHAR(512),
    mfa_pending_secret_encrypted VARCHAR(512),
    mfa_backup_codes TEXT,
    terms_accepted_version VARCHAR(64),
    privacy_accepted_version VARCHAR(64),
    legal_accepted_at TIMESTAMP NULL,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ultimo_login TIMESTAMP NULL
);

CREATE TABLE IF NOT EXISTS membresias (
    id VARCHAR(64) PRIMARY KEY,
    usuario_id VARCHAR(64) NOT NULL,
    organizacion_id VARCHAR(64) NOT NULL,
    rol VARCHAR(32) NOT NULL,
    activo BOOLEAN NOT NULL DEFAULT TRUE,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actualizado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_membresia_usuario_org UNIQUE (usuario_id, organizacion_id)
);
CREATE INDEX IF NOT EXISTS idx_membresias_org ON membresias (organizacion_id);
CREATE INDEX IF NOT EXISTS idx_membresias_user ON membresias (usuario_id);

CREATE TABLE IF NOT EXISTS sesiones_usuario (
    id VARCHAR(64) PRIMARY KEY,
    usuario_id VARCHAR(64) NOT NULL,
    organizacion_id VARCHAR(64) NOT NULL,
    token_id VARCHAR(64) NOT NULL UNIQUE,
    ip VARCHAR(100),
    user_agent VARCHAR(500),
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expira_en TIMESTAMP NOT NULL,
    revocado_en TIMESTAMP NULL
);
CREATE INDEX IF NOT EXISTS idx_sesiones_usuario ON sesiones_usuario (usuario_id);
CREATE INDEX IF NOT EXISTS idx_sesiones_token ON sesiones_usuario (token_id);

CREATE TABLE IF NOT EXISTS tokens_verificacion (
    id VARCHAR(64) PRIMARY KEY,
    usuario_id VARCHAR(64) NOT NULL,
    organizacion_id VARCHAR(64),
    tipo VARCHAR(32) NOT NULL,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    metadata VARCHAR(500),
    intentos INT NOT NULL DEFAULT 0,
    expira_en TIMESTAMP NOT NULL,
    usado_en TIMESTAMP NULL,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_tokens_verif_user ON tokens_verificacion (usuario_id, tipo);

CREATE TABLE IF NOT EXISTS invitaciones (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    email VARCHAR(150) NOT NULL,
    rol VARCHAR(32) NOT NULL,
    token_hash VARCHAR(128) NOT NULL UNIQUE,
    invitado_por VARCHAR(64) NOT NULL,
    expira_en TIMESTAMP NOT NULL,
    aceptada_en TIMESTAMP NULL,
    revocada_en TIMESTAMP NULL,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_invitaciones_org ON invitaciones (organizacion_id);

CREATE TABLE IF NOT EXISTS historial_plan_org (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    actor_email VARCHAR(150) NOT NULL,
    evento VARCHAR(64) NOT NULL,
    estado_anterior TEXT,
    estado_nuevo TEXT,
    creado_en TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_hist_plan_org ON historial_plan_org (organizacion_id);

CREATE TABLE IF NOT EXISTS auditoria (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64),
    actor_email VARCHAR(150) NOT NULL,
    action VARCHAR(100) NOT NULL,
    resource VARCHAR(64) NOT NULL DEFAULT 'security',
    target_id VARCHAR(64),
    outcome VARCHAR(32) NOT NULL DEFAULT 'success',
    correlation_id VARCHAR(64),
    details TEXT,
    timestamp TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_auditoria_org_ts ON auditoria (organizacion_id, timestamp DESC);

-- Existing business tables (kept compatible for JPA validate & Bloque 2)
CREATE TABLE IF NOT EXISTS leads (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    company VARCHAR(255) NOT NULL,
    source VARCHAR(100) NOT NULL,
    campaign VARCHAR(150),
    stage VARCHAR(32) NOT NULL DEFAULT 'new',
    score INT NOT NULL DEFAULT 75,
    next_action VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_leads_org ON leads (organizacion_id);

CREATE TABLE IF NOT EXISTS oportunidades (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    client_name VARCHAR(255),
    "value" NUMERIC(15,2),
    stage VARCHAR(32) NOT NULL DEFAULT 'discovery',
    probability INT NOT NULL DEFAULT 50,
    expected_close_date DATE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_oportunidades_org ON oportunidades (organizacion_id);

CREATE TABLE IF NOT EXISTS finanzas (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    description VARCHAR(500) NOT NULL,
    amount NUMERIC(15,2) NOT NULL,
    type VARCHAR(32) NOT NULL,
    source VARCHAR(32) NOT NULL DEFAULT 'confirmed',
    status VARCHAR(32) NOT NULL DEFAULT 'confirmed',
    cliente_proveedor VARCHAR(255),
    category VARCHAR(100),
    date DATE NOT NULL DEFAULT CURRENT_DATE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_finanzas_org ON finanzas (organizacion_id);

CREATE TABLE IF NOT EXISTS proyectos (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    client_name VARCHAR(255) NOT NULL,
    responsible VARCHAR(255),
    progress INT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    due_date DATE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_proyectos_org ON proyectos (organizacion_id);

CREATE TABLE IF NOT EXISTS agentes (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    area VARCHAR(100) NOT NULL,
    objective VARCHAR(500),
    autonomy VARCHAR(32) NOT NULL DEFAULT 'supervised',
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    success_rate DOUBLE PRECISION NOT NULL DEFAULT 98.5,
    executions INT NOT NULL DEFAULT 0,
    error_count INT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_agentes_org ON agentes (organizacion_id);

CREATE TABLE IF NOT EXISTS reuniones (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    starts_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    participants VARCHAR(1000),
    notes TEXT,
    decisions TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_reuniones_org ON reuniones (organizacion_id);

CREATE TABLE IF NOT EXISTS documentos (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    category VARCHAR(100),
    content TEXT,
    tags VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_documentos_org ON documentos (organizacion_id);
