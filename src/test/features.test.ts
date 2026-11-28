import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { beforeAll, describe, expect, it } from "vitest";
import { connectDatabase } from "../db/client.js";
import { leads } from "../db/schema.js";
import { seedDemo } from "../seed.js";
import { CONSENT, createTestApp, DEMO, registerVerified, tokenFromMail, type TestApp } from "./helpers.js";

let app: TestApp;
let token: string;
const org = "/organizations/org_veltrix";
beforeAll(async () => { app = await createTestApp(); token = await app.login(); });

describe("persistencia", () => {
  it("los datos sobreviven a un reinicio de la base", async () => {
    const dir = mkdtempSync(join(tmpdir(), "veltrix-"));
    try {
      const first = await connectDatabase(`pglite://${dir}`);
      await seedDemo(first.db, DEMO);
      await first.db.update(leads).set({ name: "Mariana Persistente" });
      await first.close();
      const second = await connectDatabase(`pglite://${dir}`);
      const rows = await second.db.select().from(leads);
      expect(rows.map((row) => row.name)).toContain("Mariana Persistente");
      expect(await seedDemo(second.db, DEMO)).toBe(false);
      await second.close();
    } finally { rmSync(dir, { recursive: true, force: true }); }
  });
});

describe("crear, editar y borrar", () => {
  it("CRM: lead completo con actividad, conversión y oportunidad", async () => {
    const created = await app.call("POST", `${org}/crm/leads`, { token, body: { name: "Sofía", email: "sofia@andes.co", company: "Andes", source: "Referido" } });
    expect(created.status).toBe(201);
    const id = created.json().lead.id;
    const updated = await app.call("PATCH", `${org}/crm/leads/${id}`, { token, body: { stage: "contacted", campaign: "Diciembre" } });
    expect(updated.json()).toMatchObject({ stage: "contacted", campaign: "Diciembre" });
    expect((await app.call("POST", `${org}/crm/leads/${id}/activities`, { token, body: { type: "call", body: "Llamada inicial" } })).status).toBe(201);
    // La automatización de ejemplo «Lead nuevo a seguimiento» agrega su propia nota al crear el lead.
    const activities = (await app.call("GET", `${org}/crm/leads/${id}`, { token })).json().activities as { type: string; body: string }[];
    expect(activities.map((activity) => activity.type).sort()).toEqual(["call", "note"]);
    expect(activities.find((activity) => activity.type === "note")?.body).toContain("Seguimiento automático");
    const converted = (await app.call("POST", `${org}/crm/leads/${id}/convert`, { token })).json();
    const opp = await app.call("PATCH", `${org}/crm/opportunities/${converted.opportunity.id}`, { token, body: { stage: "won", value: 9_000_000 } });
    expect(opp.json()).toMatchObject({ stage: "won", value: 9_000_000 });
    const project = await app.call("POST", `${org}/projects/from-opportunity`, { token, body: { opportunityId: converted.opportunity.id } });
    expect(project.status).toBe(201);
    expect((await app.call("POST", `${org}/projects/from-opportunity`, { token, body: { opportunityId: converted.opportunity.id } })).status).toBe(409);
    expect((await app.call("DELETE", `${org}/crm/leads/${id}`, { token })).status).toBe(204);
    expect((await app.call("GET", `${org}/crm/leads/${id}`, { token })).status).toBe(404);
  });

  it("rechaza un PATCH vacío", async () => {
    const result = await app.call("PATCH", `${org}/crm/leads/lead_mariana`, { token, body: {} });
    expect(result.status).toBe(400);
  });

  it("Proyectos y tareas", async () => {
    const project = (await app.call("POST", `${org}/projects`, { token, body: { name: "Portal clientes", clientName: "BioAndes", dueDate: "2027-02-01" } })).json();
    const task = (await app.call("POST", `${org}/projects/${project.id}/tasks`, { token, body: { title: "Diseño", priority: "high" } })).json();
    expect((await app.call("PATCH", `${org}/projects/${project.id}/tasks/${task.id}`, { token, body: { status: "done" } })).json().status).toBe("done");
    expect((await app.call("PATCH", `${org}/projects/${project.id}`, { token, body: { status: "blocked" } })).json().status).toBe("blocked");
    expect((await app.call("GET", `${org}/projects/${project.id}`, { token })).json().tasks).toHaveLength(1);
    expect((await app.call("DELETE", `${org}/projects/${project.id}/tasks/${task.id}`, { token })).status).toBe(204);
    expect((await app.call("DELETE", `${org}/projects/${project.id}`, { token })).status).toBe(204);
  });

  it("Finanzas: ingresos, gastos y facturas", async () => {
    const income = (await app.call("POST", `${org}/finance/incomes`, { token, body: { description: "Consultoría", amount: 1_500_000.5, source: "confirmed" } })).json();
    expect(income.amount).toBe(1_500_000.5);
    expect((await app.call("PATCH", `${org}/finance/incomes/${income.id}`, { token, body: { amount: 2_000_000 } })).json().amount).toBe(2_000_000);
    const invoice = (await app.call("POST", `${org}/finance/invoices`, { token, body: { clientName: "Andes", amount: 500_000, dueDate: "2026-01-10", status: "sent" } })).json();
    expect((await app.call("PATCH", `${org}/finance/invoices/${invoice.id}`, { token, body: { status: "paid" } })).json().status).toBe("paid");
    const csv = await app.call("GET", `${org}/finance/export`, { token });
    expect(csv.headers["content-type"]).toContain("text/csv");
    expect(csv.body).toContain("Consultoría");
    for (const path of [`incomes/${income.id}`, `invoices/${invoice.id}`]) expect((await app.call("DELETE", `${org}/finance/${path}`, { token })).status).toBe(204);
  });

  it("Agentes: un agente pausado no se ejecuta; activo, ejecuta y termina", async () => {
    const agents = (await app.call("GET", `${org}/agents`, { token })).json().agents;
    const paused = agents.find((agent: { status: string }) => agent.status === "paused");
    expect((await app.call("POST", `${org}/agents/${paused.id}/runs`, { token, body: { input: "Analiza" } })).status).toBe(409);
    await app.call("PATCH", `${org}/agents/${paused.id}`, { token, body: { status: "active" } });
    const run = (await app.call("POST", `${org}/agents/${paused.id}/runs`, { token, body: { input: "Analiza la semana" } })).json();
    expect(run.status).toBe("completed");
    expect(run.mode).toBe("simulado");
    expect(run.transcript).toBeUndefined();
    expect((await app.call("POST", `${org}/agents/${paused.id}/runs/${run.id}/approve`, { token })).status).toBe(409);
  });

  it("Automatizaciones: pausar, ejecutar y resolver aprobaciones", async () => {
    const auto = (await app.call("POST", `${org}/automations`, { token, body: { name: "Factura vencida", trigger: "invoice.overdue", action: "enviar recordatorio", requiresApproval: true } })).json();
    const run = (await app.call("POST", `${org}/automations/${auto.id}/run`, { token })).json().run;
    expect(run.status).toBe("waiting_approval");
    const approval = (await app.call("GET", `${org}/automations/${auto.id}`, { token })).json().approvals[0];
    expect((await app.call("POST", `${org}/approvals/${approval.id}/reject`, { token })).json().status).toBe("rejected");
    expect((await app.call("GET", `${org}/automations/${auto.id}`, { token })).json().runs[0].status).toBe("cancelled");
    await app.call("PATCH", `${org}/automations/${auto.id}`, { token, body: { paused: true } });
    expect((await app.call("POST", `${org}/automations/${auto.id}/run`, { token })).status).toBe(409);
    expect((await app.call("DELETE", `${org}/automations/${auto.id}`, { token })).status).toBe(204);
  });

  it("Conocimiento: crear, buscar y borrar documentos", async () => {
    const doc = (await app.call("POST", `${org}/knowledge`, { token, body: { title: "Política de descuentos", content: "Máximo 15% sin aprobación", tags: ["ventas"] } })).json();
    expect((await app.call("GET", `${org}/knowledge/search?q=descuentos`, { token })).json().results.map((r: { id: string }) => r.id)).toContain(doc.id);
    expect((await app.call("GET", `${org}/knowledge/search?q=${encodeURIComponent("Máx%")}`, { token })).json().results).toHaveLength(0);
    expect((await app.call("DELETE", `${org}/knowledge/${doc.id}`, { token })).status).toBe(204);
  });

  it("registra cada cambio en la auditoría", async () => {
    const events = (await app.call("GET", `${org}/security/audit`, { token })).json().events.map((event: { action: string }) => event.action);
    expect(events).toEqual(expect.arrayContaining(["lead.create", "lead.update", "lead.delete", "income.update", "approval.reject", "session.login"]));
  });
});

