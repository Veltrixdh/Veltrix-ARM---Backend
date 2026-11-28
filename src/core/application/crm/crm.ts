import { and, desc, eq, or, sql, type SQL } from "drizzle-orm";
import { orgCache } from "../../../infrastructure/cache/cache.js";
import { firstPage, pageInfo, textMatches, type PageParams } from "../common/pagination.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { deleteInOrg, findInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { activities, companies, contacts, leads, opportunities } from "../../../infrastructure/db/schema.js";
import { newId } from "../../domain/common/ids.js";

export type LeadStage = "new" | "qualified" | "contacted" | "proposal" | "won" | "lost";
export type Lead = typeof leads.$inferSelect;
export type Activity = typeof activities.$inferSelect;
export type Contact = typeof contacts.$inferSelect;
export type Company = typeof companies.$inferSelect;
export type Opportunity = typeof opportunities.$inferSelect;
export const leadStages: LeadStage[] = ["new", "qualified", "contacted", "proposal", "won", "lost"];

export function scoreLead(input: { email: string; company: string; source: string; campaign?: string | null }) {
  const reasons: string[] = [];
  let score = 35;
  if (input.email.includes("@") && !input.email.endsWith("gmail.com")) { score += 25; reasons.push("Correo corporativo"); }
  if (input.company.trim()) { score += 20; reasons.push("Empresa identificada"); }
  if (input.source.toLowerCase().includes("web") || input.source.toLowerCase().includes("refer")) { score += 10; reasons.push("Fuente con intención alta"); }
  if (input.campaign) { score += 10; reasons.push("Campaña atribuida"); }
  return { score: Math.min(score, 100), reasons };
}

export type LeadInput = { name: string; email: string; company: string; source: string; campaign?: string; customFields?: Record<string, string> };

export function buildLead(organizationId: string, input: LeadInput): Lead {
  const scoring = scoreLead(input);
  return { id: newId("lead"), organizationId, name: input.name, email: input.email, company: input.company, source: input.source, campaign: input.campaign ?? null, stage: "new", score: scoring.score, scoreReasons: scoring.reasons, nextAction: "Validar necesidad y agendar primer contacto", tags: [], customFields: input.customFields ?? {}, createdAt: new Date().toISOString() };
}

type LeadFilters = { stage?: string | null; source?: string | null; search?: string | null };
function leadConditions(organizationId: string, filters: LeadFilters) {
  const conditions: (SQL | undefined)[] = [eq(leads.organizationId, organizationId)];
  if (filters.stage) conditions.push(eq(leads.stage, filters.stage as LeadStage));
  if (filters.source) conditions.push(eq(leads.source, filters.source));
  const term = filters.search?.trim();
  if (term) conditions.push(textMatches(sql`(${leads.name} || ' ' || ${leads.company} || ' ' || ${leads.email})`, term));
  return and(...conditions);
}

/** Leads más recientes primero, por páginas. `orderBy: "score"` ordena por puntuación. */
export async function listLeads(db: Db, organizationId: string, filters: LeadFilters = {}, page: PageParams = firstPage(), orderBy: "recent" | "score" = "recent") {
  return db.select().from(leads).where(leadConditions(organizationId, filters))
    .orderBy(...(orderBy === "score" ? [desc(leads.score), desc(leads.createdAt)] : [desc(leads.createdAt)])).limit(page.limit).offset(page.offset);
}

// Las opciones de filtro (orígenes y campañas) recorrían todos los leads en cada consulta; cambian poco.
const filterCache = orgCache<{ value: string | null }[]>(60_000);

export async function pageLeads(db: Db, organizationId: string, filters: LeadFilters, page: PageParams) {
  const where = leadConditions(organizationId, filters);
  const [items, [{ total }], sources, campaigns] = await Promise.all([
    listLeads(db, organizationId, filters, page),
    db.select({ total: sql<number>`count(*)::int` }).from(leads).where(where),
    filterCache.get(organizationId, "sources", () => db.selectDistinct({ value: leads.source }).from(leads).where(eq(leads.organizationId, organizationId)).limit(100)),
    filterCache.get(organizationId, "campaigns", () => db.selectDistinct({ value: leads.campaign }).from(leads).where(eq(leads.organizationId, organizationId)).limit(100))
  ]);
  return { leads: items, page: pageInfo(page, items.length, total), filters: { sources: sources.map((row) => row.value), campaigns: campaigns.map((row) => row.value).filter(Boolean) } };
}

