import { and, eq, isNotNull, not, or, sql, type SQL } from "drizzle-orm";
import type { PgColumn, PgTable } from "drizzle-orm/pg-core";
import { currentKeyId } from "./crypto-box.js";
import type { Db } from "../db/client.js";
import { activities, agentRuns, memories } from "../db/schema.js";

/** Columnas cifradas por campo (ver encryptedText/encryptedJson en schema.ts). */
const FIELDS: { table: PgTable & { id: PgColumn }; columns: PgColumn[] }[] = [
  { table: activities, columns: [activities.body] },
  { table: memories, columns: [memories.content] },
  { table: agentRuns, columns: [agentRuns.input, agentRuns.output, agentRuns.transcript, agentRuns.resume] }
];

// Valores en claro (anteriores al cifrado) o cifrados con una clave que ya no es la actual (rotación).
const stale = (column: PgColumn): SQL => and(isNotNull(column), not(eq(column, "[]")),
  or(sql`${column} not like 'v1.%'`, sql`split_part(${column}, '.', 2) <> ${currentKeyId}`))!;

/**
 * Cifra lo que quedó en claro y vuelve a cifrar con la clave actual lo cifrado con la anterior, por tandas.
 * Leer y volver a escribir la fila basta: el tipo de columna descifra al leer y cifra al escribir.
 * Idempotente: puede correr en todas las copias de la API a la vez. Devuelve cuántas filas actualizó.
 */
export async function reencryptFields(db: Db, batch = 200) {
  let updated = 0;
  for (const { table, columns } of FIELDS) {
    const rows = await db.select().from(table).where(or(...columns.map(stale))).limit(batch) as Record<string, unknown>[];
    for (const row of rows) {
      const values = Object.fromEntries(Object.entries(table).filter(([, column]) => columns.includes(column as PgColumn)).map(([key]) => [key, row[key]]));
      await db.update(table).set(values).where(eq(table.id, row.id as string));
      updated += 1;
    }
  }
  return updated;
}