describe("dashboard con datos reales", () => {
  it("calcula ingresos, cartera y decisiones desde la base", async () => {
    const fresh = await createTestApp();
    const freshToken = await fresh.login();
    const summary = (await fresh.call("GET", `${org}/dashboard?period=30d`, { token: freshToken })).json();
    expect(summary.metrics.revenue.value).toBe(12_850_000);
    expect(summary.metrics.pipeline.value).toBe(18_400_000 + 29_800_000);
    expect(summary.metrics.activeAgents.value).toBe(5);
    expect(summary.attention.some((item: { type: string }) => item.type === "approval")).toBe(true);
    await fresh.call("POST", `${org}/finance/incomes`, { token: freshToken, body: { description: "Nuevo pago", amount: 1_000_000, source: "confirmed" } });
    const after = (await fresh.call("GET", `${org}/dashboard?period=30d`, { token: freshToken })).json();
    expect(after.metrics.revenue.value).toBe(13_850_000);
    expect(after.activity[0].title).toContain("registró un ingreso");
  });

  it("una organización nueva ve ceros, no cifras inventadas", async () => {
    const created = await registerVerified(app, "Nueva", "nueva@empresa.co");
    const summary = (await app.call("GET", `/organizations/${created.org}/dashboard`, { token: created.token })).json();
    expect(summary.metrics.revenue.value).toBe(0);
    expect(summary.metrics.pipeline.value).toBe(0);
    expect(summary.metrics.activeAgents.value).toBe(0);
  });
});

