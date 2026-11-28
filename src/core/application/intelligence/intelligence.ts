import { and, eq, gte, sql } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { agentRuns, agents, approvals, expenses, incomes, invoices, leads, memories, opportunities, projects, tasks } from "../../../infrastructure/db/schema.js";

export type ScenarioInput = { conversionRate: number; averageDeal: number; monthlyExpenses: number; extraHiringCost: number };
export type HealthSignal = { area: "commercial" | "financial" | "productivity" | "operations"; label: string; direction: "positive" | "warning" | "negative" };
export type HealthIndex = { total: number; commercial: number; financial: number; productivity: number; operations: number; signals: HealthSignal[] };

const clamp = (value: number) => Math.max(0, Math.min(100, Math.round(value)));
const num = sql<number>`count(*)::int`;

/** Índice de salud calculado con los datos de la organización. Cada área va de 0 a 100; sin datos, 50 (neutral). */
export async function calculateHealthIndex(db: Db, organizationId: string, now = new Date()): Promise<HealthIndex> {
  const since = new Date(now.getTime() - 30 * 86400000).toISOString().slice(0, 10);
  const day = now.toISOString().slice(0, 10);
  const [oppRows, recentLeads, [incomeSum], [expenseSum], [overdueInvoices], taskRows, [blocked], [pendingApprovals], [waitingRuns], [agentErrors]] = await Promise.all([
    db.select({ stage: opportunities.stage, total: num }).from(opportunities).where(eq(opportunities.organizationId, organizationId)).groupBy(opportunities.stage),
    db.select({ total: num }).from(leads).where(and(eq(leads.organizationId, organizationId), gte(leads.createdAt, since))),
    db.select({ total: sql<number>`coalesce(sum(${incomes.amount}), 0)::float` }).from(incomes).where(and(eq(incomes.organizationId, organizationId), eq(incomes.source, "confirmed"), gte(incomes.date, since))),
    db.select({ total: sql<number>`coalesce(sum(${expenses.amount}), 0)::float` }).from(expenses).where(and(eq(expenses.organizationId, organizationId), eq(expenses.source, "confirmed"), gte(expenses.date, since))),
    db.select({ total: num }).from(invoices).where(and(eq(invoices.organizationId, organizationId), sql`(${invoices.status} = 'overdue' or (${invoices.status} = 'sent' and ${invoices.dueDate} < ${day}))`)),
    db.select({ status: tasks.status, overdue: sql<boolean>`(${tasks.dueDate} < ${day} and ${tasks.status} <> 'done')` }).from(tasks).innerJoin(projects, eq(projects.id, tasks.projectId)).where(eq(projects.organizationId, organizationId)),
    db.select({ total: num }).from(projects).where(and(eq(projects.organizationId, organizationId), eq(projects.status, "blocked"))),
    db.select({ total: num }).from(approvals).where(and(eq(approvals.organizationId, organizationId), eq(approvals.status, "pending"))),
    db.select({ total: num }).from(agentRuns).where(and(eq(agentRuns.organizationId, organizationId), eq(agentRuns.status, "waiting_approval"))),
    db.select({ total: num }).from(agents).where(and(eq(agents.organizationId, organizationId), eq(agents.status, "error")))
  ]);
  const signals: HealthSignal[] = [];

  const byStage = Object.fromEntries(oppRows.map((row) => [row.stage, row.total])) as Record<string, number>;
  const totalOpps = oppRows.reduce((sum, row) => sum + row.total, 0);
  const open = (byStage.discovery ?? 0) + (byStage.proposal ?? 0) + (byStage.negotiation ?? 0);
  const won = byStage.won ?? 0;
  const lost = byStage.lost ?? 0;
  const leadCount = recentLeads[0]?.total ?? 0;
  let commercial = 50;
  if (totalOpps || leadCount) {
    const closed = won + lost;
    const winRate = closed ? won / closed : 0.5;
    commercial = clamp(30 + winRate * 40 + Math.min(open, 10) * 2 + Math.min(leadCount, 10));
    signals.push(open ? { area: "commercial", label: `${open} oportunidades abiertas`, direction: "positive" } : { area: "commercial", label: "Sin oportunidades abiertas", direction: "warning" });
  }

  const income = incomeSum?.total ?? 0;
  const spend = expenseSum?.total ?? 0;
  const overdue = overdueInvoices?.total ?? 0;
  let financial = 50;
  if (income || spend || overdue) {
    financial = clamp((income + spend ? (income / (income + spend)) * 100 : 50) - overdue * 10);
    signals.push(income >= spend ? { area: "financial", label: "Ingresos por encima de gastos (30 días)", direction: "positive" } : { area: "financial", label: "Gastos por encima de ingresos (30 días)", direction: "negative" });
    if (overdue) signals.push({ area: "financial", label: `${overdue} ${overdue === 1 ? "factura vencida" : "facturas vencidas"}`, direction: "warning" });
  }

  const done = taskRows.filter((task) => task.status === "done").length;
  const late = taskRows.filter((task) => task.overdue).length;
  let productivity = 50;
  if (taskRows.length) {
    productivity = clamp((done / taskRows.length) * 100 - late * 5 + 20);
    if (late) signals.push({ area: "productivity", label: `${late} ${late === 1 ? "tarea atrasada" : "tareas atrasadas"}`, direction: "warning" });
    else signals.push({ area: "productivity", label: "Tareas al día", direction: "positive" });
  }

  const blockedCount = blocked?.total ?? 0;
  const waiting = (pendingApprovals?.total ?? 0) + (waitingRuns?.total ?? 0);
  const errors = agentErrors?.total ?? 0;
  const operations = clamp(100 - blockedCount * 15 - waiting * 5 - errors * 10);
  if (blockedCount) signals.push({ area: "operations", label: `${blockedCount} ${blockedCount === 1 ? "proyecto bloqueado" : "proyectos bloqueados"}`, direction: "negative" });
  if (waiting) signals.push({ area: "operations", label: `${waiting} ${waiting === 1 ? "aprobación pendiente" : "aprobaciones pendientes"}`, direction: "warning" });

  return { total: clamp((commercial + financial + productivity + operations) / 4), commercial, financial, productivity, operations, signals };
}

export function buildImpactMap(entity: { id: string; label: string }) { return { entity, nodes: [{ id: entity.id, label: entity.label, type: "origin" }, { id: "sales", label: "Ventas", type: "commercial" }, { id: "project", label: "Proyecto", type: "delivery" }, { id: "revenue", label: "Ingresos", type: "financial" }, { id: "team", label: "Carga del equipo", type: "people" }], edges: [[entity.id, "sales"], ["sales", "project"], ["project", "revenue"], ["project", "team"]] }; }

export function simulateScenario(input: ScenarioInput) { const projectedRevenue = input.conversionRate * input.averageDeal; const projectedProfit = projectedRevenue - input.monthlyExpenses - input.extraHiringCost; return { projectedRevenue, projectedProfit, margin: projectedRevenue ? Math.round((projectedProfit / projectedRevenue) * 100) : 0, assumptions: input }; }

export const listMemories = (db: Db, organizationId: string) => db.select().from(memories).where(eq(memories.organizationId, organizationId));

