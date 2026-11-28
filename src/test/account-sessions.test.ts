import { beforeAll, describe, expect, it } from "vitest";
import { createTestApp, registerVerified, type TestApp } from "./helpers.js";

let app: TestApp;
beforeAll(async () => { app = await createTestApp(); });

const UA_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/605.1.15 Version/17.0 Safari/605.1.15";
const UA_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36";

async function loginFrom(email: string, password: string, ip: string, userAgent: string) {
  const result = await app.call("POST", "/auth/login", { body: { email, password }, ip, headers: { "user-agent": userAgent } });
  expect(result.status).toBe(200);
  return /veltrix_session=([^;]+)/.exec(result.headers["set-cookie"])![1];
}

describe("seguridad de la cuenta propia", () => {
  const email = "sesiones@empresa.test", password = "ClaveSegura2026";

  it("lista las sesiones con su origen, avisa del equipo nuevo y deja cerrar las demás", async () => {
    await registerVerified(app, "Sesiones", email, password);
    const first = await loginFrom(email, password, "198.51.100.7", UA_MAC);
    const before = app.outbox.length;
    const second = await loginFrom(email, password, "203.0.113.9", UA_WIN);
    await new Promise((resolve) => setTimeout(resolve, 5));
    const alert = app.outbox.slice(before).find((mail) => mail.to === email && mail.subject.startsWith("Nuevo inicio de sesión"));
    expect(alert?.text).toContain("Chrome en Windows");
    expect(alert?.text).toContain("203.0.113.9");

    // Desde el mismo equipo no se repite el aviso.
    const quiet = app.outbox.length;
    await loginFrom(email, password, "203.0.113.9", UA_WIN);
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(app.outbox.slice(quiet).some((mail) => mail.subject.startsWith("Nuevo inicio"))).toBe(false);

    const list = (await app.call("GET", "/auth/sessions", { token: second })).json().sessions as { id: string; ip: string; current: boolean }[];
    expect(list.length).toBeGreaterThanOrEqual(3);
    expect(list.filter((item) => item.current)).toHaveLength(1);
    expect(list.find((item) => item.current)!.ip).toBe("203.0.113.9");

    const mac = list.find((item) => item.ip === "198.51.100.7")!;
    expect((await app.call("DELETE", `/auth/sessions/${mac.id}`, { token: second })).status).toBe(204);
    expect((await app.call("GET", "/auth/me", { token: first })).status).toBe(401);
    expect((await app.call("DELETE", `/auth/sessions/${list.find((item) => item.current)!.id}`, { token: second })).status).toBe(409);

    const closed = (await app.call("POST", "/auth/sessions/revoke-others", { token: second })).json().closedSessions;
    expect(closed).toBeGreaterThanOrEqual(1);
    expect((await app.call("GET", "/auth/sessions", { token: second })).json().sessions).toHaveLength(1);
  });

  it("cambia la contraseña con la actual, cierra las otras sesiones y avisa por correo", async () => {
    const keep = await loginFrom(email, password, "203.0.113.9", UA_WIN);
    const other = await loginFrom(email, password, "198.51.100.7", UA_MAC);
    expect((await app.call("POST", "/auth/password", { token: keep, body: { currentPassword: "otra-cosa-123", newPassword: "NuevaClave-2026!" } })).status).toBe(403);
    expect((await app.call("POST", "/auth/password", { token: keep, body: { currentPassword: password, newPassword: "corta" } })).status).toBe(400);
    const changed = await app.call("POST", "/auth/password", { token: keep, body: { currentPassword: password, newPassword: "NuevaClave-2026!" } });
    expect(changed.status).toBe(200);
    expect(changed.json().closedSessions).toBeGreaterThanOrEqual(1);
    expect((await app.call("GET", "/auth/me", { token: other })).status).toBe(401);
    expect((await app.call("GET", "/auth/me", { token: keep })).status).toBe(200);
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(app.outbox.some((mail) => mail.to === email && mail.subject === "Tu contraseña de Veltrix cambió")).toBe(true);
    expect((await app.call("POST", "/auth/login", { body: { email, password } })).status).toBe(401);
    expect((await app.call("POST", "/auth/login", { body: { email, password: "NuevaClave-2026!" } })).status).toBe(200);
  });
});
