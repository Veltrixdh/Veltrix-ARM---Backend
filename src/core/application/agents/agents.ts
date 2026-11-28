import { and, desc, eq } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { deleteInOrg, findInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { agentRuns, agents } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { newId } from "../../domain/common/ids.js";

export type AgentStatus = "active" | "paused" | "review" | "error";
export type Autonomy = "suggest" | "approval_required" | "supervised" | "automatic";
export type AgentRunStatus = "suggested" | "waiting_approval" | "approved" | "running" | "completed" | "failed" | "cancelled";
export type Agent = typeof agents.$inferSelect;
export type AgentRun = typeof agentRuns.$inferSelect;
export type AgentInput = { name: string; area: string; objective: string; autonomy?: Autonomy; tools?: string[]; sources?: string[] };

const notFound = "Agente no encontrado";

export const listAgents = (db: Db, organizationId: string) => db.select().from(agents).where(eq(agents.organizationId, organizationId)).orderBy(agents.createdAt);
export const getAgent = (db: Db, organizationId: string, id: string) => findInOrg(db, agents, organizationId, id, notFound);

export async function createAgent(db: Db, organizationId: string, input: AgentInput) {
  const [agent] = await db.insert(agents).values({ id: newId("agent"), organizationId, ...input, status: "review" }).returning();
  return agent;
}

export const updateAgent = (db: Db, organizationId: string, id: string, input: Partial<AgentInput> & { status?: AgentStatus }) => updateInOrg(db, agents, organizationId, id, input, notFound);
export const deleteAgent = (db: Db, organizationId: string, id: string) => deleteInOrg(db, agents, organizationId, id, notFound);

/** Lo que sale por la API: sin la conversación interna (razonamiento y resultados crudos de herramientas). */
export function toPublicRun(run: AgentRun) {
  const { transcript: _transcript, pendingAction, ...rest } = run;
  return { ...rest, pendingAction: pendingAction ? { tool: pendingAction.tool, input: pendingAction.input, summary: pendingAction.summary } : null };
}

export const listRuns = async (db: Db, agentId: string) =>
  (await db.select().from(agentRuns).where(eq(agentRuns.agentId, agentId)).orderBy(desc(agentRuns.startedAt)).limit(50)).map(toPublicRun);

export const getRun = async (db: Db, agentId: string, runId: string) => {
  const [run] = await db.select().from(agentRuns).where(and(eq(agentRuns.id, runId), eq(agentRuns.agentId, agentId))).limit(1);
  if (!run) throw new HttpError(404, "Ejecución no encontrada");
  return toPublicRun(run);
};

/** Ejecuciones de toda la organización que esperan una decisión humana. */
export const listPendingRuns = (db: Db, organizationId: string) => db.select({ id: agentRuns.id, agentId: agentRuns.agentId, agentName: agents.name, pendingAction: agentRuns.pendingAction, startedAt: agentRuns.startedAt })
  .from(agentRuns).innerJoin(agents, eq(agents.id, agentRuns.agentId))
  .where(and(eq(agentRuns.organizationId, organizationId), eq(agentRuns.status, "waiting_approval"))).orderBy(desc(agentRuns.startedAt));

export { reviewAgentRun, startAgentRun as createAgentRun } from "./agent-runtime.js";
