import { afterEach, beforeAll, describe, expect, it } from "vitest";
import type { AgentModel, Message, ModelResponse } from "../agent-model.js";
import { drainRuns, setAgentModel } from "../agent-runtime.js";
import { evaluateCondition, scheduleMinutes } from "../automation.js";
import { createTestApp, type TestApp } from "./helpers.js";

let app: TestApp;
let token: string;
const org = "/organizations/org_veltrix";
beforeAll(async () => { app = await createTestApp(); token = await app.login(); });
afterEach(async () => { await drainRuns(); setAgentModel(undefined); });

async function newAgent(autonomy: string, area = "Ventas") {
  const agent = (await app.call("POST", `${org}/agents`, { token, body: { name: `Prueba ${autonomy} ${Math.random().toString(36).slice(2, 6)}`, area, objective: "Dar seguimiento a los mejores leads", autonomy } })).json();
  await app.call("PATCH", `${org}/agents/${agent.id}`, { token, body: { status: "active" } });
  return agent;
}
const run = (agentId: string, input: string) => app.call("POST", `${org}/agents/${agentId}/runs`, { token, body: { input } });
const activitiesOf = async (leadId: string) => (await app.call("GET", `${org}/crm/leads/${leadId}`, { token })).json().activities as { body: string }[];

/** Modelo falso: devuelve respuestas fijas en orden y guarda lo que recibió. */
function scripted(responses: Partial<ModelResponse>[]) {
  const calls: Message[][] = [];
  const model: AgentModel = {
    mode: "claude", model: "falso",
    async create({ messages }) {
      calls.push(structuredClone(messages));
      const next = responses[Math.min(calls.length - 1, responses.length - 1)];
      return { content: [], stop_reason: "end_turn", usage: { input_tokens: 10, output_tokens: 5 }, model: "falso", ...next };
    }
  };
  setAgentModel(() => model);
  return calls;
}

