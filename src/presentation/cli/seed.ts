import { eq, inArray, sql } from "drizzle-orm";
import { hashPassword, normalizeEmail } from "../../core/application/auth/auth.js";
import type { Db } from "../../infrastructure/db/client.js";
import * as t from "../../infrastructure/db/schema.js";
import { buildLead } from "../../core/application/crm/crm.js";
import { provisionOrganization } from "../../core/application/platform/provisioning.js";

export const DEMO_ORG_ID = "org_veltrix";
export const DEMO_USER_ID = "usr_owner";
const daysFromNow = (days: number) => new Date(Date.now() + days * 86400000).toISOString().slice(0, 10);

/** Crea la organización de demostración con datos de ejemplo. No hace nada si ya existe. */
export async function seedDemo(db: Db, credentials: { email: string; password: string }) {
  const [existing] = await db.select({ id: t.organizations.id }).from(t.organizations).where(eq(t.organizations.id, DEMO_ORG_ID)).limit(1);
  if (existing) return false;
  return db.transaction(async (tx) => {
    const d = tx as unknown as Db;
    // Con varias copias de la API arrancando a la vez, solo una crea la demo: las demás esperan este candado
    // (se suelta al terminar la transacción) y, al ver que ya existe, no hacen nada.
    await d.execute(sql`select pg_advisory_xact_lock(726584)`);
    const [created] = await d.select({ id: t.organizations.id }).from(t.organizations).where(eq(t.organizations.id, DEMO_ORG_ID)).limit(1);
    if (created) return false;
    const org = DEMO_ORG_ID;
    await d.insert(t.organizations).values({ id: org, name: "Veltrix Studio", plan: "pro" });
    await d.insert(t.users).values({ id: DEMO_USER_ID, organizationId: org, email: normalizeEmail(credentials.email), name: "Diego Jiménez", role: "owner", passwordHash: await hashPassword(credentials.password), emailVerifiedAt: new Date().toISOString() });
    await d.insert(t.workspaces).values({ id: "wsp_default", organizationId: org, name: "Operación principal" });
    await d.insert(t.teams).values({ id: "team_operations", organizationId: org, name: "Operaciones" });
    await provisionOrganization(d, org, { id: DEMO_USER_ID, name: "Diego Jiménez" });
    const agentRows = await d.select({ id: t.agents.id, name: t.agents.name }).from(t.agents).where(eq(t.agents.organizationId, org));
    const activeNames = ["Director Operativo", "Agente de Leads", "Agente Comercial", "Agente Financiero", "Agente de Reportes"];
    await d.update(t.agents).set({ status: "active", successRate: 98.7, consumption: 1240 }).where(inArray(t.agents.id, agentRows.filter((a) => activeNames.includes(a.name)).map((a) => a.id)));
    await d.update(t.teamMembers).set({ role: "Director", availability: 80, activeTasks: 4, objective: "Reducir tiempos operativos" }).where(eq(t.teamMembers.id, DEMO_USER_ID));

    const lead = { ...buildLead(org, { name: "Mariana Torres", email: "mariana@atlas.co", company: "Atlas Labs", source: "Sitio web", campaign: "Q4 Operaciones" }), id: "lead_mariana" };
    const lead2 = { ...buildLead(org, { name: "Julián Rojas", email: "julian@nortesur.com", company: "Norte Sur Logística", source: "Referido" }), id: "lead_julian", stage: "contacted" as const };
    await d.insert(t.leads).values([lead, lead2]);
    await d.insert(t.activities).values({ id: "act_1", leadId: lead.id, type: "email", body: "Envió información del proyecto" });
    await d.insert(t.companies).values([{ id: "company_atlas", organizationId: org, name: "Atlas Labs" }, { id: "company_nortesur", organizationId: org, name: "Norte Sur Logística" }]);
    await d.insert(t.opportunities).values([
      { id: "opp_atlas", organizationId: org, leadId: lead.id, companyId: "company_atlas", name: "Atlas Labs · Operación", stage: "won", value: 12_850_000, probability: 100 },
      { id: "opp_nortesur", organizationId: org, leadId: lead2.id, companyId: "company_nortesur", name: "Norte Sur · Automatización de despachos", stage: "proposal", value: 18_400_000, probability: 55 },
      { id: "opp_bioandes", organizationId: org, companyId: null, name: "BioAndes · Tablero financiero", stage: "negotiation", value: 29_800_000, probability: 70 }
    ]);

    await d.insert(t.projects).values({ id: "project_atlas", organizationId: org, opportunityId: "opp_atlas", clientName: "Atlas Labs", name: "Operación Atlas", status: "active", dueDate: daysFromNow(22), ownerId: DEMO_USER_ID });
    await d.insert(t.tasks).values([
      { id: "task_atlas_1", projectId: "project_atlas", title: "Reunión de descubrimiento", status: "done", priority: "high" },
      { id: "task_atlas_2", projectId: "project_atlas", title: "Definir alcance y entregables", status: "in_progress", priority: "high", dependencyIds: ["task_atlas_1"], dueDate: daysFromNow(4) },
      { id: "task_atlas_3", projectId: "project_atlas", title: "Mapa de procesos actual", status: "todo", priority: "medium", dueDate: daysFromNow(10) }
    ]);
    await d.insert(t.deliverables).values({ id: "deliverable_atlas_1", projectId: "project_atlas", name: "Mapa de procesos", status: "in_review" });
    await d.insert(t.risks).values({ id: "risk_atlas_1", projectId: "project_atlas", title: "Datos de entrada incompletos", severity: "medium", mitigation: "Solicitar información al cliente antes del viernes" });

    await d.insert(t.incomes).values([
      { id: "income_1", organizationId: org, description: "Implementación Atlas · anticipo", amount: 7_710_000, source: "confirmed", clientName: "Atlas Labs", projectId: "project_atlas", service: "Operaciones", date: daysFromNow(-20) },
      { id: "income_2", organizationId: org, description: "Implementación Atlas · hito 1", amount: 5_140_000, source: "confirmed", clientName: "Atlas Labs", projectId: "project_atlas", service: "Operaciones", date: daysFromNow(-6) },
      { id: "income_3", organizationId: org, description: "Soporte mensual Atlas", amount: 2_400_000, source: "estimated", clientName: "Atlas Labs", date: daysFromNow(12) }
    ]);
    await d.insert(t.expenses).values([
      { id: "expense_1", organizationId: org, description: "Servicios de infraestructura", amount: 1_850_000, category: "Infraestructura", source: "confirmed", vendor: "Cloud Provider", date: daysFromNow(-8) },
      { id: "expense_2", organizationId: org, description: "Licencias de herramientas", amount: 420_000, category: "Software", source: "projected", vendor: "Tools Co", date: daysFromNow(5) }
    ]);
    await d.insert(t.invoices).values([
      { id: "invoice_1", organizationId: org, clientName: "Atlas Labs", amount: 7_710_000, status: "paid", dueDate: daysFromNow(-20) },
      { id: "invoice_2", organizationId: org, clientName: "Atlas Labs", amount: 5_140_000, status: "sent", dueDate: daysFromNow(9) }
    ]);
    const month = new Date().toISOString().slice(0, 7);
    await d.insert(t.budgets).values([{ id: "budget_infra", organizationId: org, category: "Infraestructura", amount: 3_000_000, period: month }, { id: "budget_software", organizationId: org, category: "Software", amount: 1_200_000, period: month }]);

    await d.insert(t.automations).values([
      { id: "auto_1", organizationId: org, name: "Lead nuevo a seguimiento", trigger: "lead.created", conditions: ["score >= 60"], action: "crear actividad de seguimiento" },
      { id: "auto_2", organizationId: org, name: "Gasto mayor a $1M", trigger: "expense.created", conditions: ["amount > 1000000"], action: "solicitar aprobación de gasto", requiresApproval: true }
    ]);
    await d.insert(t.automationRuns).values({ id: "run_auto_2", organizationId: org, automationId: "auto_2", status: "waiting_approval" });
    await d.insert(t.approvals).values({ id: "approval_1", organizationId: org, automationId: "auto_2", runId: "run_auto_2", action: "Aprobar gasto de infraestructura" });

    await d.insert(t.meetings).values({ id: "meeting_1", organizationId: org, title: "Revisión semanal de operaciones", startsAt: new Date(Date.now() - 86400000).toISOString(), participants: ["Diego Jiménez", "Ana Torres"], notes: "Revisamos prioridades y bloqueos del proyecto Atlas.", decisions: ["Priorizar mapa de procesos", "Solicitar datos pendientes al cliente"], extractedTasks: [{ title: "Solicitar datos pendientes al cliente", assignee: "Diego Jiménez", status: "pending" }], files: ["agenda-semanal.pdf"], links: [], recording: { enabled: false, status: "not_configured" } });
    await d.insert(t.knowledgeDocuments).values({ id: "knowledge_1", organizationId: org, title: "Guía de operación Veltrix", content: "Los agentes deben explicar sus recomendaciones y solicitar aprobación para acciones sensibles.", source: "manual", tags: ["agentes", "operación"] });
    await d.insert(t.memories).values({ id: "memory_1", organizationId: org, title: "Criterio de aprobaciones", content: "Las acciones con impacto financiero requieren aprobación del propietario o dirección.", source: "meeting_1" });
    await d.insert(t.auditEvents).values([
      { id: "audit_seed_1", organizationId: org, actorId: DEMO_USER_ID, action: "lead.create", resource: "crm", createdAt: new Date(Date.now() - 12 * 60000).toISOString() },
      { id: "audit_seed_2", organizationId: org, actorId: DEMO_USER_ID, action: "income.create", resource: "finance", createdAt: new Date(Date.now() - 60 * 60000).toISOString() }
    ]);
    return true;
  });
}
