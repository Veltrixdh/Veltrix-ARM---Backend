import { and, desc, eq, gte, inArray, lt, sql } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { agentRuns, agents, approvals, auditEvents, automations, incomes, invoices, leads, opportunities, projects, users } from "../../../infrastructure/db/schema.js";
import { calculateHealthIndex } from "../intelligence/intelligence.js";

export type DashboardPeriod = "7d" | "30d" | "90d" | "ytd";
type Source = "confirmed" | "estimated";
export type DashboardSummary = {
  organizationId: string;
  period: DashboardPeriod;
  updatedAt: string;
  metrics: {
    revenue: { value: number; delta: number; source: Source };
    activeAgents: { value: number; delta: number; source: Source };
    pipeline: { value: number; delta: number; source: Source };
    operationalHealth: { value: number; delta: number; source: Source };
  };
  attention: { id: string; type: "approval" | "risk" | "follow-up"; title: string; impact: string; priority: "high" | "medium" }[];
  activity: { id: string; title: string; occurredAt: string; status: "success" | "pending" | "warning" }[];
};

const DAY = 86400000;
const money = new Intl.NumberFormat("es-CO", { style: "currency", currency: "COP", notation: "compact", maximumFractionDigits: 1 });

/** Rango del periodo actual y del anterior de la misma duración. */
export function periodRange(period: DashboardPeriod, now = new Date()) {
  const end = new Date(now.getTime() + DAY); // incluye hoy
  const start = period === "ytd" ? new Date(Date.UTC(now.getUTCFullYear(), 0, 1)) : new Date(end.getTime() - Number.parseInt(period, 10) * DAY);
  const length = end.getTime() - start.getTime();
  return { start, end, previousStart: new Date(start.getTime() - length) };
}

const isoDay = (date: Date) => date.toISOString().slice(0, 10);
/** Variación porcentual con un decimal; 100 % si antes era 0 y ahora hay valor. */
export function percentDelta(current: number, previous: number) {
  if (!previous) return current ? 100 : 0;
  return Math.round(((current - previous) / previous) * 1000) / 10;
}

const activityLabels: Record<string, string> = {
  "session.login": "inició sesión", "session.logout": "cerró sesión", "account.register": "creó la organización",
  "lead.create": "registró un lead", "lead.update": "actualizó un lead", "lead.delete": "eliminó un lead", "lead.convert": "convirtió un lead en oportunidad", "lead.activity": "registró una actividad comercial",
  "opportunity.update": "actualizó una oportunidad", "opportunity.delete": "eliminó una oportunidad",
  "project.create": "creó un proyecto", "project.update": "actualizó un proyecto", "project.delete": "eliminó un proyecto", "task.create": "creó una tarea", "task.update": "actualizó una tarea", "task.delete": "eliminó una tarea",
  "income.create": "registró un ingreso", "income.update": "editó un ingreso", "income.delete": "eliminó un ingreso", "expense.create": "registró un gasto", "expense.update": "editó un gasto", "expense.delete": "eliminó un gasto",
  "invoice.create": "creó una factura", "invoice.update": "actualizó una factura", "invoice.delete": "eliminó una factura",
  "agent.create": "creó un agente", "agent.update": "configuró un agente", "agent.delete": "eliminó un agente", "agent.run": "ejecutó un agente", "agent.run.approve": "aprobó una ejecución de agente", "agent.run.reject": "rechazó una ejecución de agente",
  "automation.create": "creó una automatización", "automation.update": "editó una automatización", "automation.delete": "eliminó una automatización", "automation.run": "ejecutó una automatización", "automation.test": "probó una automatización",
  "agent.run.completed": "terminó una ejecución", "agent.run.failed": "tuvo una ejecución fallida", "agent.run.suggested": "dejó sugerencias para revisar",
  "agent.tool.registrar_actividad_lead": "registró una actividad en un lead", "agent.tool.actualizar_etapa_lead": "movió un lead de etapa", "agent.tool.crear_tarea": "creó una tarea", "agent.tool.crear_documento": "guardó un informe",
  "automation.schedule": "ejecutó una automatización programada",
  "approval.approve": "aprobó una solicitud", "approval.reject": "rechazó una solicitud",
  "member.invite": "invitó a un miembro", "member.role": "cambió el rol de un miembro", "member.remove": "quitó a un miembro", "invitation.revoke": "canceló una invitación", "invitation.accept": "se unió a la organización",
  "organization.update": "actualizó la organización", "organization.export": "exportó los datos de la organización", "password.reset": "restableció su contraseña",
  "integration.configure": "configuró una integración", "integration.disconnect": "desconectó una integración",
  "knowledge.create": "añadió un documento", "knowledge.update": "editó un documento", "knowledge.delete": "eliminó un documento", "meeting.create": "registró una reunión", "meeting.update": "editó una reunión", "meeting.delete": "eliminó una reunión"
};

