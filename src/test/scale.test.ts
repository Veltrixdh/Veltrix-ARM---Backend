import { eq, inArray } from "drizzle-orm";
import { beforeAll, describe, expect, it } from "vitest";
import { recoverInterruptedRuns, STALE_RUN_MS } from "../agent-runtime.js";
import { startScheduler } from "../automation.js";
import { OrgCache } from "../cache.js";
import { config } from "../config.js";
import { agentRuns, agents, auditEvents, automationRuns, automations, incomes, rateLimits } from "../db/schema.js";
import { runMaintenance } from "../maintenance.js";
import { SharedRateLimiter } from "../rate-limit.js";
import { CONSENT, createTestApp, tokenFromMail, type TestApp } from "./helpers.js";

let app: TestApp;
let token: string;
const org = "/organizations/org_veltrix";
const ago = (ms: number) => new Date(Date.now() - ms).toISOString();
beforeAll(async () => { app = await createTestApp(); token = await app.login(); });

describe("límites compartidos entre réplicas", () => {
  it("dos copias de la API comparten el mismo contador en la base de datos", async () => {
    const replicaA = new SharedRateLimiter("prueba", 3, 60_000), replicaB = new SharedRateLimiter("prueba", 3, 60_000);
    const db = app.database.db;
    expect((await replicaA.hit(db, "ip:1")).allowed).toBe(true);
    expect((await replicaB.hit(db, "ip:1")).allowed).toBe(true);
    expect((await replicaA.hit(db, "ip:1")).allowed).toBe(true);
    const blocked = await replicaB.hit(db, "ip:1");
    expect(blocked.allowed).toBe(false);
    expect(blocked.retryAfter).toBeGreaterThan(0);
    expect((await replicaA.check(db, "ip:1")).blocked).toBe(true);
    expect((await replicaA.hit(db, "ip:2")).allowed).toBe(true);
    await replicaB.reset(db, "ip:1");
    expect((await replicaA.check(db, "ip:1")).blocked).toBe(false);
  });

  it("reinicia la ventana vencida y la limpieza borra contadores viejos", async () => {
    const db = app.database.db, limiter = new SharedRateLimiter("ventana", 1, 60_000);
    await limiter.hit(db, "k");
    expect((await limiter.hit(db, "k")).allowed).toBe(false);
    await db.update(rateLimits).set({ resetAt: ago(1000) }).where(eq(rateLimits.key, "ventana:k"));
    expect((await limiter.hit(db, "k")).allowed).toBe(true);
    await db.update(rateLimits).set({ resetAt: ago(1000) }).where(eq(rateLimits.key, "ventana:k"));
    await runMaintenance(db);
    expect(await db.select().from(rateLimits).where(eq(rateLimits.key, "ventana:k"))).toHaveLength(0);
  });

  it("el bloqueo de inicio de sesión vale aunque cada intento llegue a otra copia", async () => {
    for (let i = 0; i < 5; i += 1) await app.call("POST", "/auth/login", { body: { email: "alguien@replicas.co", password: "Incorrecta-123" }, ip: "203.0.113.50" });
    expect((await app.call("POST", "/auth/login", { body: { email: "alguien@replicas.co", password: "Incorrecta-123" }, ip: "203.0.113.50" })).status).toBe(429);
    const stored = await app.database.db.select().from(rateLimits);
    expect(stored.some((row) => row.key.startsWith("login:") && row.key.includes("alguien@replicas.co") && row.count >= 5)).toBe(true);
  });
});

