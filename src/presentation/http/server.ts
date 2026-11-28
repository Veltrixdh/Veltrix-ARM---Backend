import { hostname } from "node:os";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { getUserFromSession } from "../../core/application/auth/auth.js";
import { connectBus } from "../../infrastructure/bus/bus.js";
import { connectRedis, useRedis } from "../../infrastructure/cache/redis.js";
import { startMaintenance } from "../../infrastructure/jobs/maintenance.js";
import { config } from "../../config/config.js";
import { connectDatabase, type Database } from "../../infrastructure/db/client.js";
import { assertSameOrigin, clientIp, HttpError, sendJson, sendPreflight } from "./http.js";
import { createMailer } from "../../infrastructure/mail/mailer.js";
import { defaultBreachChecker } from "../../core/domain/security/password-policy.js";
import { log, reportError, trackRequest } from "../../infrastructure/monitoring/monitoring.js";
import { RequestLimiter } from "../../infrastructure/rate-limit/rate-limit.js";
import { dispatch, type Deps } from "./router.js";
import { drainRuns, recoverInterruptedRuns } from "../../core/application/agents/agent-runtime.js";
import { startScheduler } from "../../core/application/automation/automation.js";
import "./routes.js";
import { seedDemo } from "../cli/seed.js";

const requestLimiter = new RequestLimiter("ip", config.RATE_LIMIT_IP_PER_MIN);
let defaultDeps: Deps | undefined;

function tokenFromRequest(request: IncomingMessage): string | undefined {
  const authorization = request.headers.authorization;
  if (authorization?.startsWith("Bearer ")) return authorization.slice(7);
  const cookie = request.headers.cookie?.split(";").map((part) => part.trim()).find((part) => part.startsWith("veltrix_session="));
  return cookie?.slice("veltrix_session=".length) || undefined;
}

/** Punto de entrada: ningún error de una ruta puede tumbar el proceso. */
export async function requestHandler(request: IncomingMessage, response: ServerResponse, deps: Deps | undefined = defaultDeps) {
  try {
    if (request.method === "OPTIONS") { sendPreflight(response); return; }
    const ip = clientIp(request);
    trackRequest(request, response, ip);
    const limited = await requestLimiter.hit(ip);
    if (!limited.allowed) throw new HttpError(429, "Demasiadas solicitudes", undefined, { "retry-after": String(limited.retryAfter) });
    assertSameOrigin(request);
    const url = new URL(request.url ?? "/", "http://localhost");
    if (request.method === "GET" && url.pathname === "/health") {
      let database: "ok" | "error" | "not-configured" = "not-configured";
      if (deps) database = await deps.db.execute("select 1").then(() => "ok" as const, () => "error" as const);
      if (database === "error") reportError("la base de datos no responde", new Error("select 1 falló en /health"));
      sendJson(response, database === "error" ? 503 : 200, { status: database === "error" ? "degraded" : "ok", service: "veltrix-api", instance: hostname(), timestamp: new Date().toISOString(), uptimeSeconds: Math.round(process.uptime()), database });
      return;
    }
    if (!deps) throw new HttpError(503, "La base de datos todavía no está lista");
    const token = tokenFromRequest(request);
    await dispatch({ req: request, res: response, deps, db: deps.db, url, params: {}, ip, token, headers: {} }, request.method ?? "GET", () => getUserFromSession(deps.db, token));
  } catch (error) {
    if (error instanceof HttpError) {
      sendJson(response, error.status, { error: error.message, ...(error.details ? { details: error.details } : {}) }, error.headers);
      return;
    }
    reportError("error no controlado en la API", error, { method: request.method, path: (request.url ?? "/").split("?")[0] });
    if (!response.headersSent) sendJson(response, 500, { error: "Error interno del servidor" });
    else response.end();
  }
}

/** Nombre de servicio de Docker (sin puntos), la propia máquina o una IP privada: la conexión no sale a internet. */
export const isPrivateHost = (host: string) => !host.includes(".") || /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host) || host === "::1";

