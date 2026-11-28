import { Redis } from "ioredis";
import { log } from "../monitoring/monitoring.js";

/**
 * Redis compartido por todas las copias de la API (opcional, REDIS_URL). Sin Redis todo funciona igual:
 * los contadores van a PostgreSQL o a memoria y los avisos entre copias por LISTEN/NOTIFY.
 * Con Redis: los límites por IP, persona y organización son globales (no por copia), los avisos funcionan
 * aunque la base esté detrás de PgBouncer y PostgreSQL deja de recibir esas escrituras.
 */
export type SharedRedis = {
  /** Cuenta un intento en una ventana fija. Devuelve el total y los ms que faltan para que se reinicie. */
  hit: (key: string, windowMs: number) => Promise<{ count: number; ttlMs: number }>;
  peek: (key: string) => Promise<{ count: number; ttlMs: number } | null>;
  del: (key: string) => Promise<void>;
  /** Marca con vencimiento (por ejemplo, "esta persona acaba de escribir"). */
  mark: (key: string, ttlMs: number) => Promise<void>;
  has: (key: string) => Promise<boolean>;
  publish: (channel: string, payload: string) => Promise<void>;
  subscribe: (channel: string, onMessage: (payload: string) => void) => Promise<void>;
  ping: () => Promise<boolean>;
  close: () => Promise<void>;
};

// INCR y la expiración en un solo paso: si dos copias cuentan a la vez, ninguna deja la clave sin vencimiento.
const HIT = `local c = redis.call('INCR', KEYS[1])
if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
local t = redis.call('PTTL', KEYS[1])
if t < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); t = tonumber(ARGV[1]) end
return {c, t}`;

export async function connectRedis(url: string, prefix = "veltrix:"): Promise<SharedRedis> {
  const options = { lazyConnect: true, maxRetriesPerRequest: 2, enableOfflineQueue: false, connectTimeout: 5_000 };
  const client = new Redis(url, { ...options, keyPrefix: prefix });
  const subscriber = new Redis(url, options);
  for (const [name, connection] of [["principal", client], ["suscripción", subscriber]] as const) {
    connection.on("error", (error: Error) => log("warn", `Redis (${name}): ${error.message}`));
  }
  await Promise.all([client.connect(), subscriber.connect()]);
  const handlers = new Map<string, ((payload: string) => void)[]>();
  subscriber.on("message", (channel: string, payload: string) => { for (const handler of handlers.get(channel) ?? []) handler(payload); });
  return {
    async hit(key, windowMs) { const [count, ttlMs] = await client.eval(HIT, 1, `rl:${key}`, String(windowMs)) as [number, number]; return { count, ttlMs }; },
    async peek(key) {
      const [count, ttlMs] = await client.multi().get(`rl:${key}`).pttl(`rl:${key}`).exec().then((rows) => rows!.map(([, value]) => value) as [string | null, number]);
      return count === null ? null : { count: Number(count), ttlMs: Math.max(0, ttlMs) };
    },
    async del(key) { await client.del(`rl:${key}`); },
    async mark(key, ttlMs) { await client.set(`mk:${key}`, "1", "PX", ttlMs); },
    async has(key) { return (await client.exists(`mk:${key}`)) === 1; },
    async publish(channel, payload) { await client.publish(`${prefix}${channel}`, payload); },
    async subscribe(channel, onMessage) {
      const full = `${prefix}${channel}`;
      handlers.set(full, [...(handlers.get(full) ?? []), onMessage]);
      await subscriber.subscribe(full);
    },
    async ping() { return (await client.ping().catch(() => "")) === "PONG"; },
    async close() { await Promise.allSettled([client.quit(), subscriber.quit()]); }
  };
}

let shared: SharedRedis | undefined;
/** Redis activo de este proceso (undefined si no se configuró REDIS_URL). */
export const sharedRedis = () => shared;
export const useRedis = (redis: SharedRedis | undefined) => { shared = redis; };