describe("ejecuciones de agentes con varias copias", () => {
  it("solo marca como interrumpidas las que dejaron de latir", async () => {
    const db = app.database.db;
    const [agent] = await db.select({ id: agents.id }).from(agents).where(eq(agents.organizationId, "org_veltrix")).limit(1);
    const base = { agentId: agent.id, organizationId: "org_veltrix", status: "running" as const, input: "prueba" };
    await db.insert(agentRuns).values([
      { ...base, id: "run_viva", heartbeatAt: ago(5_000) },
      { ...base, id: "run_muerta", heartbeatAt: ago(STALE_RUN_MS + 30_000) }
    ]);
    expect(await recoverInterruptedRuns(db)).toBe(1);
    const rows = await db.select({ id: agentRuns.id, status: agentRuns.status }).from(agentRuns).where(inArray(agentRuns.id, ["run_viva", "run_muerta"]));
    expect(Object.fromEntries(rows.map((r) => [r.id, r.status]))).toEqual({ run_viva: "running", run_muerta: "failed" });
    await db.delete(agentRuns).where(eq(agentRuns.id, "run_viva"));
  });

  it("dos programadores a la vez ejecutan cada automatización una sola vez", async () => {
    const db = app.database.db;
    const created = (await app.call("POST", `${org}/automations`, { token, body: { name: "Resumen horario", trigger: "schedule", action: "notify", conditions: [], requiresApproval: false, schedule: "cada hora", retries: 0 } })).json();
    expect(created.id).toBeTruthy();
    const replicaA = startScheduler(db, 3_600_000), replicaB = startScheduler(db, 3_600_000);
    await Promise.all([replicaA.tick(), replicaB.tick(), replicaA.tick()]);
    replicaA.stop(); replicaB.stop();
    const runs = await db.select().from(automationRuns).where(eq(automationRuns.automationId, created.id));
    expect(runs).toHaveLength(1);
    expect((await db.select().from(automations).where(eq(automations.id, created.id)))[0].lastRunAt).toBeTruthy();
  });
});

describe("retención", () => {
  it("borra auditoría vieja y vacía conversaciones viejas, conservando lo reciente", async () => {
    const db = app.database.db;
    const [agent] = await db.select({ id: agents.id }).from(agents).where(eq(agents.organizationId, "org_veltrix")).limit(1);
    await db.insert(auditEvents).values([
      { id: "aud_vieja", organizationId: "org_veltrix", actorId: "x", action: "prueba", resource: "x", createdAt: ago((config.AUDIT_RETENTION_DAYS + 1) * 86_400_000) },
      { id: "aud_nueva", organizationId: "org_veltrix", actorId: "x", action: "prueba", resource: "x" }
    ]);
    const transcript = [{ role: "user", content: "hola" }];
    const run = { agentId: agent.id, organizationId: "org_veltrix", status: "completed" as const, input: "x", transcript, output: "listo" };
    await db.insert(agentRuns).values([
      { ...run, id: "run_vieja", startedAt: ago((config.AGENT_TRANSCRIPT_DAYS + 1) * 86_400_000) },
      { ...run, id: "run_nueva" }
    ]);
    const result = await runMaintenance(db);
    expect(result.audit).toBeGreaterThanOrEqual(1);
    expect((await db.select().from(auditEvents).where(inArray(auditEvents.id, ["aud_vieja", "aud_nueva"]))).map((r) => r.id)).toEqual(["aud_nueva"]);
    const runs = Object.fromEntries((await db.select().from(agentRuns).where(inArray(agentRuns.id, ["run_vieja", "run_nueva"]))).map((r) => [r.id, r]));
    expect(runs.run_vieja.transcript).toEqual([]);
    expect(runs.run_vieja.output).toBe("listo");
    expect(runs.run_nueva.transcript).toEqual(transcript);
  });
});

