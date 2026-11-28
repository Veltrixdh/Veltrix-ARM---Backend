import { sql } from "drizzle-orm";
import { boolean, customType, date, index, integer, jsonb, numeric, pgTable, real, text, timestamp, uniqueIndex } from "drizzle-orm/pg-core";
import { decrypt, encrypt, isEncrypted } from "../security/crypto-box.js";

const createdAt = () => timestamp("created_at", { withTimezone: true, mode: "string" }).notNull().defaultNow();
const money = (name: string) => numeric(name, { precision: 16, scale: 2, mode: "number" }).notNull();
const orgRef = () => text("organization_id").notNull().references(() => organizations.id, { onDelete: "cascade" });
const list = (name: string) => jsonb(name).$type<string[]>().notNull().default([]);

// ── Cifrado por campo (AES-256-GCM con DATA_ENCRYPTION_KEY) ─────────────
// Texto libre con datos de terceros que no se busca desde SQL: se cifra al escribir y se descifra al leer, así que
// un volcado o una copia de la base no lo deja legible. Lo que se busca o filtra (nombres, correos, notas de reuniones,
// documentos de conocimiento) queda en claro; lo protegen RLS, TLS y el cifrado del disco del proveedor.
// Los valores escritos antes de este cambio siguen legibles y el mantenimiento los cifra (field-encryption.ts).
const encryptedText = customType<{ data: string; driverData: string }>({
  dataType: () => "text",
  toDriver: (value) => encrypt(value),
  fromDriver: (value) => isEncrypted(value) ? decrypt(value) : value
});
/** JSON cifrado. La lista vacía se guarda en claro ('[]') para que el mantenimiento la reconozca sin descifrar. */
const encryptedJson = <T>(name: string) => customType<{ data: T; driverData: string }>({
  dataType: () => "text",
  toDriver: (value) => { const json = JSON.stringify(value); return json === "[]" ? json : encrypt(json); },
  fromDriver: (value) => JSON.parse(isEncrypted(value) ? decrypt(value) : value) as T
})(name);

// ── Organización y acceso ────────────────────────────────────────────────
export const organizations = pgTable("organizations", {
  id: text("id").primaryKey(),
  name: text("name").notNull(),
  plan: text("plan").$type<"starter" | "pro" | "enterprise">().notNull().default("starter"),
  /** Módulos contratados (ver modules.ts). null = todos. Los cambia solo un administrador de la plataforma. */
  modules: jsonb("modules").$type<string[] | null>(),
  /** Fecha en la que se borrará la organización con todos sus datos (el propietario lo pidió y puede cancelarlo antes). */
  deletionScheduledFor: timestamp("deletion_scheduled_for", { withTimezone: true, mode: "string" }),
  createdAt: createdAt()
});

export const users = pgTable("users", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  email: text("email").notNull(),
  name: text("name").notNull(),
  role: text("role").$type<"owner" | "admin" | "director" | "finance" | "sales" | "operations" | "reader">().notNull(),
  passwordHash: text("password_hash").notNull(),
  /** null mientras la persona no confirme su correo: no puede iniciar sesión. */
  emailVerifiedAt: timestamp("email_verified_at", { withTimezone: true, mode: "string" }),
  /** Secreto TOTP cifrado con DATA_ENCRYPTION_KEY. Solo cuenta si totpEnabledAt tiene fecha. */
  totpSecret: text("totp_secret"),
  totpEnabledAt: timestamp("totp_enabled_at", { withTimezone: true, mode: "string" }),
  /** Último intervalo de 30 s aceptado: impide reutilizar el mismo código. */
  totpLastStep: integer("totp_last_step"),
  failedLogins: integer("failed_logins").notNull().default(0),
  lockedUntil: timestamp("locked_until", { withTimezone: true, mode: "date" }),
  createdAt: createdAt()
}, (t) => [uniqueIndex("users_email_unique").on(t.email), index("users_org_idx").on(t.organizationId)]);