describe("miembros e invitaciones", () => {
  it("invita por correo, el invitado acepta y entra con su rol", async () => {
    const invite = await app.call("POST", `${org}/invitations`, { token, body: { email: "Carla@Veltrix.co", role: "sales" } });
    expect(invite.status).toBe(201);
    const mail = app.outbox.at(-1)!;
    expect(mail.to).toBe("carla@veltrix.co");
    const inviteToken = tokenFromMail(mail.text)!;
    expect((await app.call("GET", `/invitations/${inviteToken}`)).json()).toMatchObject({ email: "carla@veltrix.co", role: "sales", organization: { name: "Veltrix Studio" } });
    const accepted = await app.call("POST", "/invitations/accept", { body: { token: inviteToken, name: "Carla Ruiz", password: "ClaveSegura2026", ...CONSENT } });
    expect(accepted.status).toBe(201);
    expect(accepted.json().user).toMatchObject({ role: "sales", organization: { id: "org_veltrix" } });
    expect((await app.call("POST", "/invitations/accept", { body: { token: inviteToken, name: "Otra", password: "ClaveSegura2026", ...CONSENT } })).status).toBe(404);
    const carla = await app.login("carla@veltrix.co", "ClaveSegura2026");
    expect((await app.call("GET", `${org}/crm/leads`, { token: carla })).status).toBe(200);
    expect((await app.call("GET", `${org}/finance`, { token: carla })).status).toBe(403);
  });

  it("cambia roles, protege al último propietario y quita miembros", async () => {
    const members = (await app.call("GET", `${org}/members`, { token })).json().members;
    const carla = members.find((member: { email: string }) => member.email === "carla@veltrix.co");
    expect((await app.call("PATCH", `${org}/members/${carla.id}`, { token, body: { role: "finance" } })).json().role).toBe("finance");
    expect((await app.call("PATCH", `${org}/members/usr_owner`, { token, body: { role: "admin" } })).status).toBe(409);
    expect((await app.call("DELETE", `${org}/members/usr_owner`, { token })).status).toBe(409);
    expect((await app.call("DELETE", `${org}/members/${carla.id}`, { token })).status).toBe(204);
    expect((await app.call("POST", "/auth/login", { body: { email: "carla@veltrix.co", password: "ClaveSegura2026" } })).status).toBe(401);
  });

  it("un rol sin permiso no puede invitar", async () => {
    await app.call("POST", `${org}/invitations`, { token, body: { email: "lector@veltrix.co", role: "reader" } });
    const inviteToken = tokenFromMail(app.outbox.at(-1)!.text)!;
    await app.call("POST", "/invitations/accept", { body: { token: inviteToken, name: "Lector", password: "ClaveSegura2026", ...CONSENT } });
    const reader = await app.login("lector@veltrix.co", "ClaveSegura2026");
    expect((await app.call("POST", `${org}/invitations`, { token: reader, body: { email: "x@y.co", role: "admin" } })).status).toBe(403);
  });
});

describe("recuperación de contraseña", () => {
  it("envía un enlace de un solo uso, cambia la contraseña y cierra sesiones", async () => {
    const before = await app.login();
    const before2 = app.outbox.length;
    expect((await app.call("POST", "/auth/recovery/request", { body: { email: "nadie@veltrix.co" } })).status).toBe(202);
    expect((await app.call("POST", "/auth/recovery/request", { body: { email: DEMO.email } })).status).toBe(202);
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(app.outbox.length).toBe(before2 + 1);
    const resetToken = tokenFromMail(app.outbox.at(-1)!.text)!;
    expect((await app.call("POST", "/auth/recovery/confirm", { body: { token: resetToken, password: "NuevaClave2027" } })).status).toBe(200);
    expect((await app.call("POST", "/auth/recovery/confirm", { body: { token: resetToken, password: "OtraClave2028" } })).status).toBe(400);
    expect((await app.call("GET", "/auth/me", { token: before })).status).toBe(401);
    expect((await app.call("POST", "/auth/login", { body: DEMO })).status).toBe(401);
    expect((await app.call("POST", "/auth/login", { body: { email: DEMO.email, password: "NuevaClave2027" } })).status).toBe(200);
  });
});
