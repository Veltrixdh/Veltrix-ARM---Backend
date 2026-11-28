import { createServer } from "node:http";
import { hostname } from "node:os";
import { sql } from "drizzle-orm";
import { startAgentWorker, recoverInterruptedRuns } from "../../core/application/agents/agent-runtime.js";
import { startScheduler } from "../../core/application/automation/automation.js";
import { connectBus } from "../../infrastructure/bus/bus.js";
import { config } from "../../config/config.js";
import { connectDatabase } from "../../infrastructure/db/client.js";
import { startMaintenance } from "../../infrastructure/jobs/maintenance.js";
import { log, reportError } from "../../infrastructure/monitoring/monitoring.js";
import { connectRedis, useRedis } from "../../infrastructure/cache/redis.js";

/**
 * Trabajador: ejecuta los agentes encolados por la API (AGENT_EXECUTION=queue), el programador de
 * automatizaciones y el mantenimiento. Se escala aparte de la API: más trabajadores = más agentes a la vez,
 * sin quitarle capacidad a las páginas. Mismo código e imagen que la API: `node dist/worker.js`.
 */
async function startWorker() {
  const database = await connectDatabase(config.DATABASE_URL, { poolMax: config.DB_POOL_MAX, prepare: config.DB_PREPARE, ssl: config.DB_SSL, sslCa: config.DB_SSL_CA });
  const redis = config.REDIS_URL ? await connectRedis(config.REDIS_URL) : undefined;
  useRedis(redis);
  const bus = await connectBus(redis, database.channel);
  await recoverInterruptedRuns(database.db);
  const worker = startAgentWorker(database.db);
  const scheduler = config.SCHEDULER_ENABLED ? startScheduler(database.db) : undefined;
  const maintenance = startMaintenance(database.db);
  log("info", "trabajador listo", { concurrencia: config.AGENT_WORKER_CONCURRENCY, porOrganizacion: config.AGENT_MAX_CONCURRENT_PER_ORG, avisos: bus, agentes: config.ANTHROPIC_API_KEY ? config.AGENT_MODEL : "simulado" });

  // Salud para Docker/Kubernetes: responde mientras la base contesta.
  const health = createServer((request, response) => {
    void database.db.execute(sql`select 1`).then(() => {
      response.writeHead(200, { "content-type": "application/json" });
      response.end(JSON.stringify({ status: "ok", service: "veltrix-worker", instance: hostname(), running: worker.running }));
    }).catch(() => { response.writeHead(503); response.end(); });
  });
  health.listen(config.WORKER_PORT);

  const shutdown = (signal: string) => {
    log("info", "trabajador cerrando: termina lo que está ejecutando", { signal });
    scheduler?.stop(); maintenance.stop(); health.close();
    void worker.stop().then(() => Promise.all([database.close(), redis?.close()])).finally(() => process.exit(0));
    setTimeout(() => process.exit(1), 60_000).unref();
  };
  process.on("SIGTERM", () => shutdown("SIGTERM"));
  process.on("SIGINT", () => shutdown("SIGINT"));
  process.on("unhandledRejection", (reason) => reportError("promesa rechazada sin controlar", reason));
}

startWorker().catch((error) => { console.error("[veltrix-worker] no se pudo iniciar", error); process.exit(1); });
