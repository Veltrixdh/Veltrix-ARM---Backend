import { and, desc, eq, gte, isNotNull, sql } from "drizzle-orm";
import { orgCache } from "../../../infrastructure/cache/cache.js";
import { firstPage, pageInfo, textMatches, type PageParams } from "../common/pagination.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { deleteInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { budgets, expenses, incomes, invoices } from "../../../infrastructure/db/schema.js";
import { newId } from "../../domain/common/ids.js";

export type FinancialSource = "confirmed" | "estimated" | "projected";
export type Income = typeof incomes.$inferSelect;
export type Expense = typeof expenses.$inferSelect;
export type Invoice = typeof invoices.$inferSelect;
export type Budget = typeof budgets.$inferSelect;
export type FinanceStore = { incomes: Income[]; expenses: Expense[]; invoices: Invoice[]; budgets: Budget[] };

/** Cálculo puro sobre movimientos ya filtrados por organización. */
export function calculateFinance(data: Pick<FinanceStore, "incomes" | "expenses">) {
  const sum = (items: { amount: number }[]) => items.reduce((total, item) => total + item.amount, 0);
  const confirmedIncome = sum(data.incomes.filter((item) => item.source === "confirmed"));
  const estimatedIncome = sum(data.incomes.filter((item) => item.source === "estimated"));
  const confirmedExpenses = sum(data.expenses.filter((item) => item.source === "confirmed"));
  const projectedExpenses = sum(data.expenses.filter((item) => item.source === "projected"));
  const profitability = new Map<string, number>();
  for (const income of data.incomes) if (income.clientName) profitability.set(income.clientName, (profitability.get(income.clientName) ?? 0) + income.amount);
  return { confirmedIncome, estimatedIncome, confirmedExpenses, projectedExpenses, cashFlow: confirmedIncome - confirmedExpenses, projectedProfit: confirmedIncome + estimatedIncome - confirmedExpenses - projectedExpenses, profitability: [...profitability.entries()].map(([name, revenue]) => ({ name, revenue })) };
}

/** CSV seguro: escapa comillas y neutraliza fórmulas (=, +, -, @) para que Excel no las ejecute. */
export function toCsv(rows: Record<string, string | number | null>[]) {
  if (!rows.length) return "";
  const headers = Object.keys(rows[0]);
  const cell = (value: string | number | null | undefined) => {
    if (typeof value === "number") return String(value);
    let text = value ?? "";
    if (/^[=+\-@\t\r]/.test(text)) text = `'${text}`;
    return `"${text.replace(/"/g, '""')}"`;
  };
  return [headers.join(","), ...rows.map((row) => headers.map((header) => cell(row[header])).join(","))].join("\n");
}

export async function getFinanceData(db: Db, organizationId: string): Promise<FinanceStore> {
  const [incomeRows, expenseRows, invoiceRows, budgetRows] = await Promise.all([
    db.select().from(incomes).where(eq(incomes.organizationId, organizationId)).orderBy(desc(incomes.date)),
    db.select().from(expenses).where(eq(expenses.organizationId, organizationId)).orderBy(desc(expenses.date)),
    db.select().from(invoices).where(eq(invoices.organizationId, organizationId)).orderBy(desc(invoices.dueDate)),
    db.select().from(budgets).where(eq(budgets.organizationId, organizationId))
  ]);
  return { incomes: incomeRows, expenses: expenseRows, invoices: invoiceRows, budgets: budgetRows };
}

/** El mismo resumen que calculateFinance, pero sumado en PostgreSQL: no carga los movimientos en memoria. */
// El resumen suma todos los movimientos de la organización; se guarda 15 s (se limpia al registrar un cambio).
const summaryCache = orgCache<Awaited<ReturnType<typeof computeFinanceSummary>>>(15_000);
export const financeSummary = (db: Db, organizationId: string) => summaryCache.get(organizationId, "summary", () => computeFinanceSummary(db, organizationId));