export const sessions = pgTable("sessions", {
  tokenHash: text("token_hash").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  expiresAt: timestamp("expires_at", { withTimezone: true, mode: "date" }).notNull(),
  /** Desde dónde se abrió (para la lista de sesiones activas y el aviso de inicio desde un equipo nuevo). */
  ip: text("ip"),
  userAgent: text("user_agent"),
  createdAt: createdAt()
}, (t) => [index("sessions_user_idx").on(t.userId), index("sessions_expires_idx").on(t.expiresAt)]);

export const workspaces = pgTable("workspaces", { id: text("id").primaryKey(), organizationId: orgRef(), name: text("name").notNull() }, (t) => [index("workspaces_org_idx").on(t.organizationId)]);
export const teams = pgTable("teams", { id: text("id").primaryKey(), organizationId: orgRef(), name: text("name").notNull() }, (t) => [index("teams_org_idx").on(t.organizationId)]);

export const invitations = pgTable("invitations", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  email: text("email").notNull(),
  role: text("role").$type<"admin" | "director" | "finance" | "sales" | "operations" | "reader">().notNull(),
  tokenHash: text("token_hash").notNull(),
  invitedBy: text("invited_by").references(() => users.id, { onDelete: "set null" }),
  expiresAt: timestamp("expires_at", { withTimezone: true, mode: "date" }).notNull(),
  acceptedAt: timestamp("accepted_at", { withTimezone: true, mode: "string" }),
  createdAt: createdAt()
}, (t) => [uniqueIndex("invitations_token_unique").on(t.tokenHash), index("invitations_org_idx").on(t.organizationId)]);

export const passwordResets = pgTable("password_resets", {
  tokenHash: text("token_hash").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  expiresAt: timestamp("expires_at", { withTimezone: true, mode: "date" }).notNull(),
  usedAt: timestamp("used_at", { withTimezone: true, mode: "string" }),
  createdAt: createdAt()
});

export const oauthAccounts = pgTable("oauth_accounts", {
  id: text("id").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  provider: text("provider").notNull(),
  providerAccountId: text("provider_account_id").notNull(),
  email: text("email").notNull(),
  createdAt: createdAt()
}, (t) => [
  uniqueIndex("oauth_accounts_provider_uid_unique").on(t.provider, t.providerAccountId),
  index("oauth_accounts_user_idx").on(t.userId),
  index("oauth_accounts_email_idx").on(t.email)
]);

export const emailVerifications = pgTable("email_verifications", {
  tokenHash: text("token_hash").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  expiresAt: timestamp("expires_at", { withTimezone: true, mode: "date" }).notNull(),
  usedAt: timestamp("used_at", { withTimezone: true, mode: "string" }),
  createdAt: createdAt()
}, (t) => [index("email_verifications_user_idx").on(t.userId)]);

/** Segundo paso del inicio de sesión: la contraseña ya fue correcta y falta el código del autenticador. */
export const mfaChallenges = pgTable("mfa_challenges", {
  tokenHash: text("token_hash").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  attempts: integer("attempts").notNull().default(0),
  expiresAt: timestamp("expires_at", { withTimezone: true, mode: "date" }).notNull()
}, (t) => [index("mfa_challenges_user_idx").on(t.userId)]);

/** Códigos de respaldo de un solo uso (se guarda solo su hash). */
export const mfaBackupCodes = pgTable("mfa_backup_codes", {
  id: text("id").primaryKey(),
  userId: text("user_id").notNull().references(() => users.id, { onDelete: "cascade" }),
  codeHash: text("code_hash").notNull(),
  usedAt: timestamp("used_at", { withTimezone: true, mode: "string" })
}, (t) => [index("mfa_backup_codes_user_idx").on(t.userId)]);

/** Prueba de la autorización de tratamiento de datos y de la aceptación de los términos (Ley 1581 de 2012, art. 9). */
export const consents = pgTable("consents", {
  id: text("id").primaryKey(),
  userId: text("user_id").notNull(),
  organizationId: text("organization_id").notNull(),
  email: text("email").notNull(),
  document: text("document").$type<"terms" | "privacy">().notNull(),
  version: text("version").notNull(),
  ip: text("ip").notNull(),
  userAgent: text("user_agent").notNull().default(""),
  acceptedAt: createdAt()
}, (t) => [index("consents_user_idx").on(t.userId)]);

