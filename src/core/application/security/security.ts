import { desc, eq, inArray, sql } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import * as schema from "../../../infrastructure/db/schema.js";
import { agents, auditEvents, automations, organizations, users } from "../../../infrastructure/db/schema.js";
import { newId } from "../../domain/common/ids.js";

export type Plan = "starter" | "pro" | "enterprise";
export type AuditEvent = typeof auditEvents.$inferSelect;
export type Usage = { plan: Plan; members: number; agents: number; automations: number; storageMb: number };
export const planLimits: Record<Plan, { members: number; agents: number; automations: number; storageMb: number }> = { starter: { members: 5, agents: 10, automations: 5, storageMb: 500 }, pro: { members: 25, agents: 25, automations: 100, storageMb: 5000 }, enterprise: { members: 9999, agents: 9999, automations: 9999, storageMb: 100000 } };

export async function recordAudit(db: Db, event: { organizationId: string; actorId: string; action: string; resource: string; metadata?: Record<string, string> }) {
  const [audit] = await db.insert(auditEvents).values({ id: newId("audit"), metadata: {}, ...event }).returning();
  return audit;
}

export const listAudit = (db: Db, organizationId: string, limit = 200) =>
  db.select().from(auditEvents).where(eq(auditEvents.organizationId, organizationId)).orderBy(desc(auditEvents.createdAt)).limit(limit);

const count = (db: Db, table: typeof users | typeof agents | typeof automations, organizationId: string) =>
  db.select({ value: sql<number>`count(*)::int` }).from(table).where(eq(table.organizationId, organizationId)).then(([row]) => row?.value ?? 0);

export async function getUsage(db: Db, organizationId: string): Promise<Usage | null> {
  const [organization] = await db.select({ plan: organizations.plan }).from(organizations).where(eq(organizations.id, organizationId)).limit(1);
  if (!organization) return null;
  const [members, agentCount, automationCount] = await Promise.all([count(db, users, organizationId), count(db, agents, organizationId), count(db, automations, organizationId)]);
  return { plan: organization.plan, members, agents: agentCount, automations: automationCount, storageMb: 0 };
}

export function withinLimit(usage: Usage | null, resource: "members" | "agents" | "automations" | "storageMb") {
  return usage ? usage[resource] < planLimits[usage.plan][resource] : false;
}

export function redactSecrets(value: unknown): unknown { if (Array.isArray(value)) return value.map(redactSecrets); if (value && typeof value === "object") return Object.fromEntries(Object.entries(value).filter(([key]) => !/(password|secret|token|api.?key)/i.test(key)).map(([key, item]) => [key, redactSecrets(item)])); return value; }

/** Tablas que entran en la exportación completa (derecho de acceso y portabilidad). */
const exportTables = {
  members: schema.users, workspaces: schema.workspaces, teams: schema.teams, invitations: schema.invitations, consents: schema.consents,
  leads: schema.leads, companies: schema.companies, contacts: schema.contacts, opportunities: schema.opportunities,
  projects: schema.projects, teamMembers: schema.teamMembers,
  incomes: schema.incomes, expenses: schema.expenses, invoices: schema.invoices, budgets: schema.budgets,
  agents: schema.agents, agentRuns: schema.agentRuns, automations: schema.automations, automationRuns: schema.automationRuns, approvals: schema.approvals,
  integrations: schema.integrations, meetings: schema.meetings, knowledgeDocuments: schema.knowledgeDocuments, memories: schema.memories, auditEvents: schema.auditEvents
} as const;

/** Todos los datos de la organización en JSON, sin contraseñas, secretos ni tokens. */
export async function exportOrganizationData(db: Db, organizationId: string) {
  const [organization] = await db.select().from(organizations).where(eq(organizations.id, organizationId)).limit(1);
  const entries = await Promise.all(Object.entries(exportTables).map(async ([name, table]) =>
    [name, await db.select().from(table as typeof schema.leads).where(eq((table as typeof schema.leads).organizationId, organizationId))] as const));
  // Actividades, tareas, entregables y riesgos cuelgan de un cliente potencial o de un proyecto, no de la organización.
  const ids = (name: string) => (entries.find(([key]) => key === name)?.[1] ?? []).map((row) => row.id);
  const leadIds = ids("leads"), projectIds = ids("projects");
  const children = await Promise.all([
    leadIds.length ? db.select().from(schema.activities).where(inArray(schema.activities.leadId, leadIds)) : [],
    projectIds.length ? db.select().from(schema.tasks).where(inArray(schema.tasks.projectId, projectIds)) : [],
    projectIds.length ? db.select().from(schema.deliverables).where(inArray(schema.deliverables.projectId, projectIds)) : [],
    projectIds.length ? db.select().from(schema.risks).where(inArray(schema.risks.projectId, projectIds)) : []
  ]);
  (["activities", "tasks", "deliverables", "risks"] as const).forEach((name, index) => entries.push([name, children[index] as never]));
  const usage = await getUsage(db, organizationId);
  return redactSecrets({ format: "veltrix-export-v2", exportedAt: new Date().toISOString(), organization, usage, data: Object.fromEntries(entries) });
}
