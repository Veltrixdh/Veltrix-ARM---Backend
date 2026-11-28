import { afterEach, beforeAll, describe, expect, it } from "vitest";
import type { AgentModel } from "../agent-model.js";
import { agentUsage, drainRuns, setAgentModel } from "../agent-runtime.js";
import { config } from "../config.js";
import { alert, setAlertSender } from "../monitoring.js";
import { createTestApp, type TestApp } from "./helpers.js";

let app: TestApp;
let token: string;
const org = "/organizations/org_veltrix";
const mutable = config as unknown as Record<string, unknown>;
const original = { runs: config.AGENT_DAILY_RUNS, tokens: config.AGENT_DAILY_TOKENS, webhook: config.ALERT_WEBHOOK_URL };
beforeAll(async () => { app = await createTestApp(); token = await app.login(); });
afterEach(async () => {
  await drainRuns(); setAgentModel(undefined);
  mutable.AGENT_DAILY_RUNS = original.runs; mutable.AGENT_DAILY_TOKENS = original.tokens; mutable.ALERT_WEBHOOK_URL = original.webhook;
});

async function activeAgent() {
  const agent = (await app.call("POST", `${org}/agents`, { token, body: { name: `Tope ${Math.random().toString(36).slice(2, 7)}`, area: "Ventas", objective: "Revisar leads", autonomy: "suggest" } })).json();
  await app.call("PATCH", `${org}/agents/${agent.id}`, { token, body: { status: "active" } });
  return agent as { id: string };
}
/** Modelo falso que gasta muchos tokens por llamada y pide una herramienta de lectura para seguir el ciclo. */
const hungry = (tokens: number): AgentModel => ({
  mode: "claude", model: "falso",
  async create() {
    return { content: [{ type: "tool_use", id: `t${Math.random()}`, name: "resumen_empresa", input: {} }], stop_reason: "tool_use", usage: { input_tokens: tokens, output_tokens: 0 }, model: "falso" };
  }
});

describe("tope de gasto de los agentes", () => {
  it("rechaza nuevas ejecuciones al llegar al tope de ejecuciones de 24 horas", async () => {
    const agent = await activeAgent();
    const before = await agentUsage(app.database.db, "org_veltrix");
    mutable.AGENT_DAILY_RUNS = before.runs + 1;
    expect((await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Revisa los leads" } })).status).toBe(201);
    await drainRuns();
    const blocked = await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Otra vez" } });
    expect(blocked.status).toBe(429);
    expect(blocked.json().error).toMatch(/tope/);
    expect(blocked.json().details.usage.runs).toBe(before.runs + 1);
  });

  it("detiene una ejecución a mitad de camino si se agotan los tokens", async () => {
    const agent = await activeAgent();
    const before = await agentUsage(app.database.db, "org_veltrix");
    mutable.AGENT_DAILY_TOKENS = before.tokens + 2500;
    setAgentModel(() => hungry(1000));
    const started = (await app.call("POST", `${org}/agents/${agent.id}/runs`, { token, body: { input: "Revisa todo" } })).json();
    await drainRuns();
    const run = (await app.call("GET", `${org}/agents/${agent.id}/runs/${started.id}`, { token })).json();
    expect(run.status).toBe("failed");
    expect(run.error).toMatch(/tope/);
    expect(run.inputTokens).toBe(3000);
  });

  it("muestra el uso y los límites en la consola", async () => {
    const body = (await app.call("GET", `${org}/agents`, { token })).json();
    expect(body.runtime.usage).toMatchObject({ windowHours: 24, limits: { runs: config.AGENT_DAILY_RUNS, tokens: config.AGENT_DAILY_TOKENS } });
    expect(typeof body.runtime.usage.runs).toBe("number");
  });
});

describe("monitoreo", () => {
  it("avisa al webhook una vez y agrupa las repeticiones durante 5 minutos", async () => {
    const sent: { text: string }[] = [];
    setAlertSender(async (_url, body) => { sent.push(body as { text: string }); });
    mutable.ALERT_WEBHOOK_URL = "https://hooks.example.com/x";
    const t0 = 1_000_000;
    expect(alert("prueba", "falló algo", t0)).toBe(true);
    expect(alert("prueba", "falló algo", t0 + 60_000)).toBe(false);
    expect(alert("prueba", "falló algo", t0 + 120_000)).toBe(false);
    expect(alert("otra cosa", "distinto", t0 + 120_000)).toBe(true);
    expect(alert("prueba", "falló algo", t0 + 6 * 60_000)).toBe(true);
    expect(sent).toHaveLength(3);
    expect(sent[2].text).toMatch(/se repitió 2/);
  });

  it("sin webhook no intenta enviar nada", () => {
    mutable.ALERT_WEBHOOK_URL = undefined;
    expect(alert("prueba", "x")).toBe(false);
  });

  it("la salud informa base de datos y tiempo en marcha para el monitor de disponibilidad", async () => {
    const health = (await app.call("GET", "/health")).json();
    expect(health).toMatchObject({ status: "ok", database: "ok" });
    expect(typeof health.uptimeSeconds).toBe("number");
  });
});
