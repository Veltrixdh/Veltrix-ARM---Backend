import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { eq, sql } from "drizzle-orm";
import { activities, memories } from "../db/schema.js";
import { reencryptFields } from "../field-encryption.js";
import { createTestApp, type TestApp } from "./helpers.js";

let app: TestApp;
beforeAll(async () => { app = await createTestApp(); });
afterAll(async () => { await app.database.close?.(); });

const raw = async (query: ReturnType<typeof sql>) => {
  const result = (await app.database.db.execute(query)) as unknown as { rows?: Record<string, string>[] } | Record<string, string>[];
  return Array.isArray(result) ? result : result.rows ?? [];
};

describe("cifrado por campo", () => {
  it("guarda cifradas las notas de actividad y la API las devuelve en claro", async () => {
    const token = await app.login();
    const org = (await app.call("GET", "/auth/me", { token })).json().user.organization.id;
    const lead = (await app.call("GET", `/organizations/${org}/crm/leads?limit=1`, { token })).json().leads[0];
    const created = await app.call("POST", `/organizations/${org}/crm/leads/${lead.id}/activities`, { token, body: { type: "note", body: "Cliente con diagnóstico médico reservado" } });
    expect(created.status).toBe(201);
    const [stored] = await raw(sql`select body from activities where id = ${created.json().id}`);
    expect(stored.body.startsWith("v1.")).toBe(true);
    expect(stored.body).not.toContain("diagnóstico");
    const [row] = await app.database.db.select().from(activities).where(eq(activities.id, created.json().id));
    expect(row.body).toBe("Cliente con diagnóstico médico reservado");
  });

  it("el mantenimiento cifra lo que quedó en claro de antes", async () => {
    const [memory] = await app.database.db.select().from(memories).limit(1);
    await app.database.db.execute(sql`update memories set content = 'texto anterior en claro' where id = ${memory.id}`);
    expect(await reencryptFields(app.database.db)).toBeGreaterThan(0);
    const [stored] = await raw(sql`select content from memories where id = ${memory.id}`);
    expect(stored.content.startsWith("v1.")).toBe(true);
    const [row] = await app.database.db.select().from(memories).where(eq(memories.id, memory.id));
    expect(row.content).toBe("texto anterior en claro");
    expect(await reencryptFields(app.database.db)).toBe(0);
  });
});
