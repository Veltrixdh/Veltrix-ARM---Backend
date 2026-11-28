import { describe, expect, it } from "vitest";
import { can, hashPassword, permissionsFor, verifyPassword } from "../auth.js";
import { scoreLead } from "../crm.js";
import { percentDelta, periodRange } from "../dashboard.js";
import { calculateFinance, toCsv } from "../finance.js";
import { simulateScenario } from "../intelligence.js";
import { redactSecrets } from "../security.js";

describe("funciones puras", () => {
  it("guarda contraseñas con hash y las verifica", async () => {
    const stored = await hashPassword("secreto-seguro");
    expect(stored).not.toContain("secreto-seguro");
    expect(await verifyPassword("secreto-seguro", stored)).toBe(true);
    expect(await verifyPassword("incorrecta", stored)).toBe(false);
  });

  it("aplica permisos por rol", () => {
    expect(can({ role: "owner" }, "members:write")).toBe(true);
    expect(can({ role: "reader" }, "members:write")).toBe(false);
    expect(permissionsFor({ role: "sales" })).toContain("crm:write");
    expect(permissionsFor({ role: "sales" })).not.toContain("finance:read");
  });

  it("puntúa leads con razones", () => {
    const result = scoreLead({ email: "ana@empresa.co", company: "Empresa", source: "Sitio web", campaign: "Q4" });
    expect(result.score).toBe(100);
    expect(result.reasons).toContain("Correo corporativo");
  });

  it("distingue flujo confirmado de utilidad proyectada", () => {
    const result = calculateFinance({
      incomes: [{ amount: 100, source: "confirmed", clientName: "A" }, { amount: 50, source: "estimated", clientName: "A" }] as never,
      expenses: [{ amount: 30, source: "confirmed" }, { amount: 10, source: "projected" }] as never
    });
    expect(result.cashFlow).toBe(70);
    expect(result.projectedProfit).toBe(110);
    expect(result.profitability).toEqual([{ name: "A", revenue: 150 }]);
  });

  it("genera CSV que Excel no interpreta como fórmula", () => {
    const csv = toCsv([{ description: '=HYPERLINK("x")', amount: 5 }, { description: 'Dice "hola"', amount: 1 }]);
    expect(csv).toContain(`"'=HYPERLINK(""x"")"`);
    expect(csv).toContain(`"Dice ""hola"""`);
  });

  it("calcula variaciones porcentuales y rangos de periodo", () => {
    expect(percentDelta(120, 100)).toBe(20);
    expect(percentDelta(50, 0)).toBe(100);
    expect(percentDelta(0, 0)).toBe(0);
    const range = periodRange("7d", new Date("2026-11-26T12:00:00Z"));
    expect(range.end.getTime() - range.start.getTime()).toBe(7 * 86400000);
    expect(range.start.getTime() - range.previousStart.getTime()).toBe(7 * 86400000);
  });

  it("simula escenarios y oculta secretos al exportar", () => {
    expect(simulateScenario({ conversionRate: 10, averageDeal: 1000, monthlyExpenses: 4000, extraHiringCost: 1000 }).margin).toBe(50);
    expect(JSON.stringify(redactSecrets({ a: 1, apiKey: "x", nested: { password: "y" } }))).not.toMatch(/apiKey|password/);
  });
});