async function computeFinanceSummary(db: Db, organizationId: string) {
  const [incomeTotals, expenseTotals, clients] = await Promise.all([
    db.select({ source: incomes.source, total: sql<number>`coalesce(sum(${incomes.amount}), 0)::float` }).from(incomes).where(eq(incomes.organizationId, organizationId)).groupBy(incomes.source),
    db.select({ source: expenses.source, total: sql<number>`coalesce(sum(${expenses.amount}), 0)::float` }).from(expenses).where(eq(expenses.organizationId, organizationId)).groupBy(expenses.source),
    db.select({ name: incomes.clientName, revenue: sql<number>`sum(${incomes.amount})::float` }).from(incomes)
      .where(and(eq(incomes.organizationId, organizationId), isNotNull(incomes.clientName))).groupBy(incomes.clientName).orderBy(desc(sql`sum(${incomes.amount})`)).limit(50)
  ]);
  const pick = (rows: { source: string; total: number }[], source: FinancialSource) => rows.find((row) => row.source === source)?.total ?? 0;
  const confirmedIncome = pick(incomeTotals, "confirmed"), estimatedIncome = pick(incomeTotals, "estimated");
  const confirmedExpenses = pick(expenseTotals, "confirmed"), projectedExpenses = pick(expenseTotals, "projected");
  return { confirmedIncome, estimatedIncome, confirmedExpenses, projectedExpenses, cashFlow: confirmedIncome - confirmedExpenses,
    projectedProfit: confirmedIncome + estimatedIncome - confirmedExpenses - projectedExpenses,
    profitability: clients.filter((row) => row.name).map((row) => ({ name: row.name as string, revenue: row.revenue })) };
}

/** Totales confirmados por día desde `from` (AAAA-MM-DD), para la gráfica: a lo sumo una fila por día y tipo. */
export async function dailyTotals(db: Db, organizationId: string, from: string) {
  const confirmed = "confirmed" as const;
  const [incomeRows, expenseRows] = await Promise.all([
    db.select({ date: incomes.date, amount: sql<number>`sum(${incomes.amount})::float` }).from(incomes)
      .where(and(eq(incomes.organizationId, organizationId), eq(incomes.source, confirmed), gte(incomes.date, from))).groupBy(incomes.date).orderBy(incomes.date).limit(1000),
    db.select({ date: expenses.date, amount: sql<number>`sum(${expenses.amount})::float` }).from(expenses)
      .where(and(eq(expenses.organizationId, organizationId), eq(expenses.source, confirmed), gte(expenses.date, from))).groupBy(expenses.date).orderBy(expenses.date).limit(1000)
  ]);
  const tag = (rows: { date: string; amount: number }[]) => rows.map((row) => ({ ...row, source: confirmed }));
  return { incomes: tag(incomeRows), expenses: tag(expenseRows) };
}