export const auditEvents = pgTable("audit_events", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  actorId: text("actor_id").notNull(),
  action: text("action").notNull(),
  resource: text("resource").notNull(),
  metadata: jsonb("metadata").$type<Record<string, string>>().notNull().default({}),
  createdAt: createdAt()
}, (t) => [index("audit_org_created_idx").on(t.organizationId, t.createdAt)]);

// ── CRM ──────────────────────────────────────────────────────────────────
export const leads = pgTable("leads", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  name: text("name").notNull(),
  email: text("email").notNull(),
  company: text("company").notNull(),
  source: text("source").notNull(),
  campaign: text("campaign"),
  stage: text("stage").$type<"new" | "qualified" | "contacted" | "proposal" | "won" | "lost">().notNull().default("new"),
  score: integer("score").notNull(),
  scoreReasons: list("score_reasons"),
  nextAction: text("next_action").notNull(),
  tags: list("tags"),
  customFields: jsonb("custom_fields").$type<Record<string, string>>().notNull().default({}),
  createdAt: createdAt()
}, (t) => [index("leads_org_idx").on(t.organizationId, t.stage), index("leads_org_created_idx").on(t.organizationId, t.createdAt),
  // Detección de duplicados al crear un lead (mismo correo o misma empresa, sin distinguir mayúsculas).
  index("leads_org_email_idx").on(t.organizationId, sql`lower(${t.email})`), index("leads_org_company_idx").on(t.organizationId, sql`lower(${t.company})`)]);

export const activities = pgTable("activities", {
  id: text("id").primaryKey(),
  leadId: text("lead_id").notNull().references(() => leads.id, { onDelete: "cascade" }),
  type: text("type").$type<"email" | "call" | "note">().notNull(),
  body: encryptedText("body").notNull(),
  createdAt: createdAt()
}, (t) => [index("activities_lead_idx").on(t.leadId)]);

export const companies = pgTable("companies", { id: text("id").primaryKey(), organizationId: orgRef(), name: text("name").notNull() }, (t) => [index("companies_org_idx").on(t.organizationId)]);

export const contacts = pgTable("contacts", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  leadId: text("lead_id").references(() => leads.id, { onDelete: "set null" }),
  name: text("name").notNull(),
  email: text("email").notNull(),
  companyId: text("company_id").references(() => companies.id, { onDelete: "set null" })
}, (t) => [index("contacts_org_idx").on(t.organizationId)]);

export const opportunities = pgTable("opportunities", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  leadId: text("lead_id").references(() => leads.id, { onDelete: "set null" }),
  companyId: text("company_id").references(() => companies.id, { onDelete: "set null" }),
  name: text("name").notNull(),
  stage: text("stage").$type<"discovery" | "proposal" | "negotiation" | "won" | "lost">().notNull().default("discovery"),
  value: money("value").default(0),
  probability: integer("probability").notNull().default(20),
  lossReason: text("loss_reason"),
  createdAt: createdAt()
}, (t) => [index("opportunities_org_idx").on(t.organizationId, t.stage), index("opportunities_org_created_idx").on(t.organizationId, t.createdAt)]);

// ── Proyectos y personal ─────────────────────────────────────────────────
export const projects = pgTable("projects", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  opportunityId: text("opportunity_id").references(() => opportunities.id, { onDelete: "set null" }),
  clientName: text("client_name").notNull(),
  name: text("name").notNull(),
  status: text("status").$type<"planning" | "active" | "blocked" | "completed">().notNull().default("planning"),
  dueDate: date("due_date", { mode: "string" }).notNull(),
  ownerId: text("owner_id").references(() => users.id, { onDelete: "set null" }),
  createdAt: createdAt()
}, (t) => [index("projects_org_idx").on(t.organizationId, t.status), index("projects_org_created_idx").on(t.organizationId, t.createdAt), uniqueIndex("projects_opportunity_unique").on(t.opportunityId)]);

