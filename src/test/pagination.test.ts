import { beforeAll, describe, expect, it } from "vitest";
import type { IncomingMessage } from "node:http";
import { config } from "../config.js";
import { calculateFinance, getFinanceData, financeSummary } from "../finance.js";
import { clientIp } from "../http.js";
import { createTestApp, type TestApp } from "./helpers.js";

let app: TestApp;
let token: string;
const org = "/organizations/org_veltrix";
beforeAll(async () => { app = await createTestApp(); token = await app.login(); });

describe("paginación de las listas", () => {
  it("devuelve una página con total y hasMore, y la siguiente con offset", async () => {
    for (let i = 0; i < 7; i += 1) await app.call("POST", `${org}/crm/leads`, { token, body: { name: `Paginado ${i}`, email: `p${i}@paginado.co`, company: "Paginado SAS", source: "Prueba" } });
    const first = (await app.call("GET", `${org}/crm/leads?limit=4`, { token })).json();
    expect(first.leads).toHaveLength(4);
    expect(first.page).toMatchObject({ limit: 4, offset: 0, hasMore: true });
    const total = first.page.total as number;
    expect(total).toBeGreaterThanOrEqual(7);
    const rest = (await app.call("GET", `${org}/crm/leads?limit=4&offset=4`, { token })).json();
    expect(rest.page.offset).toBe(4);
    const ids = new Set([...first.leads, ...rest.leads].map((lead: { id: string }) => lead.id));
    expect(ids.size).toBe(first.leads.length + rest.leads.length);
    expect(first.filters.sources).toContain("Prueba");
  });

  it("busca por texto en el servidor", async () => {
    const result = (await app.call("GET", `${org}/crm/leads?q=paginado&limit=100`, { token })).json();
    expect(result.page.total).toBe(7);
    expect(result.leads.every((lead: { company: string }) => lead.company === "Paginado SAS")).toBe(true);
  });

  it("limita a 50 por defecto y rechaza límites fuera de rango", async () => {
    expect((await app.call("GET", `${org}/crm/leads`, { token })).json().page.limit).toBe(50);
    for (const query of ["limit=0", "limit=501", "limit=abc", "offset=-1"]) {
      const response = await app.call("GET", `${org}/crm/leads?${query}`, { token });
      expect(response.status, query).toBe(400);
    }
  });

  it("pagina finanzas, proyectos, oportunidades, reuniones y documentos", async () => {
    const finance = (await app.call("GET", `${org}/finance?limit=1`, { token })).json();
    expect(finance.incomes.length).toBeLessThanOrEqual(1);
    expect(finance.page.incomes).toMatchObject({ limit: 1, offset: 0 });
    for (const [path, key] of [["projects", "projects"], ["crm/opportunities", "opportunities"], ["meetings", "meetings"], ["knowledge", "documents"]]) {
      const body = (await app.call("GET", `${org}/${path}?limit=1`, { token })).json();
      expect(body[key].length, path).toBeLessThanOrEqual(1);
      expect(body.page, path).toMatchObject({ limit: 1, offset: 0 });
      expect(typeof body.page.total, path).toBe("number");
    }
  });

  it("el resumen financiero en SQL coincide con el cálculo sobre todos los movimientos", async () => {
    await app.call("POST", `${org}/finance/incomes`, { token, body: { description: "Extra", amount: 1234567, source: "estimated" } });
    const all = calculateFinance(await getFinanceData(app.database.db, "org_veltrix"));
    const sql = await financeSummary(app.database.db, "org_veltrix");
    const { profitability: a, ...restA } = all, { profitability: b, ...restB } = sql;
    expect(restB).toEqual(restA);
    expect(new Set(b.map((row) => `${row.name}:${row.revenue}`))).toEqual(new Set(a.map((row) => `${row.name}:${row.revenue}`)));
  });

  it("suma por día en el servidor para la gráfica y valida la fecha", async () => {
    const day = (await app.call("GET", `${org}/finance/daily?from=2000-01-01`, { token })).json();
    const all = await getFinanceData(app.database.db, "org_veltrix");
    const sum = (rows: { amount: number; source: string }[]) => rows.filter((row) => row.source === "confirmed").reduce((total, row) => total + row.amount, 0);
    expect(day.incomes.reduce((total: number, row: { amount: number }) => total + row.amount, 0)).toBeCloseTo(sum(all.incomes));
    expect(new Set(day.incomes.map((row: { date: string }) => row.date)).size).toBe(day.incomes.length);
    expect((await app.call("GET", `${org}/finance/daily?from=ayer`, { token })).status).toBe(400);
  });
});

describe("IP del visitante detrás de proxies", () => {
  const request = (forwarded: string | undefined, remoteAddress = "172.18.0.5") => ({ headers: forwarded ? { "x-forwarded-for": forwarded } : {}, socket: { remoteAddress } }) as unknown as IncomingMessage;

  it("usa la última entrada de X-Forwarded-For para que el cliente no pueda falsificarla", () => {
    const previous = config.TRUST_PROXY;
    (config as { TRUST_PROXY: boolean }).TRUST_PROXY = true;
    try {
      expect(clientIp(request("203.0.113.9"))).toBe("203.0.113.9");
      expect(clientIp(request("1.1.1.1, 203.0.113.9"))).toBe("203.0.113.9");
      expect(clientIp(request(undefined))).toBe("172.18.0.5");
    } finally { (config as { TRUST_PROXY: boolean }).TRUST_PROXY = previous; }
  });

  it("ignora la cabecera si no hay proxy de confianza", () => {
    expect(clientIp(request("203.0.113.9"))).toBe("172.18.0.5");
  });

  it("aplica el límite por visitante y no a todos juntos", async () => {
    // RATE_LIMIT_IP_PER_MIN solicitudes por minuto por IP: dos IPs distintas tienen cupos separados.
    const burst = async (ip: string) => { let last = 0; for (let i = 0; i <= config.RATE_LIMIT_IP_PER_MIN; i += 1) last = (await app.call("GET", "/health", { ip })).status; return last; };
    expect(await burst("198.51.100.1")).toBe(429);
    expect((await app.call("GET", "/health", { ip: "198.51.100.2" })).status).toBe(200);
  });

  it("limita también por persona, aunque cambie de IP", async () => {
    // Va al final del archivo: deja sin cupo, por un minuto, a la persona demo de estas pruebas.
    const reader = await app.login();
    let status = 0;
    for (let i = 0; i <= config.RATE_LIMIT_USER_PER_MIN && status !== 429; i += 1) status = (await app.call("GET", `${org}/projects?limit=1`, { token: reader, ip: `203.0.113.${i % 200}` })).status;
    expect(status).toBe(429);
  });
});
