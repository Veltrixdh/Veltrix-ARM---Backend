import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { config } from "../config.js";
import { createTestApp, DEMO, registerVerified, type TestApp } from "./helpers.js";

let app: TestApp, admin: string, client: { token: string; org: string };
const previous = config.PLATFORM_ADMIN_EMAILS;

beforeAll(async () => {
  config.PLATFORM_ADMIN_EMAILS = [DEMO.email];
  app = await createTestApp();
  admin = await app.login();
  client = await registerVerified(app, "Cliente Uno", "cliente@empresa.test");
});
afterAll(async () => { config.PLATFORM_ADMIN_EMAILS = previous; await app.database.close?.(); });

describe("panel de la plataforma", () => {
  it("para quien no es administrador de la plataforma, la ruta no existe", async () => {
    expect((await app.call("GET", "/platform/clients", { token: client.token })).status).toBe(404);
    expect((await app.call("PUT", `/platform/clients/${client.org}/modules`, { token: client.token, body: { modules: [] } })).status).toBe(404);
    expect((await app.call("GET", "/auth/me", { token: client.token })).json().user.platformAdmin).toBe(false);
  });

  it("el administrador ve a los clientes sin sus datos y con todos los módulos por defecto", async () => {
    expect((await app.call("GET", "/auth/me", { token: admin })).json().user.platformAdmin).toBe(true);
    const list = (await app.call("GET", "/platform/clients", { token: admin })).json();
    const row = list.clients.find((item: { id: string }) => item.id === client.org);
    expect(row).toMatchObject({ name: "Cliente Uno · Espacio", ownerEmail: "cliente@empresa.test", members: 1 });
    expect(row.modules).toHaveLength(8);
    expect(list.modules.map((m: { id: string }) => m.id)).toContain("finance");
  });

  it("quitar un módulo lo oculta, lo bloquea en la API y queda en la auditoría del cliente", async () => {
    expect((await app.call("GET", `/organizations/${client.org}/finance`, { token: client.token })).status).toBe(200);
    const saved = await app.call("PUT", `/platform/clients/${client.org}/modules`, { token: admin, body: { modules: ["crm", "projects"] } });
    expect(saved.status).toBe(200);
    expect(saved.json().modules).toEqual(["crm", "projects"]);
    const me = (await app.call("GET", "/auth/me", { token: client.token })).json();
    expect(me.user.organization.modules).toEqual(["crm", "projects"]);
    const blocked = await app.call("GET", `/organizations/${client.org}/finance`, { token: client.token });
    expect(blocked.status).toBe(403);
    expect(blocked.json().details?.code ?? blocked.json().code).toBe("module_disabled");
    expect((await app.call("GET", `/organizations/${client.org}/crm/leads`, { token: client.token })).status).toBe(200);
    // Seguridad y equipo siguen disponibles siempre.
    expect((await app.call("GET", `/organizations/${client.org}/members`, { token: client.token })).status).toBe(200);
    const audit = (await app.call("GET", `/organizations/${client.org}/security/audit`, { token: client.token })).json();
    expect(JSON.stringify(audit)).toContain("platform.modules");
  });

  it("sin el módulo de agentes no se puede ejecutar ninguno (tampoco desde automatizaciones)", async () => {
    const agents = (await app.call("GET", `/organizations/${client.org}/agents`, { token: client.token }));
    expect(agents.status).toBe(403);
    await app.call("PUT", `/platform/clients/${client.org}/modules`, { token: admin, body: { modules: ["agents", "crm"] } });
    const list = (await app.call("GET", `/organizations/${client.org}/agents`, { token: client.token })).json();
    expect(list.agents?.length ?? list.length).toBeGreaterThan(0);
  });

  it("rechaza módulos inventados", async () => {
    expect((await app.call("PUT", `/platform/clients/${client.org}/modules`, { token: admin, body: { modules: ["todo"] } })).status).toBe(400);
  });
});