export const tasks = pgTable("tasks", {
  id: text("id").primaryKey(),
  projectId: text("project_id").notNull().references(() => projects.id, { onDelete: "cascade" }),
  title: text("title").notNull(),
  status: text("status").$type<"todo" | "in_progress" | "review" | "done">().notNull().default("todo"),
  priority: text("priority").$type<"low" | "medium" | "high">().notNull().default("medium"),
  assigneeId: text("assignee_id").references(() => users.id, { onDelete: "set null" }),
  dueDate: date("due_date", { mode: "string" }),
  parentTaskId: text("parent_task_id"),
  dependencyIds: list("dependency_ids"),
  createdAt: createdAt()
}, (t) => [index("tasks_project_idx").on(t.projectId)]);

export const deliverables = pgTable("deliverables", {
  id: text("id").primaryKey(),
  projectId: text("project_id").notNull().references(() => projects.id, { onDelete: "cascade" }),
  name: text("name").notNull(),
  status: text("status").$type<"pending" | "in_review" | "approved" | "rejected">().notNull().default("pending")
}, (t) => [index("deliverables_project_idx").on(t.projectId)]);

export const risks = pgTable("risks", {
  id: text("id").primaryKey(),
  projectId: text("project_id").notNull().references(() => projects.id, { onDelete: "cascade" }),
  title: text("title").notNull(),
  severity: text("severity").$type<"low" | "medium" | "high">().notNull(),
  mitigation: text("mitigation").notNull()
}, (t) => [index("risks_project_idx").on(t.projectId)]);

export const teamMembers = pgTable("team_members", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  name: text("name").notNull(),
  role: text("role").notNull(),
  team: text("team").notNull(),
  availability: integer("availability").notNull().default(100),
  activeTasks: integer("active_tasks").notNull().default(0),
  objective: text("objective")
}, (t) => [index("team_members_org_idx").on(t.organizationId)]);

// ── Finanzas ─────────────────────────────────────────────────────────────
type FinancialSource = "confirmed" | "estimated" | "projected";
export const incomes = pgTable("incomes", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  description: text("description").notNull(),
  amount: money("amount"),
  source: text("source").$type<FinancialSource>().notNull(),
  clientName: text("client_name"),
  projectId: text("project_id").references(() => projects.id, { onDelete: "set null" }),
  service: text("service"),
  date: date("date", { mode: "string" }).notNull()
}, (t) => [index("incomes_org_date_idx").on(t.organizationId, t.date)]);

export const expenses = pgTable("expenses", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  description: text("description").notNull(),
  amount: money("amount"),
  category: text("category").notNull(),
  source: text("source").$type<FinancialSource>().notNull(),
  vendor: text("vendor"),
  projectId: text("project_id").references(() => projects.id, { onDelete: "set null" }),
  date: date("date", { mode: "string" }).notNull()
}, (t) => [index("expenses_org_date_idx").on(t.organizationId, t.date)]);

export const invoices = pgTable("invoices", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  clientName: text("client_name").notNull(),
  amount: money("amount"),
  status: text("status").$type<"draft" | "sent" | "paid" | "overdue">().notNull().default("draft"),
  dueDate: date("due_date", { mode: "string" }).notNull()
}, (t) => [index("invoices_org_idx").on(t.organizationId, t.status), index("invoices_org_due_idx").on(t.organizationId, t.dueDate)]);

export const budgets = pgTable("budgets", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  category: text("category").notNull(),
  amount: money("amount"),
  period: text("period").notNull()
}, (t) => [index("budgets_org_idx").on(t.organizationId)]);

