import { createHash } from "node:crypto";
import { and, eq, ilike, inArray, or, sql } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { activities, contacts, incomes, invoices, knowledgeDocuments, leads, meetings, projects } from "../../../infrastructure/db/schema.js";
import { likePattern } from "../../application/common/pagination.js";

/**
 * Derechos de las personas cuyos datos carga un cliente (Ley 1581: conocer, actualizar, suprimir).
 * Veltrix es encargado de esos datos; la organización (responsable) atiende la solicitud con estas herramientas:
 * buscar dónde aparece un correo, exportarlo y borrarlo.
 */
export type SubjectQuery = { email: string; name?: string };

const normalize = (email: string) => email.trim().toLowerCase();
/** En la auditoría queda una huella del correo, no el correo: el registro no vuelve a guardar el dato borrado. */
export const subjectFingerprint = (email: string) => createHash("sha256").update(normalize(email)).digest("hex").slice(0, 16);

async function locate(db: Db, organizationId: string, query: SubjectQuery) {
  const email = normalize(query.email);
  const pattern = likePattern(email);
  const name = query.name?.trim();
  const [leadRows, contactRows, meetingRows, documentRows, noteRows, financeRows] = await Promise.all([
    db.select().from(leads).where(and(eq(leads.organizationId, organizationId), sql`lower(${leads.email}) = ${email}`)),
    db.select().from(contacts).where(and(eq(contacts.organizationId, organizationId), sql`lower(${contacts.email}) = ${email}`)),
    db.select({ id: meetings.id, title: meetings.title, startsAt: meetings.startsAt, participants: meetings.participants }).from(meetings)
      .where(and(eq(meetings.organizationId, organizationId), sql`${meetings.participants}::text ilike ${pattern}`)),
    db.select({ id: knowledgeDocuments.id, title: knowledgeDocuments.title }).from(knowledgeDocuments)
      .where(and(eq(knowledgeDocuments.organizationId, organizationId), or(ilike(knowledgeDocuments.content, pattern), ilike(knowledgeDocuments.title, pattern), ...(name ? [ilike(knowledgeDocuments.content, likePattern(name))] : [])))),
    db.select({ id: meetings.id, title: meetings.title }).from(meetings)
      .where(and(eq(meetings.organizationId, organizationId), or(ilike(meetings.notes, pattern), ...(name ? [ilike(meetings.notes, likePattern(name))] : [])))),
    name ? Promise.all([
      db.select({ id: invoices.id, clientName: invoices.clientName, amount: invoices.amount, dueDate: invoices.dueDate }).from(invoices).where(and(eq(invoices.organizationId, organizationId), sql`lower(${invoices.clientName}) = ${name.toLowerCase()}`)),
      db.select({ id: incomes.id, clientName: incomes.clientName, amount: incomes.amount }).from(incomes).where(and(eq(incomes.organizationId, organizationId), sql`lower(${incomes.clientName}) = ${name.toLowerCase()}`)),
      db.select({ id: projects.id, clientName: projects.clientName, name: projects.name }).from(projects).where(and(eq(projects.organizationId, organizationId), sql`lower(${projects.clientName}) = ${name.toLowerCase()}`))
    ]) : Promise.resolve([[], [], []] as const)
  ]);
  const leadActivities = leadRows.length ? await db.select().from(activities).where(inArray(activities.leadId, leadRows.map((lead) => lead.id))) : [];
  return { email, leadRows, leadActivities, contactRows, meetingRows, documentRows, noteRows, finance: { invoices: financeRows[0], incomes: financeRows[1], projects: financeRows[2] } };
}

/** Resumen de dónde aparece la persona: lo que se puede borrar y lo que hay que revisar a mano. */
export async function findSubject(db: Db, organizationId: string, query: SubjectQuery) {
  const found = await locate(db, organizationId, query);
  return {
    erasable: { leads: found.leadRows.length, activities: found.leadActivities.length, contacts: found.contactRows.length, meetingParticipations: found.meetingRows.length },
    review: {
      documents: found.documentRows, meetingNotes: found.noteRows,
      // Facturas e ingresos se conservan por obligación contable (10 años, Código de Comercio art. 60); no se borran desde aquí.
      financialRecords: found.finance.invoices.length + found.finance.incomes.length, projects: found.finance.projects
    }
  };
}

/** Todo lo que la organización tiene de la persona, para entregárselo (derecho de acceso). */
export async function exportSubject(db: Db, organizationId: string, query: SubjectQuery) {
  const found = await locate(db, organizationId, query);
  return {
    generatedAt: new Date().toISOString(), email: found.email,
    leads: found.leadRows.map((lead) => ({ ...lead, activities: found.leadActivities.filter((activity) => activity.leadId === lead.id) })),
    contacts: found.contactRows,
    meetings: found.meetingRows.map(({ id, title, startsAt }) => ({ id, title, startsAt })),
    mentions: { documents: found.documentRows, meetingNotes: found.noteRows },
    financialRecords: found.finance
  };
}

/**
 * Borra a la persona: leads (con su historial), contactos y su correo en los participantes de reuniones.
 * No toca menciones en texto libre ni registros contables: se devuelven para revisarlos a mano.
 */
export async function eraseSubject(db: Db, organizationId: string, query: SubjectQuery) {
  const found = await locate(db, organizationId, query);
  if (found.leadRows.length) await db.delete(leads).where(and(eq(leads.organizationId, organizationId), inArray(leads.id, found.leadRows.map((lead) => lead.id))));
  if (found.contactRows.length) await db.delete(contacts).where(and(eq(contacts.organizationId, organizationId), inArray(contacts.id, found.contactRows.map((contact) => contact.id))));
  for (const meeting of found.meetingRows) {
    const participants = meeting.participants.filter((participant) => !participant.toLowerCase().includes(found.email));
    await db.update(meetings).set({ participants }).where(and(eq(meetings.organizationId, organizationId), eq(meetings.id, meeting.id)));
  }
  return {
    erased: { leads: found.leadRows.length, activities: found.leadActivities.length, contacts: found.contactRows.length, meetingParticipations: found.meetingRows.length },
    review: { documents: found.documentRows, meetingNotes: found.noteRows, financialRecords: found.finance.invoices.length + found.finance.incomes.length, projects: found.finance.projects }
  };
}
