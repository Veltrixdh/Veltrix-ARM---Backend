import { eq, lt, sql } from "drizzle-orm";
import type { Db } from "../db/client.js";
import { rateLimits } from "../db/schema.js";
import { sharedRedis } from "../cache/redis.js";

type Bucket = { count: number; resetAt: number };

/** Limitador de ventana fija en memoria con limpieza periódica. */
export class RateLimiter {
  private readonly buckets = new Map<string, Bucket>();
  private lastSweep = 0;

  constructor(private readonly limit: number, private readonly windowMs: number) {}

  /** Registra un intento. Devuelve `true` si sigue dentro del límite. */
  hit(key: string, now = Date.now()): boolean {
    this.sweep(now);
    const bucket = this.buckets.get(key);
    if (!bucket || bucket.resetAt <= now) { this.buckets.set(key, { count: 1, resetAt: now + this.windowMs }); return true; }
    bucket.count += 1;
    return bucket.count <= this.limit;
  }

  /** Indica si la clave ya superó el límite, sin contar un intento nuevo. */
  blocked(key: string, now = Date.now()): boolean {
    const bucket = this.buckets.get(key);
    return !!bucket && bucket.resetAt > now && bucket.count >= this.limit;
  }

  retryAfterSeconds(key: string, now = Date.now()): number {
    const bucket = this.buckets.get(key);
    return bucket ? Math.max(1, Math.ceil((bucket.resetAt - now) / 1000)) : 0;
  }

  reset(key: string) { this.buckets.delete(key); }

  get size() { return this.buckets.size; }

  private sweep(now: number) {
    if (now - this.lastSweep < this.windowMs) return;
    this.lastSweep = now;
    for (const [key, bucket] of this.buckets) if (bucket.resetAt <= now) this.buckets.delete(key);
  }
}

/**
 * Limitador compartido en PostgreSQL: todas las copias de la API ven el mismo contador.
 * Se usa donde importa la seguridad (inicio de sesión, registro, recuperación de contraseña);
 * el límite general por IP sigue en memoria porque se consulta en cada solicitud.
 */
export class SharedRateLimiter {
  constructor(private readonly name: string, private readonly limit: number, private readonly windowMs: number) {}

  private key(key: string) { return `${this.name}:${key}`; }

  /** Cuenta un intento de forma atómica. Devuelve si sigue dentro del límite y cuántos segundos faltan para liberarse. */
  async hit(db: Db, key: string) {
    const redis = sharedRedis();
    if (redis) { const { count, ttlMs } = await redis.hit(this.key(key), this.windowMs); return { allowed: count <= this.limit, retryAfter: Math.max(1, Math.ceil(ttlMs / 1000)) }; }
    const resetAt = new Date(Date.now() + this.windowMs).toISOString();
    const [row] = await db.insert(rateLimits).values({ key: this.key(key), count: 1, resetAt })
      .onConflictDoUpdate({ target: rateLimits.key, set: {
        count: sql`case when ${rateLimits.resetAt} <= now() then 1 else ${rateLimits.count} + 1 end`,
        resetAt: sql`case when ${rateLimits.resetAt} <= now() then excluded.reset_at else ${rateLimits.resetAt} end`
      } }).returning();
    return { allowed: row.count <= this.limit, retryAfter: secondsUntil(row.resetAt) };
  }

  /** Indica si ya se superó el límite, sin contar un intento nuevo. */
  async check(db: Db, key: string) {
    const redis = sharedRedis();
    if (redis) { const row = await redis.peek(this.key(key)); return { blocked: !!row && row.count >= this.limit, retryAfter: row ? Math.max(1, Math.ceil(row.ttlMs / 1000)) : 0 }; }
    const [row] = await db.select().from(rateLimits).where(eq(rateLimits.key, this.key(key))).limit(1);
    const active = !!row && new Date(row.resetAt).getTime() > Date.now();
    return { blocked: active && row!.count >= this.limit, retryAfter: active ? secondsUntil(row!.resetAt) : 0 };
  }

  async reset(db: Db, key: string) { const redis = sharedRedis(); if (redis) return redis.del(this.key(key)); await db.delete(rateLimits).where(eq(rateLimits.key, this.key(key))); }
}
/**
 * Límite por minuto que se consulta en cada solicitud (IP, persona, organización). Con Redis es global para todas
 * las copias de la API; sin Redis cada copia cuenta por su lado (con N copias el límite efectivo es N veces mayor).
 * Si Redis falla, se cae al contador en memoria en vez de rechazar o dejar pasar todo.
 */
export class RequestLimiter {
  private readonly local: RateLimiter;
  constructor(private readonly name: string, private readonly limit: number, private readonly windowMs = 60_000) { this.local = new RateLimiter(limit, windowMs); }
  async hit(key: string): Promise<{ allowed: boolean; retryAfter: number }> {
    const redis = sharedRedis();
    if (redis) {
      try { const { count, ttlMs } = await redis.hit(`${this.name}:${key}`, this.windowMs); return { allowed: count <= this.limit, retryAfter: Math.max(1, Math.ceil(ttlMs / 1000)) }; }
      catch { /* Redis no responde: se usa el contador local. */ }
    }
    return { allowed: this.local.hit(key), retryAfter: this.local.retryAfterSeconds(key) };
  }
}

const secondsUntil = (iso: string) => Math.max(1, Math.ceil((new Date(iso).getTime() - Date.now()) / 1000));

/** Borra los contadores vencidos (tarea de mantenimiento). */
export const pruneRateLimits = (db: Db) => db.delete(rateLimits).where(lt(rateLimits.resetAt, new Date().toISOString()));