// ── Agentes y automatizaciones ───────────────────────────────────────────
/** Paso visible de una ejecución: lo que el agente pensó, consultó, propuso o hizo. */
export type RunStep = { kind: "tool" | "text" | "approval" | "suggestion" | "error" | "info"; title: string; detail?: string; tool?: string; input?: unknown; output?: unknown; at: string };
/** Acción sensible pendiente de revisión humana dentro de una ejecución. */
export type PendingAction = { toolUseId: string; tool: string; input: Record<string, unknown>; summary: string };
type RunStatus = "suggested" | "waiting_approval" | "approved" | "queued" | "running" | "completed" | "failed" | "cancelled";
export const agents = pgTable("agents", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  name: text("name").notNull(),
  area: text("area").notNull(),
  objective: text("objective").notNull(),
  status: text("status").$type<"active" | "paused" | "review" | "error">().notNull().default("review"),
  autonomy: text("autonomy").$type<"suggest" | "approval_required" | "supervised" | "automatic">().notNull().default("approval_required"),
  tools: list("tools"),
  sources: list("sources"),
  lastRunAt: timestamp("last_run_at", { withTimezone: true, mode: "string" }),
  nextRunAt: timestamp("next_run_at", { withTimezone: true, mode: "string" }),
  successRate: real("success_rate").notNull().default(0),
  consumption: integer("consumption").notNull().default(0),
  errorCount: integer("error_count").notNull().default(0),
  configurable: boolean("configurable").notNull().default(true),
  createdAt: createdAt()
}, (t) => [index("agents_org_idx").on(t.organizationId)]);

export const agentRuns = pgTable("agent_runs", {
  id: text("id").primaryKey(),
  agentId: text("agent_id").notNull().references(() => agents.id, { onDelete: "cascade" }),
  organizationId: orgRef(),
  status: text("status").$type<RunStatus>().notNull(),
  input: encryptedText("input").notNull(),
  output: encryptedText("output"),
  error: text("error"),
  reviewedBy: text("reviewed_by"),
  /** "claude" si corrió con la API de Anthropic, "simulado" si no hay clave configurada. */
  mode: text("mode").$type<"claude" | "simulado">().notNull().default("simulado"),
  model: text("model"),
  trigger: text("trigger").notNull().default("manual"),
  steps: jsonb("steps").$type<RunStep[]>().notNull().default([]),
  /** Conversación completa (incluye bloques de razonamiento) para reanudar tras una aprobación. */
  transcript: encryptedJson<unknown[]>("transcript").notNull().default(sql`'[]'`),
  pendingAction: jsonb("pending_action").$type<PendingAction | null>(),
  /** Con AGENT_EXECUTION=queue: la decisión de una persona que el trabajador debe aplicar al retomar (cifrada). */
  resume: encryptedJson<Record<string, unknown> | null>("resume"),
  inputTokens: integer("input_tokens").notNull().default(0),
  outputTokens: integer("output_tokens").notNull().default(0),
  startedAt: timestamp("started_at", { withTimezone: true, mode: "string" }).notNull().defaultNow(),
  /** Señal de vida de la copia de la API que ejecuta la ejecución: si deja de latir, otra copia la da por interrumpida. */
  heartbeatAt: timestamp("heartbeat_at", { withTimezone: true, mode: "string" }).defaultNow(),
  completedAt: timestamp("completed_at", { withTimezone: true, mode: "string" })
}, (t) => [index("agent_runs_agent_idx").on(t.agentId), index("agent_runs_org_status_idx").on(t.organizationId, t.status), index("agent_runs_org_started_idx").on(t.organizationId, t.startedAt),
  // La cola de ejecuciones (AGENT_EXECUTION=queue): los trabajadores toman la más antigua.
  index("agent_runs_queue_idx").on(t.startedAt).where(sql`${t.status} = 'queued'`)]);

export const automations = pgTable("automations", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  name: text("name").notNull(),
  trigger: text("trigger").notNull(),
  conditions: list("conditions"),
  action: text("action").notNull(),
  requiresApproval: boolean("requires_approval").notNull().default(false),
  schedule: text("schedule"),
  retries: integer("retries").notNull().default(2),
  paused: boolean("paused").notNull().default(false),
  lastRunAt: timestamp("last_run_at", { withTimezone: true, mode: "string" }),
  createdAt: createdAt()
}, (t) => [index("automations_org_idx").on(t.organizationId), index("automations_org_trigger_idx").on(t.organizationId, t.trigger)]);

