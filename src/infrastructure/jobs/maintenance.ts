import { and, inArray, lt, sql } from "drizzle-orm";
import { recoverInterruptedRuns } from "../../core/application/agents/agent-runtime.js";
import { pruneSessions } from "../../core/application/auth/auth.js";
import { purgeAccounts } from "../../core/application/auth/account-security.js";
import { config } from "../../config/config.js";
import type { Db } from "../db/client.js";
import { agentRuns, auditEvents } from "../db/schema.js";
import { log, reportError } from "../monitoring/monitoring.js";
import { pruneRateLimits } from "../rate-limit/rate-limit.js";
import { reencryptFields } from "../security/field-encryption.js";


/**
 * Limpieza periódica. Cada tarea es idempotente, así que puede correr en todas las copias de la API a la vez.
 * - Ejecuciones de agentes abandonadas por una copia que se cayó (cada minuto).
 * - Sesiones y contadores de intentos vencidos, auditoría fuera del plazo de retención y conversaciones
 *   completas de ejecuciones viejas (cada hora). De esas ejecuciones se conservan los pasos y el resultado.
 */
export async function runMaintenance(db: Db, now = Date.now()) {
  const [audit, transcripts] = await Promise.all([
    db.delete(auditEvents).where(lt(auditEvents.createdAt, new Date(now - config.AUDIT_RETENTION_DAYS * 86_400_000).toISOString())).returning({ id: auditEvents.id }),
    db.update(agentRuns).set({ transcript: [] })
      .where(and(inArray(agentRuns.status, ["completed", "failed", "suggested"]), lt(agentRuns.startedAt, new Date(now - config.AGENT_TRANSCRIPT_DAYS * 86_400_000).toISOString()), sql`${agentRuns.transcript} <> '[]'`))
      .returning({ id: agentRuns.id }),
    pruneSessions(db, now),
    pruneRateLimits(db)
  ]);
  const accounts = await purgeAccounts(db, now);
  // Hasta 10 tandas por hora: una base grande se termina de cifrar (o de rotar) en pocas horas sin cargarla.
  let reencrypted = 0;
  for (let round = 0; round < 10; round += 1) { const count = await reencryptFields(db); reencrypted += count; if (!count) break; }
  return { audit: audit.length, transcripts: transcripts.length, reencrypted, ...accounts };
}

export function startMaintenance(db: Db) {
  const minute = setInterval(() => {
    void recoverInterruptedRuns(db).then((count) => { if (count) log("warn", "ejecuciones de agentes abandonadas marcadas como interrumpidas", { count }); })
      .catch((error) => reportError("falló la recuperación de ejecuciones", error));
  }, 60_000);
  const hourly = () => runMaintenance(db).then((result) => { if (result.audit || result.transcripts || result.reencrypted || result.deletedOrganizations || result.abandonedSignups) log("info", "mantenimiento", result); })
    .catch((error) => reportError("falló el mantenimiento", error));
  const hour = setInterval(() => { void hourly(); }, 60 * 60_000);
  const first = setTimeout(() => { void hourly(); }, 60_000);
  for (const timer of [minute, hour, first]) timer.unref();
  return { stop: () => { clearInterval(minute); clearInterval(hour); clearTimeout(first); } };
}
