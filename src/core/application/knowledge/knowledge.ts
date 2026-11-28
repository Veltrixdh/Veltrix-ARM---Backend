import { and, desc, eq, ilike, or, sql } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { deleteInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { knowledgeDocuments, meetings } from "../../../infrastructure/db/schema.js";
import { newId } from "../../domain/common/ids.js";
import { firstPage, likePattern, pageInfo, type PageParams } from "../common/pagination.js";

export type Meeting = typeof meetings.$inferSelect;
export type KnowledgeDocument = typeof knowledgeDocuments.$inferSelect;
export type DocumentInput = { title: string; content: string; tags?: string[]; source?: KnowledgeDocument["source"] };
export type MeetingInput = { title: string; startsAt: string; participants?: string[]; notes?: string; decisions?: string[] };

export async function listMeetings(db: Db, organizationId: string, page: PageParams = firstPage(), search?: string) {
  const where = and(eq(meetings.organizationId, organizationId), search ? or(ilike(meetings.title, likePattern(search)), ilike(meetings.notes, likePattern(search))) : undefined);
  const [items, [{ total }]] = await Promise.all([
    db.select().from(meetings).where(where).orderBy(desc(meetings.startsAt)).limit(page.limit).offset(page.offset),
    db.select({ total: sql<number>`count(*)::int` }).from(meetings).where(where)
  ]);
  return { meetings: items, page: pageInfo(page, items.length, total) };
}
/** Vector de texto completo guardado (columna generada con índice GIN, migración 0005). */
const documentVector = sql`"knowledge_documents"."search_vector"`;
/** Coincidencia por palabras en español (con raíces: "facturas" encuentra "factura") o, si no, por título parcial. */
const documentMatch = (term: string) => or(sql`${documentVector} @@ websearch_to_tsquery('spanish', ${term})`, ilike(knowledgeDocuments.title, likePattern(term)));

export async function listDocuments(db: Db, organizationId: string, page: PageParams = firstPage(), search?: string) {
  const where = and(eq(knowledgeDocuments.organizationId, organizationId), search ? documentMatch(search) : undefined);
  const [items, [{ total }]] = await Promise.all([
    db.select().from(knowledgeDocuments).where(where).orderBy(desc(knowledgeDocuments.updatedAt)).limit(page.limit).offset(page.offset),
    db.select({ total: sql<number>`count(*)::int` }).from(knowledgeDocuments).where(where)
  ]);
  return { documents: items, page: pageInfo(page, items.length, total) };
}

const escapeLike = (value: string) => value.replace(/[\\%_]/g, (char) => `\\${char}`);

export async function searchKnowledge(db: Db, organizationId: string, query: string) {
  const term = query.trim();
  if (!term) return [];
  const pattern = `%${escapeLike(term)}%`;
  const [documents, meetingRows] = await Promise.all([
    db.select().from(knowledgeDocuments).where(and(eq(knowledgeDocuments.organizationId, organizationId),
      or(documentMatch(term), ilike(knowledgeDocuments.content, pattern), sql`${knowledgeDocuments.tags}::text ilike ${pattern}`))).limit(50),
    db.select().from(meetings).where(and(eq(meetings.organizationId, organizationId),
      or(ilike(meetings.title, pattern), ilike(meetings.notes, pattern), sql`${meetings.decisions}::text ilike ${pattern}`))).limit(50)
  ]);
  return [...documents, ...meetingRows.map((meeting) => ({ id: meeting.id, organizationId, title: meeting.title, content: meeting.notes, source: "meeting" as const, tags: meeting.decisions, updatedAt: meeting.startsAt }))];
}

export async function createDocument(db: Db, organizationId: string, input: DocumentInput) {
  const [document] = await db.insert(knowledgeDocuments).values({ id: newId("knowledge"), organizationId, ...input }).returning();
  return document;
}
export const updateDocument = (db: Db, organizationId: string, id: string, input: Partial<DocumentInput>) =>
  updateInOrg(db, knowledgeDocuments, organizationId, id, { ...input, updatedAt: new Date().toISOString() }, "Documento no encontrado");
export const deleteDocument = (db: Db, organizationId: string, id: string) => deleteInOrg(db, knowledgeDocuments, organizationId, id, "Documento no encontrado");

export async function createMeeting(db: Db, organizationId: string, input: MeetingInput) {
  const [meeting] = await db.insert(meetings).values({ id: newId("meeting"), organizationId, ...input }).returning();
  return meeting;
}
export const updateMeeting = (db: Db, organizationId: string, id: string, input: Partial<MeetingInput>) => updateInOrg(db, meetings, organizationId, id, input, "Reunión no encontrada");
export const deleteMeeting = (db: Db, organizationId: string, id: string) => deleteInOrg(db, meetings, organizationId, id, "Reunión no encontrada");
