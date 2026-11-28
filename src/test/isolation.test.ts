import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { sql } from "drizzle-orm";
import { registeredRoutes } from "../router.js";
import { createTestApp, registerVerified, type TestApp } from "./helpers.js";

// Tablas con organization_id que a propósito no llevan RLS, con su motivo.
const SIN_RLS: Record<string, string> = {
  users: "el login busca el correo en todas las organizaciones; se filtra en código",
  sessions: "se resuelven antes de saber la organización"
};

let app: TestApp, demoOrg: string, other: { token: string; org: string };

beforeAll(async () => {
  app = await createTestApp();
  const token = await app.login();
  demoOrg = (await app.call("GET", "/auth/me", { token })).json().user.organization.id;
  other = await registerVerified(app, "Otra Empresa", "otra@empresa.test");
});
afterAll(async () => { await app.database.close?.(); });

const fill = (path: string, org: string) => path.replace(":org", org).replace(/:(\w+)/g, "00000000-0000-4000-8000-000000000000");

describe("aislamiento entre organizaciones", () => {
  it("ninguna ruta de organización responde a quien no es miembro", async () => {
    const orgRoutes = registeredRoutes().filter((item) => !item.public && item.path.includes(":org"));
    expect(orgRoutes.length).toBeGreaterThan(40);
    const leaks: string[] = [];
    for (const item of orgRoutes) {
      const response = await app.call(item.method, fill(item.path, demoOrg), { token: other.token, body: item.method === "GET" || item.method === "DELETE" ? undefined : {} });
      if (response.status !== 403) leaks.push(`${item.method} ${item.path} → ${response.status}`);
    }
    expect(leaks).toEqual([]);
  });

  it("toda tabla con organization_id tiene RLS activo y una política", async () => {
    const rows = (await app.database.db.execute(sql`
      select c.table_name as name, t.relrowsecurity as rls, exists(select 1 from pg_policies p where p.tablename = c.table_name) as policy
      from information_schema.columns c join pg_class t on t.relname = c.table_name
      where c.table_schema = 'public' and c.column_name = 'organization_id'`)) as unknown as { rows?: { name: string; rls: boolean; policy: boolean }[] };
    const list = (rows.rows ?? (rows as unknown as { name: string; rls: boolean; policy: boolean }[]));
    expect(list.length).toBeGreaterThan(20);
    const missing = list.filter((row) => !SIN_RLS[row.name] && !(row.rls && row.policy)).map((row) => row.name);
    expect(missing).toEqual([]);
  });

  it("con el rol de la API, PostgreSQL esconde las filas de otra organización aunque la consulta no filtre", async () => {
    const db = app.database.db;
    const [{ total }] = await rowsOf<{ total: number }>(db.execute(sql`select count(*)::int as total from leads where organization_id = ${demoOrg}`));
    expect(total).toBeGreaterThan(0);
    const seen = await db.transaction(async (tx) => {
      await tx.execute(sql`select set_config('role', 'veltrix_rls', true), set_config('app.org_id', ${other.org}, true)`);
      const tables = ["leads", "contacts", "companies", "invoices", "expenses", "projects", "tasks", "activities", "agents", "audit_events", "knowledge_documents", "organizations"];
      const counts: Record<string, number> = {};
      for (const table of tables) {
        const [row] = await rowsOf<{ total: number }>(tx.execute(sql.raw(table === "tasks" || table === "activities"
          // Tablas hijas (sin organization_id): la organización nueva no tiene ninguna, así que deben verse 0.
          ? `select count(*)::int as total from ${table}`
          : `select count(*)::int as total from ${table} where ${table === "organizations" ? "id" : "organization_id"} <> '${other.org}'`)));
        counts[table] = row.total;
      }
      return counts;
    });
    expect(Object.values(seen).every((count) => count === 0)).toBe(true);
  });

  it("no deja escribir filas a nombre de otra organización ni leer sin organización", async () => {
    const db = app.database.db;
    await expect(db.transaction(async (tx) => {
      await tx.execute(sql`select set_config('role', 'veltrix_rls', true), set_config('app.org_id', ${other.org}, true)`);
      await tx.execute(sql`update leads set score = 0 where organization_id = ${demoOrg}`);
      const [{ total }] = await rowsOf<{ total: number }>(tx.execute(sql`select count(*)::int as total from leads where organization_id = ${demoOrg} and score = 0`));
      expect(total).toBe(0);
      await tx.execute(sql`insert into companies (id, organization_id, name) values (gen_random_uuid(), ${demoOrg}, 'intrusa')`);
    })).rejects.toThrow();
    const empty = await db.transaction(async (tx) => {
      await tx.execute(sql`select set_config('role', 'veltrix_rls', true)`);
      return rowsOf<{ total: number }>(tx.execute(sql`select count(*)::int as total from leads`));
    });
    expect(empty[0].total).toBe(0);
  });
});

async function rowsOf<T>(query: Promise<unknown>): Promise<T[]> {
  const result = (await query) as { rows?: T[] } | T[];
  return Array.isArray(result) ? result : result.rows ?? [];
}