/** Movimientos por páginas: cada lista (ingresos, gastos, facturas) recibe el mismo límite y desplazamiento. */
export async function pageFinance(db: Db, organizationId: string, page: PageParams = firstPage(), search?: string) {
  // La búsqueda filtra las listas; el resumen siempre es de toda la organización.
  const incomeWhere = and(eq(incomes.organizationId, organizationId), search ? textMatches(sql`(${incomes.description} || ' ' || coalesce(${incomes.clientName}, ''))`, search) : undefined);
  const expenseWhere = and(eq(expenses.organizationId, organizationId), search ? textMatches(sql`(${expenses.description} || ' ' || ${expenses.category} || ' ' || coalesce(${expenses.vendor}, ''))`, search) : undefined);
  const invoiceWhere = and(eq(invoices.organizationId, organizationId), search ? textMatches(sql`${invoices.clientName}`, search) : undefined);
  const total = (query: Promise<{ total: number }[]>) => query.then(([row]) => row.total);
  const counted = sql<number>`count(*)::int`;
  const [incomeRows, expenseRows, invoiceRows, budgetRows, incomeTotal, expenseTotal, invoiceTotal, summary] = await Promise.all([
    db.select().from(incomes).where(incomeWhere).orderBy(desc(incomes.date), desc(incomes.id)).limit(page.limit).offset(page.offset),
    db.select().from(expenses).where(expenseWhere).orderBy(desc(expenses.date), desc(expenses.id)).limit(page.limit).offset(page.offset),
    db.select().from(invoices).where(invoiceWhere).orderBy(desc(invoices.dueDate), desc(invoices.id)).limit(page.limit).offset(page.offset),
    search ? Promise.resolve([]) : db.select().from(budgets).where(eq(budgets.organizationId, organizationId)).limit(200),
    total(db.select({ total: counted }).from(incomes).where(incomeWhere)), total(db.select({ total: counted }).from(expenses).where(expenseWhere)),
    total(db.select({ total: counted }).from(invoices).where(invoiceWhere)), financeSummary(db, organizationId)
  ]);
  return { summary, incomes: incomeRows, expenses: expenseRows, invoices: invoiceRows, budgets: budgetRows,
    page: { incomes: pageInfo(page, incomeRows.length, incomeTotal), expenses: pageInfo(page, expenseRows.length, expenseTotal), invoices: pageInfo(page, invoiceRows.length, invoiceTotal) } };
}

export type MovementInput = { description: string; amount: number; source: FinancialSource; date?: string; category?: string; clientName?: string; vendor?: string };
const today = () => new Date().toISOString().slice(0, 10);

export async function createIncome(db: Db, organizationId: string, input: MovementInput) {
  const [income] = await db.insert(incomes).values({ id: newId("income"), organizationId, description: input.description, amount: input.amount, source: input.source, clientName: input.clientName, date: input.date ?? today() }).returning();
  return income;
}

export async function createExpense(db: Db, organizationId: string, input: MovementInput) {
  const [expense] = await db.insert(expenses).values({ id: newId("expense"), organizationId, description: input.description, amount: input.amount, source: input.source, category: input.category ?? "Sin categoría", vendor: input.vendor, date: input.date ?? today() }).returning();
  return expense;
}

export const updateIncome = (db: Db, organizationId: string, id: string, input: Partial<MovementInput>) =>
  updateInOrg(db, incomes, organizationId, id, { description: input.description, amount: input.amount, source: input.source, date: input.date, clientName: input.clientName }, "Ingreso no encontrado");
export const updateExpense = (db: Db, organizationId: string, id: string, input: Partial<MovementInput>) =>
  updateInOrg(db, expenses, organizationId, id, { description: input.description, amount: input.amount, source: input.source, date: input.date, category: input.category, vendor: input.vendor }, "Gasto no encontrado");
export const deleteIncome = (db: Db, organizationId: string, id: string) => deleteInOrg(db, incomes, organizationId, id, "Ingreso no encontrado");
export const deleteExpense = (db: Db, organizationId: string, id: string) => deleteInOrg(db, expenses, organizationId, id, "Gasto no encontrado");

export type InvoiceInput = { clientName: string; amount: number; dueDate: string; status?: Invoice["status"] };
export async function createInvoice(db: Db, organizationId: string, input: InvoiceInput) {
  const [invoice] = await db.insert(invoices).values({ id: newId("invoice"), organizationId, ...input }).returning();
  return invoice;
}
export const updateInvoice = (db: Db, organizationId: string, id: string, input: Partial<InvoiceInput>) => updateInOrg(db, invoices, organizationId, id, input, "Factura no encontrada");
export const deleteInvoice = (db: Db, organizationId: string, id: string) => deleteInOrg(db, invoices, organizationId, id, "Factura no encontrada");

export async function financeInPeriod(db: Db, organizationId: string) {
  const data = await getFinanceData(db, organizationId);
  return { ...data, summary: calculateFinance(data) };
}

