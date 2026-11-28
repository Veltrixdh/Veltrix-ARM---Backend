import { and, eq } from "drizzle-orm";
import type { PgColumn, PgTable } from "drizzle-orm/pg-core";
import { HttpError } from "../../presentation/http/http.js";
import type { Db } from "./client.js";

type ScopedTable = PgTable & { id: PgColumn; organizationId: PgColumn };

/** Lee un registro asegurando que pertenece a la organización. */
export async function findInOrg<T extends ScopedTable>(db: Db, table: T, organizationId: string, id: string, notFound: string): Promise<T["$inferSelect"]> {
  const rows = await db.select().from(table as PgTable).where(and(eq(table.id, id), eq(table.organizationId, organizationId))).limit(1);
  if (!rows.length) throw new HttpError(404, notFound);
  return rows[0] as T["$inferSelect"];
}

/** Actualiza solo si el registro pertenece a la organización; si no, 404. */
export async function updateInOrg<T extends ScopedTable>(db: Db, table: T, organizationId: string, id: string, values: Partial<T["$inferInsert"]>, notFound: string): Promise<T["$inferSelect"]> {
  const clean = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== undefined));
  if (!Object.keys(clean).length) return findInOrg(db, table, organizationId, id, notFound);
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const rows = await db.update(table as any).set(clean).where(and(eq(table.id, id), eq(table.organizationId, organizationId))).returning();
  if (!rows.length) throw new HttpError(404, notFound);
  return rows[0] as T["$inferSelect"];
}

export async function deleteInOrg<T extends ScopedTable>(db: Db, table: T, organizationId: string, id: string, notFound: string) {
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const rows = await db.delete(table as any).where(and(eq(table.id, id), eq(table.organizationId, organizationId))).returning({ id: table.id });
  if (!rows.length) throw new HttpError(404, notFound);
}
