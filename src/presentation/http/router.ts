import type { IncomingMessage, ServerResponse } from "node:http";
import { eq, sql } from "drizzle-orm";
import { MODULE_DISABLED, moduleOf, organizationModules } from "../../core/domain/common/modules.js";
import { can, forgetUser, sameOrganization, type Permission, type User } from "../../core/application/auth/auth.js";
import { users } from "../../infrastructure/db/schema.js";
import { withRoot, type Db } from "../../infrastructure/db/client.js";
import { HttpError, sendJson } from "./http.js";
import type { Mailer } from "../../infrastructure/mail/mailer.js";
import { auditToEvent, emitEvent } from "../../core/application/automation/automation.js";
import { recordAudit } from "../../core/application/security/security.js";
import { reportError } from "../../infrastructure/monitoring/monitoring.js";
import { invalidateOrganization } from "../../infrastructure/cache/cache.js";
import { config } from "../../config/config.js";
import { RequestLimiter } from "../../infrastructure/rate-limit/rate-limit.js";
import { sharedRedis } from "../../infrastructure/cache/redis.js";
import type { BreachChecker } from "../../core/domain/security/password-policy.js";

/** Límite por persona: frena a una sola cuenta (o un script con su sesión) sin castigar a la oficina que comparte IP. */
const userLimiter = new RequestLimiter("user", config.RATE_LIMIT_USER_PER_MIN);
/** Límite por organización: entre todas sus personas, para que un cliente no acapare la plataforma. */
const orgLimiter = new RequestLimiter("org", config.RATE_LIMIT_ORG_PER_MIN);
const tooMany = (message: string, retryAfter: number) => new HttpError(429, message, undefined, { "retry-after": String(retryAfter) });

export type Deps = {
  db: Db; mailer: Mailer; appUrl: string;
  /** Rechaza contraseñas filtradas (Have I Been Pwned). Sin definir, no se consulta. */
  breachCheck?: BreachChecker;
  /** Propietarios y administradores sin doble factor solo pueden configurarlo hasta activarlo. */
  mfaRequired?: boolean;
  /** Segunda barrera: las rutas de una organización corren con Row Level Security (rol veltrix_rls). */
  rls?: boolean;
  /** Réplica de lectura: los GET de organización van ahí (en una transacción de solo lectura). */
  readDb?: Db;
};
// ── Leer lo que uno acaba de escribir ─────────────────────────────────────
// La réplica puede ir unos milisegundos (o segundos) atrás: tras un cambio, las lecturas de esa persona van a la
// base principal durante READ_AFTER_WRITE_MS para que vea su propio cambio. Con Redis vale para todas las copias.
const recentWrites = new Map<string, number>();
async function markWrite(userId: string) {
  if (!config.READ_AFTER_WRITE_MS) return;
  const redis = sharedRedis();
  if (redis) { await redis.mark(`rw:${userId}`, config.READ_AFTER_WRITE_MS).catch(() => {}); return; }
  if (recentWrites.size > 50_000) recentWrites.clear();
  recentWrites.set(userId, Date.now() + config.READ_AFTER_WRITE_MS);
}
async function recentlyWrote(userId: string) {
  const redis = sharedRedis();
  if (redis) return redis.has(`rw:${userId}`).catch(() => true);
  const until = recentWrites.get(userId);
  return until !== undefined && until > Date.now();
}

export type PublicCtx = { req: IncomingMessage; res: ServerResponse; deps: Deps; db: Db; url: URL; params: Record<string, string>; ip: string; token?: string; headers: Record<string, string> };
export type Ctx = PublicCtx & { user: User; org: string };

/** Valor especial: la ruta ya escribió la respuesta (por ejemplo, un CSV). */
export const HANDLED = Symbol("handled");
type Result = unknown | typeof HANDLED;

/**
 * Respuesta que se completa después de confirmar la transacción de la ruta: `value` sirve para la auditoría
 * y los eventos; `finish` arma la respuesta final (por ejemplo, esperar a que una ejecución de agente avance).
 */
export class AfterCommit<T = unknown> { constructor(readonly value: T, readonly finish: (value: T) => Promise<unknown>) {} }

type RouteOptions = { permission?: Permission; audit?: string; status?: number; allowWithoutMfa?: boolean; /** GET que escribe: siempre a la base principal. */ primary?: boolean };
type Route = { method: string; path: string; pattern: RegExp; keys: string[]; public: boolean; options: RouteOptions; handler: (ctx: Ctx) => Promise<Result> };

const routes: Route[] = [];

function compile(path: string) {
  const keys: string[] = [];
  const source = path.replace(/:(\w+)/g, (_, key: string) => { keys.push(key); return "([^/]+)"; });
  return { pattern: new RegExp(`^${source}$`), keys };
}

/** Ruta que exige sesión. Si la ruta tiene `:org`, se verifica que el usuario pertenezca a esa organización. */
export function route(method: string, path: string, options: RouteOptions, handler: (ctx: Ctx) => Promise<Result>) {
  routes.push({ method, path, ...compile(path), public: false, options, handler });
}

/** Lista de rutas registradas (para las pruebas de aislamiento). */
export const registeredRoutes = () => routes.map(({ method, path, public: open, options }) => ({ method, path, public: open, permission: options.permission }));

/** Ruta pública (login, registro, recuperación, invitaciones). */
export function publicRoute(method: string, path: string, handler: (ctx: PublicCtx) => Promise<Result>, options: Pick<RouteOptions, "status"> = {}) {
  routes.push({ method, path, ...compile(path), public: true, options, handler: handler as (ctx: Ctx) => Promise<Result> });
}