describe("agentes con herramientas", () => {
  it("con aprobación requerida, pausa la acción sensible y la ejecuta al aprobar", async () => {
    const agent = await newAgent("approval_required");
    const started = (await run(agent.id, "Revisa los leads y registra un seguimiento al mejor")).json();
    expect(started.status).toBe("waiting_approval");
    expect(started.pendingAction.tool).toBe("registrar_actividad_lead");
    expect(started.pendingAction.summary).toContain("Registrar una nota");
    expect(started.steps.some((step: { kind: string; tool?: string }) => step.kind === "tool" && step.tool === "buscar_leads")).toBe(true);
    const leadId = started.pendingAction.input.lead_id;
    const before = (await activitiesOf(leadId)).length;

    const pending = (await app.call("GET", `${org}/agents/pending`, { token })).json().runs;
    expect(pending.map((row: { id: string }) => row.id)).toContain(started.id);
    const dashboard = (await app.call("GET", `${org}/dashboard?period=30d`, { token })).json();
    expect(dashboard.attention.some((item: { id: string }) => item.id === started.id)).toBe(true);

    const approved = (await app.call("POST", `${org}/agents/${agent.id}/runs/${started.id}/approve`, { token })).json();
    expect(approved.status).toBe("completed");
    expect(approved.output).toContain("Resumen");
    expect(approved.output).toContain("se ejecutó");
    expect(await activitiesOf(leadId)).toHaveLength(before + 1);
    expect((await app.call("POST", `${org}/agents/${agent.id}/runs/${started.id}/approve`, { token })).status).toBe(409);
  });

  it("si la persona rechaza, no ejecuta la acción y el agente continúa", async () => {
    const agent = await newAgent("approval_required");
    const started = (await run(agent.id, "Registra un seguimiento al lead más prometedor")).json();
    const leadId = started.pendingAction.input.lead_id;
    const before = (await activitiesOf(leadId)).length;
    const rejected = (await app.call("POST", `${org}/agents/${agent.id}/runs/${started.id}/reject`, { token })).json();
    expect(rejected.status).toBe("completed");
    expect(rejected.steps.some((step: { title: string }) => step.title.startsWith("Acción rechazada"))).toBe(true);
    expect(await activitiesOf(leadId)).toHaveLength(before);
  });

  it("en modo sugerencia nunca cambia datos", async () => {
    const agent = await newAgent("suggest");
    const result = (await run(agent.id, "Registra un seguimiento al mejor lead")).json();
    expect(result.status).toBe("suggested");
    const suggestion = result.steps.find((step: { kind: string }) => step.kind === "suggestion");
    expect(suggestion.tool).toBe("registrar_actividad_lead");
    expect((await activitiesOf(suggestion.input.lead_id)).some((activity) => activity.body.includes(agent.name))).toBe(false);
  });

  it("supervisado ejecuta acciones sin pausar y lo deja en auditoría", async () => {
    const agent = await newAgent("supervised", "Inteligencia");
    const result = (await run(agent.id, "Prepara un informe de la semana y guárdalo")).json();
    expect(result.status).toBe("completed");
    expect(result.steps.some((step: { tool?: string; kind: string }) => step.kind === "tool" && step.tool === "crear_documento")).toBe(true);
    const audit = (await app.call("GET", `${org}/security/audit`, { token })).json();
    const events = (audit.events ?? audit) as { action: string }[];
    expect(events.some((event) => event.action === "agent.tool.crear_documento")).toBe(true);
  });

  it("devuelve el razonamiento intacto al modelo y rechaza herramientas no permitidas", async () => {
    const agent = await newAgent("supervised");
    const thinking = { type: "thinking", thinking: "Voy a revisar los leads", signature: "firma-opaca" };
    const calls = scripted([
      { stop_reason: "tool_use", content: [thinking, { type: "tool_use", id: "toolu_1", name: "buscar_leads", input: { etapa: "todas", texto: "", limite: 3 } }, { type: "tool_use", id: "toolu_2", name: "borrar_todo", input: {} }] },
      { stop_reason: "end_turn", content: [{ type: "text", text: "Listo: revisé 3 leads." }] }
    ]);
    const result = (await run(agent.id, "Revisa los leads")).json();
    expect(result.status).toBe("completed");
    expect(result.output).toBe("Listo: revisé 3 leads.");
    expect(result.mode).toBe("claude");
    expect(result.inputTokens).toBe(20);
    const second = calls[1];
    expect((second[1].content as { type: string }[])[0]).toEqual(thinking);
    const results = second[2].content as { type: string; tool_use_id: string; is_error?: boolean }[];
    expect(results.map((block) => block.tool_use_id)).toEqual(["toolu_1", "toolu_2"]);
    expect(results[1].is_error).toBe(true);
  });

  it("una negativa del modelo deja la ejecución como fallida con el motivo", async () => {
    const agent = await newAgent("supervised");
    scripted([{ stop_reason: "refusal", stop_details: { category: "cyber", explanation: "No puedo ayudar con eso." }, content: [] }]);
    const result = (await run(agent.id, "Algo indebido")).json();
    expect(result.status).toBe("failed");
    expect(result.error).toContain("declinó");
    const detail = (await app.call("GET", `${org}/agents/${agent.id}`, { token })).json();
    expect(detail.agent.errorCount).toBeGreaterThan(0);
  });

  it("corta los bucles al llegar al máximo de pasos", async () => {
    const agent = await newAgent("supervised");
    scripted([{ stop_reason: "tool_use", content: [{ type: "tool_use", id: "toolu_x", name: "buscar_leads", input: { etapa: "todas", texto: "", limite: 1 } }] }]);
    const result = (await run(agent.id, "Revisa")).json();
    expect(result.status).toBe("failed");
    expect(result.error).toContain("pasos");
  });
});