export async function startServer() {
  const database: Database = await connectDatabase(config.DATABASE_URL, { migrate: config.DB_MIGRATE, poolMax: config.DB_POOL_MAX, prepare: config.DB_PREPARE, ssl: config.DB_SSL, sslCa: config.DB_SSL_CA });
  const dbHost = (() => { try { return new URL(config.DATABASE_URL).hostname; } catch { return ""; } })();
  if (config.isProduction && config.DB_SSL === "disable" && database.kind === "postgres" && !isPrivateHost(dbHost)) {
    log("warn", "la conexión a PostgreSQL no usa TLS y la base no está en la red privada de Docker: define DB_SSL=verify-full", { host: dbHost });
  }
  // Réplica de lectura: sin migraciones (llegan por replicación) y con su propio pool.
  const replica = config.DATABASE_READ_URL ? await connectDatabase(config.DATABASE_READ_URL, { migrate: false, poolMax: config.DB_POOL_MAX, prepare: config.DB_PREPARE, ssl: config.DB_SSL, sslCa: config.DB_SSL_CA }) : undefined;
  if (replica && config.DB_RLS && !replica.rls) throw new Error("La réplica de lectura no tiene el rol veltrix_rls: ¿es una réplica de esta base?");
  const redis = config.REDIS_URL ? await connectRedis(config.REDIS_URL) : undefined;
  useRedis(redis);
  const bus = await connectBus(redis, database.channel);
  log("info", "servicios compartidos", { replicaDeLectura: replica ? "conectada" : "sin configurar (DATABASE_READ_URL)", redis: redis ? "conectado" : "sin configurar (REDIS_URL)", avisosEntreCopias: bus });
  const rls = config.DB_RLS && database.rls;
  if (config.DB_RLS && !database.rls) log("warn", "Row Level Security inactivo: el rol veltrix_rls no existe o esta conexión no puede usarlo (ver DEPLOY.md)");
  console.log(`[veltrix-api] base de datos conectada (${database.kind}) y migraciones aplicadas`);
  if (config.seedDemoUser) {
    const password = config.DEMO_USER_PASSWORD ?? (await import("node:crypto")).randomBytes(12).toString("base64url");
    const created = await seedDemo(database.db, { email: config.DEMO_USER_EMAIL, password });
    if (created) console.log(`[veltrix-api] organización demo creada · ${config.DEMO_USER_EMAIL}` + (config.DEMO_USER_PASSWORD ? "" : ` · contraseña: ${password} (guárdala o fija DEMO_USER_PASSWORD)`));
  }
  const interrupted = await recoverInterruptedRuns(database.db);
  if (interrupted) console.log(`[veltrix-api] ${interrupted} ejecución(es) de agentes marcadas como interrumpidas por el reinicio`);
  console.log(config.ANTHROPIC_API_KEY ? `[veltrix-api] agentes con Claude (${config.AGENT_MODEL}, esfuerzo ${config.AGENT_EFFORT})` : "[veltrix-api] agentes en modo simulado (define ANTHROPIC_API_KEY para usar Claude)");
  const scheduler = config.SCHEDULER_ENABLED ? startScheduler(database.db) : undefined;
  defaultDeps = { db: database.db, mailer: createMailer(), appUrl: config.APP_URL, breachCheck: defaultBreachChecker, mfaRequired: config.mfaRequired, rls, readDb: replica?.db };
  const maintenance = startMaintenance(database.db);

  const server = createServer((request, response) => { void requestHandler(request, response); });
  server.requestTimeout = 30_000;
  server.headersTimeout = 15_000;
  server.on("error", (error: NodeJS.ErrnoException) => {
    console.error(error.code === "EADDRINUSE" ? `[veltrix-api] el puerto ${config.API_PORT} ya está en uso. Cierra el otro proceso o cambia API_PORT.` : "[veltrix-api] error del servidor", error.code === "EADDRINUSE" ? "" : error);
    void database.close().finally(() => process.exit(1));
  });
  server.listen({ port: config.API_PORT, host: process.env.API_HOST }, () => console.log(`[veltrix-api] escuchando en http://localhost:${config.API_PORT}`));

  const shutdown = (signal: string) => {
    console.log(`[veltrix-api] ${signal} recibido, cerrando…`);
    scheduler?.stop();
    maintenance.stop();
    server.close(() => { void drainRuns().then(() => Promise.all([database.close(), replica?.close(), redis?.close()])).finally(() => process.exit(0)); });
    setTimeout(() => process.exit(1), 10_000).unref();
  };
  process.on("SIGTERM", () => shutdown("SIGTERM"));
  process.on("SIGINT", () => shutdown("SIGINT"));
  process.on("unhandledRejection", (reason) => reportError("promesa rechazada sin controlar", reason));
  log("info", "monitoreo activo", { alertas: config.ALERT_WEBHOOK_URL ? "webhook configurado" : "sin webhook (ALERT_WEBHOOK_URL)", registroDeSolicitudes: config.LOG_REQUESTS ? "todas" : "lentas y errores" });
}

if (process.env.NODE_ENV !== "test" && !process.env.VITEST) {
  startServer().catch((error) => { console.error("[veltrix-api] no se pudo iniciar", error); process.exit(1); });
}