export const automationRuns = pgTable("automation_runs", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  automationId: text("automation_id").notNull().references(() => automations.id, { onDelete: "cascade" }),
  status: text("status").$type<RunStatus>().notNull(),
  attempt: integer("attempt").notNull().default(1),
  startedAt: timestamp("started_at", { withTimezone: true, mode: "string" }).notNull().defaultNow(),
  completedAt: timestamp("completed_at", { withTimezone: true, mode: "string" }),
  error: text("error"),
  /** Evento que la disparó (lead.created, manual, programada…) y los datos que llegaron con él. */
  event: text("event").notNull().default("manual"),
  payload: jsonb("payload").$type<Record<string, unknown>>().notNull().default({}),
  output: text("output")
}, (t) => [index("automation_runs_org_idx").on(t.organizationId)]);

export const approvals = pgTable("approvals", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  automationId: text("automation_id").notNull().references(() => automations.id, { onDelete: "cascade" }),
  runId: text("run_id").references(() => automationRuns.id, { onDelete: "cascade" }),
  action: text("action").notNull(),
  status: text("status").$type<"pending" | "approved" | "rejected">().notNull().default("pending"),
  requestedAt: timestamp("requested_at", { withTimezone: true, mode: "string" }).notNull().defaultNow(),
  reviewedAt: timestamp("reviewed_at", { withTimezone: true, mode: "string" }),
  reviewedBy: text("reviewed_by")
}, (t) => [index("approvals_org_status_idx").on(t.organizationId, t.status)]);

// ── Integraciones, conocimiento e inteligencia ───────────────────────────
export const integrations = pgTable("integrations", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  kind: text("kind").$type<"api" | "webhook" | "whatsapp" | "email" | "calendar" | "excel" | "csv">().notNull(),
  name: text("name").notNull(),
  status: text("status").$type<"connected" | "disconnected" | "error" | "pending_configuration">().notNull().default("pending_configuration"),
  lastCheckedAt: timestamp("last_checked_at", { withTimezone: true, mode: "string" }),
  endpoint: text("endpoint"),
  accountLabel: text("account_label"),
  secretConfigured: boolean("secret_configured").notNull().default(false)
}, (t) => [index("integrations_org_idx").on(t.organizationId)]);

export const meetings = pgTable("meetings", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  title: text("title").notNull(),
  startsAt: timestamp("starts_at", { withTimezone: true, mode: "string" }).notNull(),
  participants: list("participants"),
  notes: text("notes").notNull().default(""),
  decisions: list("decisions"),
  extractedTasks: jsonb("extracted_tasks").$type<{ title: string; assignee?: string; status: "pending" | "created" }[]>().notNull().default([]),
  files: list("files"),
  links: list("links"),
  recording: jsonb("recording").$type<{ enabled: boolean; provider?: string; status: "not_configured" | "ready" }>()
}, (t) => [index("meetings_org_idx").on(t.organizationId, t.startsAt)]);

export const knowledgeDocuments = pgTable("knowledge_documents", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  title: text("title").notNull(),
  content: text("content").notNull(),
  source: text("source").$type<"meeting" | "upload" | "manual">().notNull().default("manual"),
  tags: list("tags"),
  updatedAt: timestamp("updated_at", { withTimezone: true, mode: "string" }).notNull().defaultNow()
}, (t) => [index("knowledge_org_idx").on(t.organizationId, t.updatedAt)]);
// Búsqueda de texto completo: la columna generada `search_vector` (tsvector en español de título y contenido) y su
// índice GIN `knowledge_search_idx` se crean a mano en la migración 0005. No se declaran aquí a propósito, para que
// `select()` no devuelva el vector en cada respuesta. PostgreSQL la recalcula sola al escribir.

/** Límites de intentos compartidos por todas las copias de la API (inicio de sesión, registro, recuperación). */
export const rateLimits = pgTable("rate_limits", {
  key: text("key").primaryKey(),
  count: integer("count").notNull(),
  resetAt: timestamp("reset_at", { withTimezone: true, mode: "string" }).notNull()
}, (t) => [index("rate_limits_reset_idx").on(t.resetAt)]);

export const memories = pgTable("memories", {
  id: text("id").primaryKey(),
  organizationId: orgRef(),
  title: text("title").notNull(),
  content: encryptedText("content").notNull(),
  source: text("source").notNull(),
  updatedAt: timestamp("updated_at", { withTimezone: true, mode: "string" }).notNull().defaultNow()
}, (t) => [index("memories_org_idx").on(t.organizationId)]);