describe("motor de automatizaciones", () => {
  it("un lead nuevo dispara la automatización si cumple las condiciones", async () => {
    await app.call("POST", `${org}/automations`, { token, body: { name: "Seguimiento a leads", trigger: "lead.created", conditions: ["score >= 0"], action: "crear actividad de seguimiento" } });
    await app.call("POST", `${org}/automations`, { token, body: { name: "Solo leads enormes", trigger: "lead.created", conditions: ["score > 1000"], action: "registrar lead enorme" } });
    const created = (await app.call("POST", `${org}/crm/leads`, { token, body: { name: "Laura Disparo", email: "laura@empresa.co", company: "Disparo SAS", source: "web" } })).json();
    const data = (await app.call("GET", `${org}/automations`, { token })).json();
    const byName = (name: string) => data.automations.find((item: { name: string }) => item.name === name).id;
    const runs = data.runs.filter((item: { automationId: string }) => item.automationId === byName("Seguimiento a leads"));
    expect(runs[0].status).toBe("completed");
    expect(runs[0].event).toBe("lead.created");
    expect(runs[0].output).toContain(created.id);
    expect(data.runs.some((item: { automationId: string }) => item.automationId === byName("Solo leads enormes"))).toBe(false);
    expect((await activitiesOf(created.id)).some((activity) => activity.body.includes("Seguimiento automático"))).toBe(true);
    expect(data.catalog.events.length).toBeGreaterThan(5);
  });

  it("una automatización con aprobación ejecuta la acción solo al aprobar", async () => {
    const auto = (await app.call("POST", `${org}/automations`, { token, body: { name: "Registrar con visto bueno", trigger: "manual", action: "registrar revisión semanal", requiresApproval: true } })).json();
    const { run: started } = (await app.call("POST", `${org}/automations/${auto.id}/run`, { token })).json();
    expect(started.status).toBe("waiting_approval");
    const approval = (await app.call("GET", `${org}/automations/${auto.id}`, { token })).json().approvals[0];
    await app.call("POST", `${org}/approvals/${approval.id}/approve`, { token });
    const runAfter = (await app.call("GET", `${org}/automations/${auto.id}`, { token })).json().runs[0];
    expect(runAfter.status).toBe("completed");
    expect(runAfter.output).toContain("registrar revisión semanal");
    expect((await app.call("POST", `${org}/approvals/${approval.id}/approve`, { token })).status).toBe(409);
  });

  it("puede lanzar un agente y falla con un mensaje claro si la acción no aplica", async () => {
    const agent = await newAgent("supervised", "Finanzas");
    const auto = (await app.call("POST", `${org}/automations`, { token, body: { name: "Gasto grande al agente", trigger: "expense.created", conditions: ["amount > 5000000"], action: `agente: ${agent.name}` } })).json();
    await app.call("POST", `${org}/finance/expenses`, { token, body: { description: "Servidores", amount: 9_000_000, source: "confirmed" } });
    await drainRuns();
    const detail = (await app.call("GET", `${org}/automations/${auto.id}`, { token })).json();
    expect(detail.runs[0].status).toBe("completed");
    expect(detail.runs[0].output).toContain(agent.name);
    const agentRuns = (await app.call("GET", `${org}/agents/${agent.id}/runs`, { token })).json().runs;
    expect(agentRuns[0].trigger).toContain("Gasto grande al agente");
    expect(agentRuns[0].status).toBe("completed");

    const broken = (await app.call("POST", `${org}/automations`, { token, body: { name: "Mal configurada", trigger: "manual", action: "crear actividad de seguimiento", retries: 3 } })).json();
    const { run: failed } = (await app.call("POST", `${org}/automations/${broken.id}/run`, { token })).json();
    expect(failed.status).toBe("failed");
    expect(failed.error).toContain("necesita un lead");
    expect(failed.attempt).toBe(1);
  });

  it("la prueba en seco evalúa condiciones sin ejecutar", async () => {
    const auto = (await app.call("POST", `${org}/automations`, { token, body: { name: "Prueba seca", trigger: "lead.created", conditions: ["score >= 60", "source contiene web"], action: "registrar" } })).json();
    const result = (await app.call("POST", `${org}/automations/${auto.id}/test`, { token, body: { payload: { score: 72, source: "Web orgánica" } } })).json();
    expect(result.matches).toBe(true);
    const miss = (await app.call("POST", `${org}/automations/${auto.id}/test`, { token, body: { payload: { score: 10, source: "web" } } })).json();
    expect(miss.conditions).toEqual([{ condition: "score >= 60", ok: false }, { condition: "source contiene web", ok: true }]);
    expect((await app.call("GET", `${org}/automations/${auto.id}`, { token })).json().runs).toHaveLength(0);
  });
});

describe("condiciones y horarios", () => {
  it("evalúa comparaciones numéricas, de texto y campos ausentes", () => {
    expect(evaluateCondition("amount > 1000000", { amount: 1500000 })).toBe(true);
    expect(evaluateCondition("amount > 1_000_000", { amount: "999999" })).toBe(false);
    expect(evaluateCondition("stage = won", { Stage: "WON" })).toBe(true);
    expect(evaluateCondition("stage != lost", { stage: "won" })).toBe(true);
    expect(evaluateCondition("source contiene campaña", { source: "Campana de marzo" })).toBe(true);
    expect(evaluateCondition("score >= 60", {})).toBe(false);
    expect(evaluateCondition("sin operador", { x: 1 })).toBe(false);
  });
  it("entiende horarios escritos en español o inglés", () => {
    expect(scheduleMinutes("cada 15 minutos")).toBe(15);
    expect(scheduleMinutes("cada hora")).toBe(60);
    expect(scheduleMinutes("every 2h")).toBe(120);
    expect(scheduleMinutes("diario")).toBe(1440);
    expect(scheduleMinutes("cada 1 min")).toBe(5);
    expect(scheduleMinutes("cuando quieras")).toBeUndefined();
  });
});
