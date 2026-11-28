import type { Channel } from "../db/client.js";
import type { SharedRedis } from "../cache/redis.js";
import { applySessionBroadcast, setSessionBroadcast } from "../../core/application/auth/auth.js";
import { applyCacheBroadcast, setCacheBroadcast } from "../cache/cache.js";
import { log, reportError } from "../monitoring/monitoring.js";
import { applyWorkerWake, setWorkerNotifier } from "../../core/application/agents/agent-runtime.js";

/**
 * Avisos entre copias de la API: sesiones cerradas y cachés de organización que cambiaron.
 * Prefiere Redis; si no hay, usa LISTEN/NOTIFY de PostgreSQL; si ninguno funciona, cada copia espera a que venza su caché.
 * Devuelve por dónde quedó conectado.
 */
export async function connectBus(redis: SharedRedis | undefined, channel: Channel | undefined): Promise<"redis" | "postgres" | "ninguno"> {
  if (!redis && !channel) return "ninguno";
  const send = (name: string) => (payload: string) => { void channel!.notify(name, payload).catch((error) => reportError("no se pudo avisar a las otras copias", error)); };
  try {
    if (redis) {
      await redis.subscribe("sessions", applySessionBroadcast);
      await redis.subscribe("cache", applyCacheBroadcast);
      setSessionBroadcast((payload) => { void redis.publish("sessions", payload).catch((error) => reportError("no se pudo avisar a las otras copias", error)); });
      setCacheBroadcast((payload) => { void redis.publish("cache", payload).catch((error) => reportError("no se pudo avisar a las otras copias", error)); });
      await redis.subscribe("agents", applyWorkerWake);
      setWorkerNotifier(() => { void redis.publish("agents", "1").catch(() => {}); });
      return "redis";
    }
    await channel!.listen("veltrix_sessions", applySessionBroadcast);
    await channel!.listen("veltrix_cache", applyCacheBroadcast);
    setSessionBroadcast(send("veltrix_sessions"));
    setCacheBroadcast(send("veltrix_cache"));
    await channel!.listen("veltrix_agents", applyWorkerWake);
    setWorkerNotifier(() => send("veltrix_agents")("1"));
    return "postgres";
  } catch (error) {
    log("warn", "sin avisos entre copias (¿PgBouncer en modo transaction?): los cambios de sesión tardan hasta 10 s en las demás", { error: String(error) });
    return "ninguno";
  }
}
