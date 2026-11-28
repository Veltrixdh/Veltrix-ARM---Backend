import { beforeAll, describe, expect, it } from "vitest";
import { CONSENT, createTestApp, DEMO, registerVerified, tokenFromMail, type TestApp } from "./helpers.js";

let app: TestApp;
beforeAll(async () => { app = await createTestApp(); });

describe("robustez de la API", () => {
  it("responde 400 a un JSON mal formado en lugar de caerse", async () => {
    const result = await app.call("POST", "/auth/login", { raw: "{bad" });
    expect(result.status).toBe(400);
    expect(result.json().error).toMatch(/JSON/);
    expect((await app.call("GET", "/health")).json().database).toBe("ok");
  });

  it("rechaza cuerpos demasiado grandes (413) y contenido que no es JSON (415)", async () => {
    expect((await app.call("POST", "/auth/login", { body: { email: "a@b.co", password: "x".repeat(1_100_000) } })).status).toBe(413);
    expect((await app.call("POST", "/auth/login", { raw: "email=a", headers: { "content-type": "text/plain" } })).status).toBe(415);
  });

  it("devuelve el campo inválido al validar", async () => {
    const token = await app.login();
    const result = await app.call("POST", "/organizations/org_veltrix/finance/incomes", { token, body: { description: "Pago", amount: -5, source: "confirmed" } });
    expect(result.status).toBe(400);
    expect(result.json().details.fields[0].field).toBe("amount");
  });

  it("responde 404 y 405 en rutas desconocidas", async () => {
    const token = await app.login();
    expect((await app.call("GET", "/no-existe", { token })).status).toBe(404);
    expect((await app.call("PUT", "/organizations/org_veltrix/agents", { token })).status).toBe(405);
  });

  it("responde el preflight CORS e incluye cabeceras de seguridad", async () => {
    const preflight = await app.call("OPTIONS", "/auth/login");
    expect(preflight.status).toBe(204);
    expect(preflight.headers["access-control-allow-credentials"]).toBe("true");
    expect(preflight.headers["access-control-allow-methods"]).toContain("PATCH");
    const health = await app.call("GET", "/health");
    expect(health.headers["x-content-type-options"]).toBe("nosniff");
    expect(health.headers["content-security-policy"]).toContain("frame-ancestors 'none'");
  });
});

describe("autenticación", () => {
  it("inicia sesión sin importar mayúsculas y devuelve todos los permisos", async () => {
    const result = await app.call("POST", "/auth/login", { body: { email: "  DEMO@Veltrix.local ", password: DEMO.password } });
    expect(result.status).toBe(200);
    expect(result.headers["set-cookie"]).toMatch(/HttpOnly/);
    expect(result.json().permissions).toContain("finance:write");
  });

  it("bloquea el login tras 5 intentos fallidos, aunque cambie X-Forwarded-For", async () => {
    const ip = "203.0.113.7";
    for (let attempt = 0; attempt < 5; attempt += 1) {
      const failed = await app.call("POST", "/auth/login", { body: { email: DEMO.email, password: "incorrecta" }, ip, headers: { "x-forwarded-for": `198.51.100.${attempt}` } });
      expect(failed.status).toBe(401);
    }
    const blocked = await app.call("POST", "/auth/login", { body: DEMO, ip });
    expect(blocked.status).toBe(429);
    expect(blocked.headers["retry-after"]).toBeDefined();
  });

  it("exige contraseñas fuertes, autorización de datos y confirmar el correo antes de entrar", async () => {
    expect((await app.call("POST", "/auth/register", { body: { name: "Ana", email: "ana@empresa.co", password: "corta", ...CONSENT } })).status).toBe(400);
    expect((await app.call("POST", "/auth/register", { body: { name: "Ana", email: "ana@empresa.co", password: "Clave-de-11" , ...CONSENT } })).status).toBe(400);
    const noConsent = await app.call("POST", "/auth/register", { body: { name: "Ana", email: "ana@empresa.co", password: "ClaveSegura2026" } });
    expect(noConsent.status).toBe(400);
    const created = await app.call("POST", "/auth/register", { body: { name: "Ana", email: "Ana@Empresa.co", password: "ClaveSegura2026", ...CONSENT } });
    expect(created.status).toBe(202);
    expect(created.headers["set-cookie"]).toBeUndefined();
    const blocked = await app.call("POST", "/auth/login", { body: { email: "ana@empresa.co", password: "ClaveSegura2026" } });
    expect(blocked.status).toBe(403);
    expect(blocked.json().details.code).toBe("email_not_verified");
    await new Promise((resolve) => setTimeout(resolve, 5));
    const mail = app.outbox.at(-1)!;
    expect(mail.to).toBe("ana@empresa.co");
    const token = tokenFromMail(mail.text)!;
    const verified = await app.call("POST", "/auth/verify", { body: { token } });
    expect(verified.status).toBe(200);
    expect(verified.json().user.email).toBe("ana@empresa.co");
    expect((await app.call("POST", "/auth/verify", { body: { token } })).status).toBe(400);
    expect((await app.call("POST", "/auth/login", { body: { email: "ana@empresa.co", password: "ClaveSegura2026" } })).status).toBe(200);
    const consents = await app.database.db.execute("select document, version from consents where email = 'ana@empresa.co' order by document");
    expect((consents as unknown as { rows?: unknown[] }).rows ?? consents).toHaveLength(2);
  });

  it("no revela si un correo ya está registrado", async () => {
    const before = app.outbox.length;
    const again = await app.call("POST", "/auth/register", { body: { name: "Otra", email: DEMO.email, password: "ClaveSegura2026", ...CONSENT } });
    expect(again.status).toBe(202);
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(app.outbox.length).toBe(before + 1);
    expect(app.outbox.at(-1)!.subject).toContain("Ya tienes una cuenta");
    expect((await app.call("POST", "/auth/login", { body: DEMO })).status).toBe(200);
  });

  it("cierra la sesión y deja de aceptar el token", async () => {
    const token = await app.login();
    expect((await app.call("POST", "/auth/logout", { token })).status).toBe(204);
    expect((await app.call("GET", "/auth/me", { token })).status).toBe(401);
  });
});

describe("aislamiento y permisos", () => {
  it("una organización nueva no ve datos de otra", async () => {
    const { token, org } = await registerVerified(app, "Luis", "luis@otra.co");
    expect((await app.call("GET", "/organizations/org_veltrix/finance", { token })).status).toBe(403);
    expect((await app.call("GET", `/organizations/${org}/crm/leads`, { token })).json().leads).toHaveLength(0);
    const agents = (await app.call("GET", `/organizations/${org}/agents`, { token })).json().agents;
    expect(agents).toHaveLength(8);
    expect(agents.every((agent: { status: string }) => agent.status === "paused")).toBe(true);
  });

  it("no deja editar registros de otra organización aunque se conozca el id", async () => {
    const { token, org } = await registerVerified(app, "Eva", "eva@otra.co");
    expect((await app.call("PATCH", `/organizations/${org}/crm/leads/lead_mariana`, { token, body: { name: "Hackeado" } })).status).toBe(404);
    expect((await app.call("DELETE", `/organizations/${org}/finance/incomes/income_1`, { token })).status).toBe(404);
  });

  it("exige https en el endpoint de integraciones", async () => {
    const token = await app.login();
    const [integration] = (await app.call("GET", "/organizations/org_veltrix/integrations", { token })).json().integrations;
    const result = await app.call("PATCH", `/organizations/org_veltrix/integrations/${integration.id}`, { token, body: { endpoint: "http://169.254.169.254/latest" } });
    expect(result.status).toBe(400);
  });
});