export async function getDashboardSummary(db: Db, organizationId: string, period: DashboardPeriod = "30d", now = new Date()): Promise<DashboardSummary> {
  const { start, end, previousStart } = periodRange(period, now);
  const sumIncome = (from: Date, to: Date) => db.select({ total: sql<number>`coalesce(sum(${incomes.amount}), 0)::float` }).from(incomes)
    .where(and(eq(incomes.organizationId, organizationId), eq(incomes.source, "confirmed"), gte(incomes.date, isoDay(from)), lt(incomes.date, isoDay(to)))).then(([row]) => row?.total ?? 0);
  const openStages = ["discovery", "proposal", "negotiation"] as const;
  const pipelineCreated = (from: Date, to: Date) => db.select({ total: sql<number>`coalesce(sum(${opportunities.value}), 0)::float` }).from(opportunities)
    .where(and(eq(opportunities.organizationId, organizationId), inArray(opportunities.stage, [...openStages]), gte(opportunities.createdAt, from.toISOString()), lt(opportunities.createdAt, to.toISOString()))).then(([row]) => row?.total ?? 0);

  const [revenue, previousRevenue, [pipeline], pipelineNow, pipelineBefore, [activeAgents], [activatedRecently], health, pendingApprovals, waitingRuns, blockedProjects, overdueInvoices, staleLeads, events] = await Promise.all([
    sumIncome(start, end), sumIncome(previousStart, start),
    db.select({ total: sql<number>`coalesce(sum(${opportunities.value}), 0)::float` }).from(opportunities).where(and(eq(opportunities.organizationId, organizationId), inArray(opportunities.stage, [...openStages]))),
    pipelineCreated(start, end), pipelineCreated(previousStart, start),
    db.select({ total: sql<number>`count(*)::int` }).from(agents).where(and(eq(agents.organizationId, organizationId), eq(agents.status, "active"))),
    db.select({ total: sql<number>`count(*)::int` }).from(agents).where(and(eq(agents.organizationId, organizationId), eq(agents.status, "active"), gte(agents.createdAt, start.toISOString()))),
    calculateHealthIndex(db, organizationId, now),
    db.select({ id: approvals.id, action: approvals.action, automation: automations.name }).from(approvals).innerJoin(automations, eq(automations.id, approvals.automationId)).where(and(eq(approvals.organizationId, organizationId), eq(approvals.status, "pending"))).orderBy(desc(approvals.requestedAt)).limit(3),
    db.select({ id: agentRuns.id, agent: agents.name, input: agentRuns.input, pending: agentRuns.pendingAction }).from(agentRuns).innerJoin(agents, eq(agents.id, agentRuns.agentId)).where(and(eq(agentRuns.organizationId, organizationId), eq(agentRuns.status, "waiting_approval"))).orderBy(desc(agentRuns.startedAt)).limit(3),
    db.select({ id: projects.id, name: projects.name, dueDate: projects.dueDate }).from(projects).where(and(eq(projects.organizationId, organizationId), eq(projects.status, "blocked"))).limit(3),
    db.select({ id: invoices.id, clientName: invoices.clientName, amount: invoices.amount }).from(invoices).where(and(eq(invoices.organizationId, organizationId), sql`(${invoices.status} = 'overdue' or (${invoices.status} = 'sent' and ${invoices.dueDate} < ${isoDay(now)}))`)).limit(3),
    db.select({ total: sql<number>`count(*)::int` }).from(leads).where(and(eq(leads.organizationId, organizationId), eq(leads.stage, "new"), lt(leads.createdAt, new Date(now.getTime() - 7 * DAY).toISOString()))),
    db.select({ id: auditEvents.id, action: auditEvents.action, createdAt: auditEvents.createdAt, actor: users.name, actorId: auditEvents.actorId }).from(auditEvents).leftJoin(users, eq(users.id, auditEvents.actorId))
      .where(eq(auditEvents.organizationId, organizationId)).orderBy(desc(auditEvents.createdAt)).limit(6)
  ]);

  const attention: DashboardSummary["attention"] = [
    ...pendingApprovals.map((item) => ({ id: item.id, type: "approval" as const, title: /^aprobar\b/i.test(item.action) ? item.action : `Aprobar: ${item.action}`, impact: `Automatización «${item.automation}» en espera`, priority: "high" as const })),
    ...waitingRuns.map((item) => ({ id: item.id, type: "approval" as const, title: item.pending ? `Aprobar acción de ${item.agent}` : `Revisar ejecución de ${item.agent}`, impact: (item.pending?.summary ?? item.input).slice(0, 110), priority: "high" as const })),
    ...overdueInvoices.map((item) => ({ id: item.id, type: "follow-up" as const, title: `Cobrar factura de ${item.clientName}`, impact: `${money.format(item.amount)} vencidos`, priority: "high" as const })),
    ...blockedProjects.map((item) => ({ id: item.id, type: "risk" as const, title: `Desbloquear ${item.name}`, impact: `Entrega prevista el ${item.dueDate}`, priority: "medium" as const })),
    ...((staleLeads[0]?.total ?? 0) > 0 ? [{ id: "stale-leads", type: "follow-up" as const, title: `Contactar ${staleLeads[0].total} ${staleLeads[0].total === 1 ? "lead nuevo" : "leads nuevos"}`, impact: "Llevan más de 7 días sin seguimiento", priority: "medium" as const }] : [])
  ].slice(0, 6);

  const activity: DashboardSummary["activity"] = events.map((event) => ({
    id: event.id,
    title: `${event.actor ?? (event.actorId.startsWith("agent:") ? "Un agente" : event.actorId.startsWith("system:") ? "El sistema" : "Alguien")} ${activityLabels[event.action] ?? event.action}`,
    occurredAt: new Date(event.createdAt).toISOString(),
    status: event.action.endsWith(".delete") || event.action.endsWith(".reject") ? "warning" : event.action === "agent.run" || event.action === "automation.run" ? "pending" : "success"
  }));

  return {
    organizationId,
    period,
    updatedAt: now.toISOString(),
    metrics: {
      revenue: { value: Math.round(revenue), delta: percentDelta(revenue, previousRevenue), source: "confirmed" },
      activeAgents: { value: activeAgents?.total ?? 0, delta: activatedRecently?.total ?? 0, source: "confirmed" },
      pipeline: { value: Math.round(pipeline?.total ?? 0), delta: percentDelta(pipelineNow, pipelineBefore), source: "estimated" },
      operationalHealth: { value: health.total, delta: 0, source: "estimated" }
    },
    attention,
    activity
  };
}
