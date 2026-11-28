import { fileURLToPath } from "node:url";
import type { PgDatabase, PgQueryResultHKT } from "drizzle-orm/pg-core";
import { sql } from "drizzle-orm";
import * as schema from "./schema.js";

export type Db = PgDatabase<PgQueryResultHKT, typeof schema>;
/** Avisos entre copias de la API (LISTEN/NOTIFY de PostgreSQL). Solo con conexión directa: PgBouncer en modo transaction no los soporta. */
export type Channel = { listen: (channel: string, onMessage: (payload: string) => void) => Promise<void>; notify: (channel: string, payload: string) => Promise<void> };
export type Database = { db: Db; close: () => Promise<void>; kind: "postgres" | "pglite"; rls: boolean; channel?: Channel };

/** Una transacción guarda aquí la conexión principal, para que el trabajo de fondo no dependa de ella. */
const ROOT = Symbol("rootDb");
const AFTER = Symbol("afterCommit");
type Scoped = { [ROOT]?: Db; [AFTER]?: (() => void)[] };
export const rootDb = (db: Db): Db => (db as unknown as Scoped)[ROOT] ?? db;
/** Marca una transacción con su conexión principal y la cola de trabajo que debe esperar al commit. */
export const withRoot = (tx: Db, root: Db, queue: (() => void)[] = (root as unknown as Scoped)[AFTER] ?? []): Db => Object.assign(tx, { [ROOT]: rootDb(root), [AFTER]: queue });
/** Ejecuta `work` cuando la transacción confirme (o ya mismo si no hay transacción): el trabajo de fondo ve los datos guardados. */
export function afterCommit(db: Db, work: () => void) {
  const queue = (db as unknown as Scoped)[AFTER];
  if (queue) queue.push(work); else work();
}

/** true si existe el rol veltrix_rls (migración 0009) y esta conexión puede cambiar a él. */
async function rlsAvailable(db: Db) {
  try {
    const result = await db.execute(sql`select exists (select 1 from pg_roles where rolname = 'veltrix_rls') and pg_has_role(current_user, 'veltrix_rls', 'member') as ok`);
    const rows = (result as unknown as { rows?: { ok: boolean }[] }).rows ?? (result as unknown as { ok: boolean }[]);
    return !!rows[0]?.ok;
  } catch { return false; }
}

const migrationsFolder = fileURLToPath(new URL("../../../drizzle", import.meta.url));

/**
 * Conecta a la base de datos y aplica las migraciones pendientes.
 * - `postgresql://…` → servidor PostgreSQL (producción, Docker).
 * - `pglite://memory` → PostgreSQL embebido en memoria (pruebas).
 * - `pglite://./.data/veltrix` → PostgreSQL embebido guardado en disco (desarrollo sin Docker).
 */
export async function connectDatabase(url: string, options: { migrate?: boolean; poolMax?: number; prepare?: boolean; ssl?: SslMode; sslCa?: string } = {}): Promise<Database> {
  const { migrate = true, poolMax = 10, prepare = true } = options;
  if (url.startsWith("pglite://")) {
    const { PGlite } = await import("@electric-sql/pglite");
    const { drizzle } = await import("drizzle-orm/pglite");
    const location = url.slice("pglite://".length);
    const { pg_trgm } = await import("@electric-sql/pglite/contrib/pg_trgm");
    const extensions = { pg_trgm }; // la migración 0006 usa pg_trgm (en el PostgreSQL de Docker ya viene incluida)
    const client = location === "memory" || location === "" ? new PGlite({ extensions }) : new PGlite(location, { extensions });
    const db = drizzle({ client, schema });
    if (migrate) {
      try {
        const { migrate: run } = await import("drizzle-orm/pglite/migrator");
        await run(db, { migrationsFolder });
      } catch (err: unknown) {
        if (!String(err).includes("already exists")) throw err;
      }
    }
    return { db: db as unknown as Db, close: () => client.close(), kind: "pglite", rls: await rlsAvailable(db as unknown as Db) };
  }
  const { default: postgres } = await import("postgres");
  const ssl = await sslOptions(options.ssl ?? "disable", options.sslCa);
  const { drizzle } = await import("drizzle-orm/postgres-js");
  if (migrate) {
    // Con varias copias de la API arrancando a la vez, solo una aplica las migraciones; las demás esperan el candado.
    const { migrate: run } = await import("drizzle-orm/postgres-js/migrator");
    const single = postgres(url, { max: 1, prepare, ssl, onnotice: () => {} });
    try {
      await single`select pg_advisory_lock(726583)`;
      try {
        await run(drizzle({ client: single, schema }), { migrationsFolder });
      } catch (migrationError: unknown) {
        const msg = String(migrationError);
        const code = (migrationError as { cause?: { code?: string }; code?: string })?.cause?.code || (migrationError as { code?: string })?.code;
        if (code === "42P07" || code === "42701" || msg.includes("already exists")) {
          console.warn("[veltrix-api] las tablas ya existen en PostgreSQL; continuando.");
        } else {
          throw migrationError;
        }
      }
      await single`select pg_advisory_unlock(726583)`;
    } finally { await single.end({ timeout: 5 }); }
  }
  const client = postgres(url, { max: poolMax, prepare, ssl, idle_timeout: 30, onnotice: () => {} });
  const db = drizzle({ client, schema });
  const channel: Channel = { listen: async (name, onMessage) => { await client.listen(name, onMessage); }, notify: async (name, payload) => { await client.notify(name, payload); } };
  return { db: db as unknown as Db, close: () => client.end({ timeout: 5 }), kind: "postgres", rls: await rlsAvailable(db as unknown as Db), channel };
}

export type SslMode = "disable" | "require" | "verify-full";
/**
 * TLS hacia PostgreSQL. "require" cifra sin validar el certificado (protege contra quien solo escucha);
 * "verify-full" además valida el certificado y el nombre del servidor (protege contra suplantación).
 */
async function sslOptions(mode: SslMode, caPath?: string) {
  if (mode === "disable") return false;
  if (mode === "require") return "require" as const;
  const ca = caPath ? (await import("node:fs/promises")).readFile(caPath, "utf8") : undefined;
  return { rejectUnauthorized: true, ...(ca ? { ca: await ca } : {}) };
}