export async function findDuplicates(db: Db, organizationId: string, lead: Pick<Lead, "email" | "company">) {
  return db.select({ id: leads.id }).from(leads).where(and(eq(leads.organizationId, organizationId),
    or(sql`lower(${leads.email}) = ${lead.email.toLowerCase()}`, sql`lower(${leads.company}) = ${lead.company.toLowerCase()}`)));
}

export async function createLead(db: Db, organizationId: string, input: LeadInput) {
  const lead = buildLead(organizationId, input);
  const duplicates = await findDuplicates(db, organizationId, lead);
  await db.insert(leads).values(lead);
  return { lead, duplicates: duplicates.map((duplicate) => duplicate.id) };
}

export const getLead = (db: Db, organizationId: string, id: string) => findInOrg(db, leads, organizationId, id, "Lead no encontrado");

export async function getLeadWithActivities(db: Db, organizationId: string, id: string) {
  const lead = await getLead(db, organizationId, id);
  return { lead, activities: await db.select().from(activities).where(eq(activities.leadId, id)).orderBy(desc(activities.createdAt)) };
}

export async function updateLead(db: Db, organizationId: string, id: string, input: Partial<LeadInput> & { stage?: LeadStage; nextAction?: string; tags?: string[] }) {
  const current = await getLead(db, organizationId, id);
  const merged = { ...current, ...input };
  const scoring = scoreLead({ email: merged.email, company: merged.company, source: merged.source, campaign: merged.campaign });
  return updateInOrg(db, leads, organizationId, id, { ...input, score: scoring.score, scoreReasons: scoring.reasons }, "Lead no encontrado");
}

export const deleteLead = (db: Db, organizationId: string, id: string) => deleteInOrg(db, leads, organizationId, id, "Lead no encontrado");

export async function addActivity(db: Db, organizationId: string, leadId: string, input: { type: Activity["type"]; body: string }) {
  await getLead(db, organizationId, leadId);
  const activity: Activity = { id: newId("act"), leadId, type: input.type, body: input.body, createdAt: new Date().toISOString() };
  await db.insert(activities).values(activity);
  return activity;
}

export async function convertLead(db: Db, organizationId: string, leadId: string) {
  const lead = await getLead(db, organizationId, leadId);
  return db.transaction(async (tx) => {
    const company: Company = { id: newId("company"), organizationId, name: lead.company };
    const contact: Contact = { id: newId("contact"), organizationId, leadId: lead.id, name: lead.name, email: lead.email, companyId: company.id };
    const opportunity: Opportunity = { id: newId("opp"), organizationId, leadId: lead.id, companyId: company.id, name: `${lead.company} · Oportunidad`, stage: "discovery", value: 0, probability: 20, lossReason: null, createdAt: new Date().toISOString() };
    await tx.insert(companies).values(company);
    await tx.insert(contacts).values(contact);
    await tx.insert(opportunities).values(opportunity);
    await tx.update(leads).set({ stage: "qualified" }).where(eq(leads.id, lead.id));
    return { contact, company, opportunity };
  });
}

export async function listOpportunities(db: Db, organizationId: string, stage?: string | null, page: PageParams = firstPage(), search?: string) {
  const conditions = [eq(opportunities.organizationId, organizationId)];
  if (stage) conditions.push(eq(opportunities.stage, stage as Opportunity["stage"]));
  if (search) conditions.push(textMatches(sql`${opportunities.name}`, search));
  const where = and(...conditions);
  const [items, [{ total }]] = await Promise.all([
    db.select().from(opportunities).where(where).orderBy(desc(opportunities.createdAt)).limit(page.limit).offset(page.offset),
    db.select({ total: sql<number>`count(*)::int` }).from(opportunities).where(where)
  ]);
  return { opportunities: items, page: pageInfo(page, items.length, total) };
}

export const getOpportunity = (db: Db, organizationId: string, id: string) => findInOrg(db, opportunities, organizationId, id, "Oportunidad no encontrada");

export const updateOpportunity = (db: Db, organizationId: string, id: string, input: Partial<Pick<Opportunity, "name" | "stage" | "value" | "probability" | "lossReason">>) =>
  updateInOrg(db, opportunities, organizationId, id, input, "Oportunidad no encontrada");

export const deleteOpportunity = (db: Db, organizationId: string, id: string) => deleteInOrg(db, opportunities, organizationId, id, "Oportunidad no encontrada");

export async function companyName(db: Db, companyId: string | null) {
  if (!companyId) return undefined;
  const [company] = await db.select({ name: companies.name }).from(companies).where(eq(companies.id, companyId)).limit(1);
  return company?.name;
}