describe("cachés", () => {
  it("la caché de sesión se limpia al cambiar el rol o quitar al miembro", async () => {
    await app.call("POST", `${org}/invitations`, { token, body: { email: "cache@veltrix.co", role: "sales" } });
    await app.call("POST", "/invitations/accept", { body: { token: tokenFromMail(app.outbox.at(-1)!.text)!, name: "Caché", password: "ClaveSegura2026", ...CONSENT } });
    const member = await app.login("cache@veltrix.co", "ClaveSegura2026");
    expect((await app.call("GET", `${org}/finance`, { token: member })).status).toBe(403);
    const id = (await app.call("GET", `${org}/members`, { token })).json().members.find((m: { email: string }) => m.email === "cache@veltrix.co").id;
    await app.call("PATCH", `${org}/members/${id}`, { token, body: { role: "finance" } });
    expect((await app.call("GET", `${org}/finance`, { token: member })).status).toBe(200);
    await app.call("DELETE", `${org}/members/${id}`, { token });
    expect((await app.call("GET", `${org}/finance`, { token: member })).status).toBe(401);
  });

  it("el tablero se sirve de caché y se recalcula tras un cambio hecho por la API", async () => {
    const first = (await app.call("GET", `${org}/dashboard`, { token })).body;
    // Un cambio que no pasa por esta copia (otra réplica) no se ve hasta que vence la caché.
    await app.database.db.insert(incomes).values({ id: "inc_cache", organizationId: "org_veltrix", description: "Fuera de la API", amount: 9_999_999, source: "confirmed", date: new Date().toISOString().slice(0, 10) });
    expect((await app.call("GET", `${org}/dashboard`, { token })).body).toBe(first);
    await app.call("POST", `${org}/finance/incomes`, { token, body: { description: "Por la API", amount: 1000, source: "confirmed" } });
    expect((await app.call("GET", `${org}/dashboard`, { token })).body).not.toBe(first);
  });

  it("OrgCache vence por tiempo y comparte el cálculo en curso", async () => {
    const cache = new OrgCache<number>(1000);
    let calls = 0;
    const compute = async () => { calls += 1; return calls; };
    const [a, b] = await Promise.all([cache.get("o", "k", compute, 0), cache.get("o", "k", compute, 10)]);
    expect([a, b, calls]).toEqual([1, 1, 1]);
    expect(await cache.get("o", "k", compute, 2000)).toBe(2);
    cache.invalidate("o");
    expect(await cache.get("o", "k", compute, 2001)).toBe(3);
  });
});

describe("búsqueda en el servidor", () => {
  it("busca en proyectos, finanzas, reuniones y oportunidades", async () => {
    await app.call("POST", `${org}/projects`, { token, body: { name: "Portal Zafiro", clientName: "Cliente Zafiro" } });
    await app.call("POST", `${org}/finance/expenses`, { token, body: { description: "Licencias Zafiro", amount: 5000, source: "confirmed" } });
    await app.call("POST", `${org}/meetings`, { token, body: { title: "Revisión semanal", startsAt: new Date().toISOString(), notes: "Hablamos del cliente Zafiro" } });
    const projects = (await app.call("GET", `${org}/projects?q=zafiro`, { token })).json();
    expect(projects.projects.map((p: { name: string }) => p.name)).toEqual(["Portal Zafiro"]);
    const finance = (await app.call("GET", `${org}/finance?q=zafiro`, { token })).json();
    expect(finance.expenses).toHaveLength(1);
    expect(finance.incomes).toHaveLength(0);
    expect(finance.page.expenses.total).toBe(1);
    expect(finance.summary).toBeDefined();
    expect((await app.call("GET", `${org}/meetings?q=zafiro`, { token })).json().meetings).toHaveLength(1);
    expect((await app.call("GET", `${org}/crm/opportunities?q=zzz-no-existe`, { token })).json().opportunities).toHaveLength(0);
  });

  it("los comodines de la búsqueda se toman como texto", async () => {
    expect((await app.call("GET", `${org}/projects?q=%25`, { token })).json().page.total).toBe(0);
    expect((await app.call("GET", `${org}/projects?q=_`, { token })).json().page.total).toBe(0);
  });

  it("Conocimiento usa texto completo en español (encuentra variantes de la palabra)", async () => {
    await app.call("POST", `${org}/knowledge`, { token, body: { title: "Política de reembolsos", content: "Los clientes pueden pedir la devolución de las facturas pagadas dentro de 30 días." } });
    const plural = (await app.call("GET", `${org}/knowledge?q=factura`, { token })).json();
    expect(plural.documents.map((d: { title: string }) => d.title)).toContain("Política de reembolsos");
    const partialTitle = (await app.call("GET", `${org}/knowledge?q=reembol`, { token })).json();
    expect(partialTitle.documents.map((d: { title: string }) => d.title)).toContain("Política de reembolsos");
    expect((await app.call("GET", `${org}/knowledge?q=inexistente`, { token })).json().documents).toHaveLength(0);
  });
});
