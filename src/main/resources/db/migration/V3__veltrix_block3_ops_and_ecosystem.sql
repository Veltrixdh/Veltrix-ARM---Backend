-- ============================================================================
-- V3: Bloque 3 Operations, Automations, Meetings, Knowledge, Integrations & ECO
-- AUT-01..04, REU-01..03, KNO-01..02, INT-01..03, ECO-01..06
-- ============================================================================

-- REU-01..03 enhancements
ALTER TABLE reuniones ADD COLUMN IF NOT EXISTS version INT NOT NULL DEFAULT 1;
ALTER TABLE reuniones ADD COLUMN IF NOT EXISTS recording_consent BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE reuniones ADD COLUMN IF NOT EXISTS external_event_id VARCHAR(128);
ALTER TABLE reuniones ADD COLUMN IF NOT EXISTS updated_by VARCHAR(150);

-- KNO-01..02 enhancements
ALTER TABLE documentos ADD COLUMN IF NOT EXISTS version INT NOT NULL DEFAULT 1;
ALTER TABLE documentos ADD COLUMN IF NOT EXISTS source VARCHAR(64) NOT NULL DEFAULT 'manual';
ALTER TABLE documentos ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

CREATE TABLE IF NOT EXISTS compromisos_reunion (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    meeting_id VARCHAR(64) NOT NULL,
    title VARCHAR(300) NOT NULL,
    source_quote VARCHAR(1000),
    assignee_user_id VARCHAR(64),
    due_date DATE,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    created_task_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_compromisos_org ON compromisos_reunion (organizacion_id, meeting_id);

CREATE TABLE IF NOT EXISTS versiones_documento (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    version_number INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    content TEXT,
    tags VARCHAR(500),
    edited_by VARCHAR(150) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_versiones_doc_org ON versiones_documento (organizacion_id, document_id);

-- AUT-01..04: Automations, Runs & Approvals
CREATE TABLE IF NOT EXISTS automatizaciones (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    trigger_event VARCHAR(100) NOT NULL,
    conditions_text TEXT,
    action_pattern VARCHAR(300) NOT NULL,
    requires_approval BOOLEAN NOT NULL DEFAULT FALSE,
    schedule_expr VARCHAR(120),
    timezone VARCHAR(64) NOT NULL DEFAULT 'America/Bogota',
    retries INT NOT NULL DEFAULT 2,
    paused BOOLEAN NOT NULL DEFAULT FALSE,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    version INT NOT NULL DEFAULT 1,
    last_run_at TIMESTAMP NULL,
    created_by VARCHAR(150) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_auto_org ON automatizaciones (organizacion_id);

CREATE TABLE IF NOT EXISTS ejecuciones_automatizacion (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    automation_id VARCHAR(64) NOT NULL,
    rule_version INT NOT NULL DEFAULT 1,
    status VARCHAR(32) NOT NULL,
    attempt INT NOT NULL DEFAULT 1,
    event_type VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(128),
    payload_json TEXT,
    output TEXT,
    error TEXT,
    started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP NULL
);
CREATE INDEX IF NOT EXISTS idx_auto_run_org ON ejecuciones_automatizacion (organizacion_id, started_at DESC);

CREATE TABLE IF NOT EXISTS aprobaciones (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    automation_id VARCHAR(64) NOT NULL,
    run_id VARCHAR(64),
    action VARCHAR(300) NOT NULL,
    payload_redacted TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    requested_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NULL,
    decided_by VARCHAR(150),
    decided_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_aprobaciones_org ON aprobaciones (organizacion_id, status);

-- INT-01..03: Integrations & Webhooks
CREATE TABLE IF NOT EXISTS integraciones (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    kind VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    endpoint VARCHAR(500),
    account_label VARCHAR(200),
    secret_encrypted VARCHAR(512),
    secret_configured BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL DEFAULT 'pending_configuration',
    last_checked_at TIMESTAMP NULL,
    last_error_redacted VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_integraciones_org ON integraciones (organizacion_id);

CREATE TABLE IF NOT EXISTS eventos_webhook (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    direction VARCHAR(16) NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    payload_json TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'received',
    attempts INT NOT NULL DEFAULT 1,
    last_error VARCHAR(500),
    correlation_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_webhook_org_event UNIQUE (organizacion_id, event_id, direction)
);
CREATE INDEX IF NOT EXISTS idx_webhook_org ON eventos_webhook (organizacion_id);

-- ECO-01..06: Modular App Connections & Transactional Outbox/Inbox
CREATE TABLE IF NOT EXISTS conexiones_apps (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    product_key VARCHAR(64) NOT NULL,
    product_version VARCHAR(32) NOT NULL DEFAULT '1.0.0',
    scopes VARCHAR(500) NOT NULL DEFAULT 'events:read',
    status VARCHAR(32) NOT NULL DEFAULT 'active',
    secret_hash VARCHAR(128) NOT NULL,
    previous_secret_hash VARCHAR(128),
    standalone_mode BOOLEAN NOT NULL DEFAULT FALSE,
    last_success_at TIMESTAMP NULL,
    last_error_redacted VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_app_conn_org_prod UNIQUE (organizacion_id, product_key)
);
CREATE INDEX IF NOT EXISTS idx_app_conn_org ON conexiones_apps (organizacion_id);

CREATE TABLE IF NOT EXISTS eventos_ecosistema (
    id VARCHAR(64) PRIMARY KEY,
    organizacion_id VARCHAR(64) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    channel VARCHAR(16) NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    schema_version VARCHAR(16) NOT NULL DEFAULT '1.0',
    source VARCHAR(64) NOT NULL,
    resource_id VARCHAR(64),
    correlation_id VARCHAR(64),
    payload_json TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'pending',
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMP NULL,
    CONSTRAINT uk_eco_event_dedup UNIQUE (organizacion_id, event_id, channel)
);
CREATE INDEX IF NOT EXISTS idx_eco_events_org ON eventos_ecosistema (organizacion_id, channel, status);