export function match(method: string, pathname: string) {
  let pathMatched = false;
  for (const candidate of routes) {
    const found = candidate.pattern.exec(pathname);
    if (!found) continue;
    pathMatched = true;
    if (candidate.method !== method) continue;
    const params = Object.fromEntries(candidate.keys.map((key, index) => [key, decodeURIComponent(found[index + 1])]));
    return { route: candidate, params };
  }
  return pathMatched ? "method-not-allowed" as const : undefined;
}

export async function dispatch(base: PublicCtx, method: string, resolveUser: () => Promise<User | undefined>) {
  const found = match(method, base.url.pathname);
  if (!found) throw new HttpError(404, "Ruta no encontrada");
  if (found === "method-not-allowed") throw new HttpError(405, "Método no permitido");
  const { route: current, params } = found;
  const ctx = { ...base, params } as Ctx;
  if (!current.public) {
    const user = await resolveUser();
    if (!user) throw new HttpError(401, "Autenticación requerida");
    const [perUser, perOrg] = await Promise.all([userLimiter.hit(user.id), orgLimiter.hit(user.organizationId)]);
    if (!perUser.allowed) throw tooMany("Demasiadas solicitudes", perUser.retryAfter);
    if (!perOrg.allowed) throw tooMany("Tu organización superó el límite de solicitudes por minuto. Intenta en un momento.", perOrg.retryAfter);
    ctx.user = user;
    if (base.deps.mfaRequired && (user.role === "owner" || user.role === "admin") && !user.totpEnabledAt && !current.options.allowWithoutMfa) {
      // La caché de sesión de esta copia puede tener hasta 10 s: si lo acaba de activar en otra copia, se confirma en la base.
      const [fresh] = await base.db.select({ totpEnabledAt: users.totpEnabledAt }).from(users).where(eq(users.id, user.id)).limit(1);
      if (!fresh?.totpEnabledAt) throw new HttpError(403, "Tu rol exige activar el doble factor antes de continuar.", { code: "mfa_setup_required" });
      forgetUser(user.id);
      user.totpEnabledAt = fresh.totpEnabledAt;
    }
    if (params.org !== undefined) {
      if (!sameOrganization(user, params.org)) throw new HttpError(403, "No puedes acceder a otra organización");
      ctx.org = params.org;
    } else ctx.org = user.organizationId;
    if (current.options.permission && !can(user, current.options.permission)) throw new HttpError(403, "Permiso insuficiente");
    // Lo que el cliente no contrató no responde, aunque su rol tenga el permiso.
    const module = current.options.permission && moduleOf(current.options.permission);
    if (module && !(await organizationModules(base.db, ctx.org)).includes(module)) throw new HttpError(403, MODULE_DISABLED, { code: "module_disabled" });
  }
  const execute = async (scoped: Ctx) => {
    const result = await current.handler(scoped);
    if (result === HANDLED) return result;
    const record = result instanceof AfterCommit ? result.value : result;
    // Cualquier cambio (las rutas que cambian datos son las auditadas) limpia la caché de la organización.
    if (current.options.audit && scoped.org) invalidateOrganization(scoped.org);
    if (current.options.audit && scoped.user) {
      const resultId = (record as { id?: unknown } | undefined)?.id;
      await recordAudit(scoped.db, { organizationId: scoped.org, actorId: scoped.user.id, action: current.options.audit, resource: current.options.audit.split(".")[0],
        metadata: { ...(params.id ? { id: params.id } : typeof resultId === "string" ? { id: resultId } : {}), ip: scoped.ip } });
      const event = auditToEvent[current.options.audit];
      if (event && record && typeof record === "object") {
        // Un fallo en una automatización nunca debe romper la operación que la disparó.
        const subject = ((record as { lead?: object }).lead ?? record) as Record<string, unknown>;
        const payload = { ...subject, ...(event.startsWith("lead.") ? { leadId: subject.id } : {}) };
        // Dentro de un punto de guardado: si falla, la operación principal sigue intacta.
        await scoped.db.transaction((savepoint) => emitEvent(withRoot(savepoint as unknown as Db, scoped.db), scoped.org, event, payload))
          .catch((error) => reportError("falló un evento de automatización", error, { event }));
      }
    }
    return result;
  };
  // Con :org en la ruta, todo (la ruta, la auditoría y los eventos) corre en una transacción con el rol veltrix_rls:
  // PostgreSQL solo deja tocar filas de esa organización aunque una consulta olvide el filtro.
  const queue: (() => void)[] = [];
  const replica = base.deps.readDb && method === "GET" && !current.public && params.org !== undefined && !current.options.audit && !current.options.primary
    && !(await recentlyWrote(ctx.user.id)) ? base.deps.readDb : undefined;
  const scopedDb = replica ?? base.db;
  let result = (base.deps.rls || replica) && !current.public && params.org !== undefined
    ? await scopedDb.transaction(async (tx) => {
      if (replica) await tx.execute(sql`set transaction read only`);
      if (base.deps.rls) await tx.execute(sql`select set_config('role', 'veltrix_rls', true), set_config('app.org_id', ${ctx.org}, true)`);
      return execute({ ...ctx, db: withRoot(tx as unknown as Db, base.db, queue) });
    })
    : await execute(ctx);
  for (const work of queue) work();
  if (method !== "GET" && !current.public && ctx.user && base.deps.readDb) await markWrite(ctx.user.id);
  if (result instanceof AfterCommit) result = await result.finish(result.value);
  if (result === HANDLED) return;
  const status = current.options.status ?? (result === undefined ? 204 : 200);
  sendJson(ctx.res, status, result ?? null, ctx.headers);
}
