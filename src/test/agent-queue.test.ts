import { afterAll, afterEach, beforeAll, describe, expect, it } from "vitest";
import { eq } from "drizzle-orm";
import { claimQueuedRun, drainRuns, startAgentWorker } from "../agent-runtime.js";
import { config } from "../config.js";
import { agentRuns } from "../db/schema.js";
import { createTestApp, type TestApp } from "./helpers.js";

let app: TestApp, token: string;
const org = "/organizations/org_veltrix";
const mutable = config as { AGENT_EXECUTION: string; AGENT_MAX_CONCURRENT_PER_ORG: number };
beforeAll(async () => { app = await createTestApp(); token = await app.login(); mutable.AGENT_EXECUTION = "queue"; });
afterAll(() => { mutable.AGENT_EXECUTION = "inline"; });
afterEach(async () => { await drainRuns(); });

async function newAgent(autonomy: string) {
  const agent = (await app.call("POST", `${org}/agents`, { token, body: { name: `Cola ${autonomy} ${Math.random().toString(36).slice(2, 6)}`, area: "Ventas", objective: "Dar seguimiento a los mejores leads", autonomy } })).json();
  await app.call("PATCH", `${org}/agents/${agent.id}`, { token, body: { status: "active" } });
  return agent;
}

describe("cola de agentes con trabajadores aparte", () => {
  it("la API encola y un trabajador ejecuta; la aprobación vuelve a la cola y se retoma", async () => {
    const agent = await newAgent("approval_required");
    const queued = await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Registra un seguimiento al lead más prometedor" } });
    expect(queued.status).toBe(201);
    expect(queued.json().status).toBe("queued");

    const worker = startAgentWorker(app.db, { pollMs: 50 });
    try {
      let run = queued.json();
      for (let i = 0; i < 60 && run.status !== "waiting_approval"; i++) { await new Promise((r) => setTimeout(r, 50)); run = (await app.call("GET", `${org}/agents/${agent.id}/runs/${run.id}`, { token })).json(); }
      expect(run.status).toBe("waiting_approval");

      const approved = await app.call("POST", `${org}/agents/${agent.id}/runs/${run.id}/approve`, { token });
      expect(approved.status).toBe(200);
      // La respuesta espera un momento a que el trabajador retome la ejecución.
      let done = approved.json();
      for (let i = 0; i < 60 && done.status !== "completed"; i++) { await new Promise((r) => setTimeout(r, 50)); done = (await app.call("GET", `${org}/agents/${agent.id}/runs/${run.id}`, { token })).json(); }
      expect(done.status).toBe("completed");
      expect(done.steps.some((step: { title: string }) => step.title.startsWith("Aprobado"))).toBe(true);
      const [stored] = await app.db.select({ resume: agentRuns.resume }).from(agentRuns).where(eq(agentRuns.id, run.id));
      expect(stored.resume).toBeNull();
    } finally { await worker.stop(); }
  });

  it("no toma más ejecuciones de una organización que su máximo simultáneo", async () => {
    const agent = await newAgent("supervised");
    const first = (await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Uno" } })).json();
    const second = (await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Dos" } })).json();
    const claimed = await claimQueuedRun(app.db, 1);
    expect([first.id, second.id]).toContain(claimed?.id);
    expect(await claimQueuedRun(app.db, 1)).toBeUndefined();
    expect((await claimQueuedRun(app.db, 2))?.id).toBeDefined();
    await app.db.update(agentRuns).set({ status: "failed" }).where(eq(agentRuns.agentId, agent.id));
  });
});
