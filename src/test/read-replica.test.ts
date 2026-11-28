import { beforeAll, describe, expect, it } from "vitest";
import { registeredRoutes } from "../router.js";
import { createTestApp, type TestApp } from "./helpers.js";

// La "réplica" es la misma base, pero el router abre la transacción en modo solo lectura:
// si algún GET escribiera, PostgreSQL lo rechazaría y aquí saldría un 500.
let app: TestApp, token: string, org: string;
beforeAll(async () => {
  app = await createTestApp({ replica: true });
  token = await app.login();
  org = (await app.call("GET", "/auth/me", { token })).json().user.organization.id;
});

describe("lecturas desde una réplica", () => {
  it("todas las rutas GET de organización funcionan en transacciones de solo lectura", async () => {
    const ids: Record<string, string> = {};
    const lead = (await app.call("GET", `/organizations/${org}/crm/leads?limit=1`, { token })).json().leads[0];
    ids.id = lead.id;
    const failures: string[] = [];
    for (const item of registeredRoutes().filter((route) => route.method === "GET" && route.path.includes(":org"))) {
      const url = item.path.replace(":org", org).replace(/:(\w+)/g, (_, key: string) => ids[key] ?? "inexistente");
      const response = await app.call("GET", url, { token });
      if (response.status >= 500) failures.push(`${item.path} → ${response.status} ${response.body.slice(0, 120)}`);
    }
    expect(failures).toEqual([]);
  });

  it("después de escribir, la persona lee de la base principal", async () => {
    const created = await app.call("POST", `/organizations/${org}/crm/leads`, { token, body: { name: "Lectura Propia", email: "lectura@propia.co", company: "Propia SAS", source: "Web" } });
    expect(created.status).toBe(201);
    const list = (await app.call("GET", `/organizations/${org}/crm/leads?q=Propia`, { token })).json();
    expect(list.leads.some((lead: { email: string }) => lead.email === "lectura@propia.co")).toBe(true);
  });
});
