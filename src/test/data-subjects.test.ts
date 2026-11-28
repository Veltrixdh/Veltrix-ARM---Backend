import { beforeAll, describe, expect, it } from "vitest";
import { createTestApp, registerVerified, type TestApp } from "./helpers.js";

let app: TestApp, token: string, org: string;
const EMAIL = "Titular.Datos@Correo.test";
beforeAll(async () => {
  app = await createTestApp();
  token = await app.login();
  org = (await app.call("GET", "/auth/me", { token })).json().user.organization.id;
});

describe("derechos de las personas (buscar, exportar, borrar)", () => {
  it("encuentra, exporta y borra a una persona sin tocar lo contable", async () => {
    const lead = await app.call("POST", `/organizations/${org}/crm/leads`, { token, body: { name: "Titular de Datos", email: EMAIL, company: "Empresa Titular SAS", source: "Web" } });
    expect(lead.status).toBe(201);
    const leadId = lead.json().id;
    expect((await app.call("POST", `/organizations/${org}/crm/leads/${leadId}/activities`, { token, body: { type: "call", body: "Llamada de seguimiento" } })).status).toBe(201);
    expect((await app.call("POST", `/organizations/${org}/crm/leads/${leadId}/convert`, { token })).status).toBe(201);
    expect((await app.call("POST", `/organizations/${org}/meetings`, { token, body: { title: "Reunión con el titular", startsAt: "2026-12-01T15:00:00.000Z", participants: ["Ana Pérez", "titular.datos@correo.test"], notes: "Escribirle a titular.datos@correo.test" } })).status).toBe(201);

    const found = await app.call("POST", `/organizations/${org}/privacy/subjects/search`, { token, body: { email: EMAIL } });
    expect(found.status).toBe(200);
    expect(found.json().erasable).toMatchObject({ leads: 1, activities: expect.any(Number), contacts: 1, meetingParticipations: 1 });
    expect(found.json().review.meetingNotes).toHaveLength(1);

    const exported = (await app.call("POST", `/organizations/${org}/privacy/subjects/export`, { token, body: { email: EMAIL } })).json();
    expect(exported.leads[0].email).toBe(EMAIL.toLowerCase());
    expect(exported.leads[0].activities.some((activity: { body: string }) => activity.body === "Llamada de seguimiento")).toBe(true);

    expect((await app.call("POST", `/organizations/${org}/privacy/subjects/erase`, { token, body: { email: EMAIL } })).status).toBe(400);
    const erased = await app.call("POST", `/organizations/${org}/privacy/subjects/erase`, { token, body: { email: EMAIL, confirm: true } });
    expect(erased.status).toBe(200);
    expect(erased.json().erased).toMatchObject({ leads: 1, contacts: 1, meetingParticipations: 1 });

    const after = (await app.call("POST", `/organizations/${org}/privacy/subjects/search`, { token, body: { email: EMAIL } })).json();
    expect(after.erasable).toEqual({ leads: 0, activities: 0, contacts: 0, meetingParticipations: 0 });
    expect((await app.call("GET", `/organizations/${org}/crm/leads/${leadId}`, { token })).status).toBe(404);

    // La auditoría guarda una huella, no el correo.
    const audit = JSON.stringify((await app.call("GET", `/organizations/${org}/security/audit`, { token })).json());
    expect(audit).toContain("privacy.subject_erase");
    expect(audit.toLowerCase()).not.toContain("titular.datos@correo.test");
  });

  it("solo con permiso de seguridad y dentro de la propia organización", async () => {
    const outsider = await registerVerified(app, "Ajena", "ajena@empresa.test");
    expect((await app.call("POST", `/organizations/${org}/privacy/subjects/search`, { token: outsider.token, body: { email: EMAIL } })).status).toBe(403);
  });
});
