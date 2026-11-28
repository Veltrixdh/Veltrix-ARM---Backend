import * as platform from "../../core/application/platform/platform.js";
import { assertPlatformAdmin } from "../../core/application/platform/platform.js";
import { eq } from "drizzle-orm";
import * as accounts from "../../core/application/auth/accounts.js";
import * as security from "../../core/application/auth/account-security.js";
import * as sessionsModule from "../../core/application/auth/account-sessions.js";
import { assertPasswordNotBreached } from "../../core/domain/security/password-policy.js";
import { agentModel, agentUsage, settle } from "../../core/application/agents/agent-runtime.js";
import { toolCatalog, toolNames, toolsForAgent } from "../../core/domain/agents/agent-tools.js";
import * as agentsModule from "../../core/application/agents/agents.js";
import { authenticate, createSession, hashPassword, deleteSession, getOrganization, getUserFromSession, normalizeEmail, permissionsFor, publicUser, SESSION_TTL_MS, type User } from "../../core/application/auth/auth.js";
import * as automation from "../../core/application/automation/automation.js";
import * as crm from "../../core/application/crm/crm.js";
import { getDashboardSummary, type DashboardPeriod } from "../../core/application/dashboard/dashboard.js";
import { teams, workspaces } from "../../infrastructure/db/schema.js";
import * as finance from "../../core/application/finance/finance.js";
import { corsHeaders, HttpError, parseBody, securityHeaders, sessionCookie } from "./http.js";
import * as integrations from "../../core/application/integrations/integrations.js";
import { buildImpactMap, calculateHealthIndex, listMemories, simulateScenario } from "../../core/application/intelligence/intelligence.js";
import * as knowledge from "../../core/application/knowledge/knowledge.js";
import { actionMail } from "../../infrastructure/mail/mailer.js";
import * as projectsModule from "../../core/application/projects/projects.js";
import { pageParams, searchParam } from "../../core/application/common/pagination.js";
import { invalidateOrganization, orgCache } from "../../infrastructure/cache/cache.js";
import * as subjects from "../../core/domain/security/data-subjects.js";
import { SharedRateLimiter } from "../../infrastructure/rate-limit/rate-limit.js";
import { AfterCommit, HANDLED, publicRoute, route, type Ctx, type PublicCtx } from "./router.js";
import { rootDb } from "../../infrastructure/db/client.js";
import { exportOrganizationData, getUsage, listAudit, recordAudit, withinLimit } from "../../core/application/security/security.js";
import * as v from "../../core/application/validation/validation.js";
import * as oauth from "../../core/application/auth/oauth.js";
import { config } from "../../config/config.js";

/** 5 intentos fallidos por correo e IP cada 15 minutos. */
export const loginLimiter = new SharedRateLimiter("login", 5, 15 * 60_000);
/** 30 intentos fallidos por IP cada 15 minutos, sin importar el correo (frena a quien prueba muchas cuentas). */
export const ipLoginLimiter = new SharedRateLimiter("login-ip", 30, 15 * 60_000);
/** 10 registros, recuperaciones o aceptaciones por IP cada hora. */
export const signupLimiter = new SharedRateLimiter("signup", 10, 60 * 60_000);
const dashboardCache = orgCache<Awaited<ReturnType<typeof getDashboardSummary>>>(15_000);
const sessionMaxAge = Math.floor(SESSION_TTL_MS / 1000);
const limit = async (ctx: PublicCtx, key: string, message: string) => { if (!(await signupLimiter.hit(ctx.db, key)).allowed) throw new HttpError(429, message); };

const mfaSetupPending = (ctx: PublicCtx, user: User) => !!ctx.deps.mfaRequired && security.mfaRequiredFor(user) && !user.totpEnabledAt;
async function startSession(ctx: PublicCtx, user: User) {
  const organization = (await getOrganization(ctx.db, user.organizationId))!;
  const origin = meta(ctx);
  if (await sessionsModule.isUnfamiliarDevice(ctx.db, user.id, origin)) {
    notice(ctx, user, "Nuevo inicio de sesión en tu cuenta de Veltrix",
      `Hola ${user.name}, alguien entró a tu cuenta desde ${sessionsModule.describeDevice(origin.userAgent)} (IP ${origin.ip}) el ${nowText()}.`);
  }
  const session = await createSession(ctx.db, user.id, origin);
  ctx.headers["set-cookie"] = sessionCookie(session.token, sessionMaxAge);
  return { user: publicUser(user, organization), permissions: permissionsFor(user), mfaSetupRequired: mfaSetupPending(ctx, user) };
}
const appLink = (ctx: PublicCtx, path: string) => `${ctx.deps.appUrl.replace(/\/$/, "")}/#/${path}`;
const link = (ctx: PublicCtx, path: string, token: string) => `${appLink(ctx, path)}?token=${encodeURIComponent(token)}`;
const audit = (ctx: PublicCtx, organizationId: string, actorId: string, action: string) => recordAudit(ctx.db, { organizationId, actorId, action, resource: action.split(".")[0], metadata: { ip: ctx.ip } });
const meta = (ctx: PublicCtx) => ({ ip: ctx.ip, userAgent: String(ctx.req.headers["user-agent"] ?? "") });
/** Los correos salen sin bloquear la respuesta: así el tiempo no revela si la cuenta existe. */
const sendLater = (ctx: PublicCtx, mail: Parameters<PublicCtx["deps"]["mailer"]["send"]>[0]) => { void ctx.deps.mailer.send(mail).catch((error) => console.error("[veltrix-mail] no se pudo enviar", error)); };
const nowText = () => new Date().toLocaleString("es-CO", { dateStyle: "long", timeStyle: "short", timeZone: "America/Bogota" });
/** Aviso de seguridad a la persona: si no fue ella, el enlace la lleva a revisar sesiones y cambiar la contraseña. */
const notice = (ctx: PublicCtx, user: Pick<User, "email" | "name">, subject: string, intro: string) => sendLater(ctx, actionMail(user.email, subject, intro,
  "Revisar mi seguridad", appLink(ctx, "configuracion"), "Si fuiste tú, no tienes que hacer nada. Si no, cambia tu contraseña y cierra las sesiones que no reconozcas."));
const verificationMail = (ctx: PublicCtx, user: Pick<User, "email" | "name">, token: string) => actionMail(user.email, "Confirma tu correo en Veltrix",
  `Hola ${user.name}, confirma que este correo es tuyo para activar tu cuenta de Veltrix Suite.`, "Confirmar mi correo", link(ctx, "verificar", token),
  "El enlace vence en 24 horas. Si no creaste una cuenta, ignora este correo: la borraremos en unos días.");
const SIGNUP_MESSAGE = "Te enviamos un correo para confirmar tu cuenta. Ábrelo para entrar.";

// ── Autenticación ────────────────────────────────────────────────────────
publicRoute("POST", "/auth/login", async (ctx) => {
  const body = await parseBody(ctx.req, v.loginSchema);
  const key = `${normalizeEmail(body.email)}|${ctx.ip}`;
  const tooMany = (retryAfter: number, message: string) => new HttpError(429, `${message} Intenta de nuevo en ${Math.ceil(retryAfter / 60)} min.`, undefined, { "retry-after": String(retryAfter) });
  const perEmail = await loginLimiter.check(ctx.db, key);
  if (perEmail.blocked) throw tooMany(perEmail.retryAfter, "Demasiados intentos.");
  const perIp = await ipLoginLimiter.check(ctx.db, ctx.ip);
  if (perIp.blocked) throw tooMany(perIp.retryAfter, "Demasiados intentos fallidos desde esta conexión.");
  const candidate = await security.findUserByEmail(ctx.db, body.email);
  const locked = candidate ? security.lockedFor(candidate) : 0;
  if (locked) throw tooMany(locked, "Bloqueamos esta cuenta un tiempo por intentos fallidos. Puedes restablecer la contraseña o esperar.");
  const user = await authenticate(ctx.db, body.email, body.password);
  if (!user) {
    await Promise.all([loginLimiter.hit(ctx.db, key), ipLoginLimiter.hit(ctx.db, ctx.ip)]);
    if (candidate) {
      const { justLocked } = await security.recordFailedLogin(ctx.db, candidate.id);
      if (justLocked) {
        await audit(ctx, candidate.organizationId, candidate.id, "session.locked");
        sendLater(ctx, actionMail(candidate.email, "Bloqueamos temporalmente el acceso a tu cuenta",
          `Hola ${candidate.name}, hubo ${security.LOCK_THRESHOLD} intentos seguidos de entrar a tu cuenta de Veltrix con una contraseña incorrecta, así que la bloqueamos por un rato.`,
          "Restablecer mi contraseña", appLink(ctx, "recuperar"), "Si fuiste tú, espera unos minutos o restablece la contraseña. Si no fuiste tú, cámbiala y activa el doble factor."));
      }
    }
    throw new HttpError(401, "Correo o contraseña incorrectos");
  }
  await loginLimiter.reset(ctx.db, key);
  await security.clearFailedLogins(ctx.db, user);
  if (!user.emailVerifiedAt) throw new HttpError(403, "Confirma tu correo antes de entrar. Te podemos reenviar el enlace.", { code: "email_not_verified" });
  if (user.totpEnabledAt) return { mfaRequired: true, challenge: await security.createMfaChallenge(ctx.db, user.id) };
  await audit(ctx, user.organizationId, user.id, "session.login");
  return startSession(ctx, user);
});

publicRoute("POST", "/auth/mfa/verify", async (ctx) => {
  await limit(ctx, `mfa|${ctx.ip}`, "Demasiados intentos. Intenta más tarde.");
  const body = await parseBody(ctx.req, v.mfaLoginSchema);
  const { user, method } = await security.completeMfaChallenge(ctx.db, body.challenge, body.code);
  await audit(ctx, user.organizationId, user.id, method === "backup" ? "session.login_backup_code" : "session.login");
  return startSession(ctx, user);
});

publicRoute("GET", "/auth/google", async (ctx) => {
  const redirectUri = config.GOOGLE_REDIRECT_URI || `${ctx.url.origin}/auth/google/callback`;
  const state = ctx.url.searchParams.get("state") || "";
  const authUrl = oauth.getGoogleAuthUrl(redirectUri, state);
  if (ctx.url.searchParams.get("mode") === "json") {
    return { url: authUrl };
  }
  ctx.res.writeHead(302, { Location: authUrl });
  ctx.res.end();
  return HANDLED;
});

publicRoute("GET", "/auth/google/callback", async (ctx) => {
  const code = ctx.url.searchParams.get("code");
  const errorParam = ctx.url.searchParams.get("error");
  if (errorParam || !code) {
    const errorMsg = errorParam || "No se recibió código de autorización de Google";
    ctx.res.writeHead(302, { Location: `${config.APP_URL}/?error=${encodeURIComponent(errorMsg)}` });
    ctx.res.end();
    return HANDLED;
  }

  const redirectUri = config.GOOGLE_REDIRECT_URI || `${ctx.url.origin}/auth/google/callback`;
  const tokens = await oauth.exchangeGoogleCode(code, redirectUri);
  const profile = await oauth.fetchGoogleUserInfo(tokens.access_token);
  const { user, isNew } = await oauth.authenticateWithGoogle(ctx.db, profile, meta(ctx));
  await audit(ctx, user.organizationId, user.id, isNew ? "session.register_google" : "session.login_google");
  await startSession(ctx, user);

  ctx.res.writeHead(302, { Location: `${config.APP_URL}/` });
  ctx.res.end();
  return HANDLED;
});

publicRoute("POST", "/auth/google", async (ctx) => {
  const body = await parseBody(ctx.req, v.googleAuthSchema);
  const redirectUri = body.redirectUri || config.GOOGLE_REDIRECT_URI || `${ctx.url.origin}/auth/google/callback`;
  const tokens = await oauth.exchangeGoogleCode(body.code, redirectUri);
  const profile = await oauth.fetchGoogleUserInfo(tokens.access_token);
  const { user, isNew } = await oauth.authenticateWithGoogle(ctx.db, profile, meta(ctx));
  await audit(ctx, user.organizationId, user.id, isNew ? "session.register_google" : "session.login_google");
  return startSession(ctx, user);
});

publicRoute("POST", "/auth/register", async (ctx) => {
  await limit(ctx, `register|${ctx.ip}`, "Demasiados registros desde esta conexión. Intenta más tarde.");
  const body = await parseBody(ctx.req, v.registerSchema);
  await assertPasswordNotBreached(ctx.deps.breachCheck, body.password);
  const result = await accounts.registerAccount(ctx.db, body, meta(ctx));
  if (result.status === "created") {
    await audit(ctx, result.user.organizationId, result.user.id, "account.register");
    sendLater(ctx, verificationMail(ctx, result.user, await security.issueEmailVerification(ctx.db, result.user.id)));
  } else if (!result.user.emailVerifiedAt) {
    sendLater(ctx, verificationMail(ctx, result.user, await security.issueEmailVerification(ctx.db, result.user.id)));
  } else {
    // La respuesta es la misma que en un registro nuevo: solo el titular del correo se entera de que la cuenta ya existe.
    await hashPassword(body.password);
    sendLater(ctx, actionMail(result.user.email, "Ya tienes una cuenta en Veltrix",
      `Hola ${result.user.name}, alguien intentó crear una cuenta nueva con este correo, pero ya tienes una.`, "Recuperar mi contraseña", appLink(ctx, "recuperar"),
      "Si no fuiste tú, puedes ignorar este correo: no se creó nada."));
  }
  return { message: SIGNUP_MESSAGE };
}, { status: 202 });

publicRoute("POST", "/auth/verify", async (ctx) => {
  await limit(ctx, `verify|${ctx.ip}`, "Demasiados intentos. Intenta más tarde.");
  const { token } = await parseBody(ctx.req, v.verifyEmailSchema);
  const user = await security.confirmEmailVerification(ctx.db, token);
  await audit(ctx, user.organizationId, user.id, "account.verify_email");
  if (user.totpEnabledAt) return { verified: true };
  return startSession(ctx, user);
});

publicRoute("POST", "/auth/verify/resend", async (ctx) => {
  await limit(ctx, `verify-resend|${ctx.ip}`, "Demasiadas solicitudes. Intenta más tarde.");
  const { email } = await parseBody(ctx.req, v.recoverySchema);
  const user = await security.findUserByEmail(ctx.db, email);
  if (user && !user.emailVerifiedAt) sendLater(ctx, verificationMail(ctx, user, await security.issueEmailVerification(ctx.db, user.id)));
  return { message: "Si la cuenta está pendiente de confirmar, te enviamos un enlace nuevo." };
}, { status: 202 });

publicRoute("POST", "/auth/logout", async (ctx) => {
  const user = await getUserFromSession(ctx.db, ctx.token);
  await deleteSession(ctx.db, ctx.token);
  if (user) await audit(ctx, user.organizationId, user.id, "session.logout");
  ctx.headers["set-cookie"] = sessionCookie("", 0);
  return undefined;
});

publicRoute("POST", "/auth/recovery/request", async (ctx) => {
  await limit(ctx, `recovery|${ctx.ip}`, "Demasiadas solicitudes. Intenta más tarde.");
  const { email } = await parseBody(ctx.req, v.recoverySchema);
  const reset = await accounts.requestPasswordReset(ctx.db, email);
  if (reset) {
    sendLater(ctx, actionMail(reset.user.email, "Restablece tu contraseña de Veltrix",
      `Hola ${reset.user.name}, recibimos una solicitud para restablecer tu contraseña.`, "Crear nueva contraseña", link(ctx, "restablecer", reset.token),
      "El enlace vence en 30 minutos. Si no lo pediste, ignora este correo."));
  }
  return { message: "Si la cuenta existe, recibirá instrucciones de recuperación" };
}, { status: 202 });

publicRoute("POST", "/auth/recovery/confirm", async (ctx) => {
  await limit(ctx, `recovery-confirm|${ctx.ip}`, "Demasiados intentos. Intenta más tarde.");
  const body = await parseBody(ctx.req, v.recoveryConfirmSchema);
  await assertPasswordNotBreached(ctx.deps.breachCheck, body.password);
  const user = await accounts.confirmPasswordReset(ctx.db, body.token, body.password);
  await audit(ctx, user.organizationId, user.id, "password.reset");
  notice(ctx, user, "Tu contraseña de Veltrix cambió", `Hola ${user.name}, la contraseña de tu cuenta se restableció con un enlace de recuperación el ${nowText()}. Cerramos todas las sesiones abiertas.`);
  return { message: "Tu contraseña se actualizó. Ya puedes iniciar sesión." };
});

publicRoute("GET", "/invitations/:token", async (ctx) => accounts.describeInvitation(ctx.db, ctx.params.token));

publicRoute("POST", "/invitations/accept", async (ctx) => {
  await limit(ctx, `invite|${ctx.ip}`, "Demasiados intentos. Intenta más tarde.");
  const body = await parseBody(ctx.req, v.acceptInvitationSchema);
  await assertPasswordNotBreached(ctx.deps.breachCheck, body.password);
  const { user } = await accounts.acceptInvitation(ctx.db, body, meta(ctx));
  await audit(ctx, user.organizationId, user.id, "invitation.accept");
  return startSession(ctx, user);
}, { status: 201 });

route("GET", "/auth/me", { allowWithoutMfa: true }, async (ctx) => startSessionInfo(ctx));
async function startSessionInfo(ctx: Ctx) {
  const organization = (await getOrganization(ctx.db, ctx.user.organizationId))!;
  return { user: publicUser(ctx.user, organization), permissions: permissionsFor(ctx.user), mfaSetupRequired: mfaSetupPending(ctx, ctx.user) };
}

// ── Doble factor y cuenta propia ─────────────────────────────────────────
route("GET", "/auth/mfa", { allowWithoutMfa: true }, async (ctx) => ({
  enabled: !!ctx.user.totpEnabledAt, required: !!ctx.deps.mfaRequired && security.mfaRequiredFor(ctx.user), backupCodesLeft: await security.remainingBackupCodes(ctx.db, ctx.user.id)
}));
route("POST", "/auth/mfa/setup", { allowWithoutMfa: true }, async (ctx) => security.startMfaSetup(ctx.db, ctx.user));
route("POST", "/auth/mfa/enable", { allowWithoutMfa: true, audit: "security.mfa_enable" }, async (ctx) => {
  const { code } = await parseBody(ctx.req, v.mfaCodeSchema);
  const backupCodes = await security.enableMfa(ctx.db, ctx.user, code);
  notice(ctx, ctx.user, "Activaste el doble factor en Veltrix", `Hola ${ctx.user.name}, desde el ${nowText()} tu cuenta pide un código de tu app de autenticación al entrar.`);
  return { backupCodes };
});
route("POST", "/auth/mfa/backup-codes", { audit: "security.mfa_backup_codes" }, async (ctx) => {
  const { code } = await parseBody(ctx.req, v.mfaCodeSchema);
  return { backupCodes: await security.regenerateBackupCodes(ctx.db, ctx.user, code) };
});
route("POST", "/auth/mfa/disable", { audit: "security.mfa_disable" }, async (ctx) => {
  if (ctx.deps.mfaRequired && security.mfaRequiredFor(ctx.user)) throw new HttpError(409, "Tu rol exige el doble factor: no se puede desactivar.");
  const body = await parseBody(ctx.req, v.mfaDisableSchema);
  await security.disableMfa(ctx.db, ctx.user, body.password, body.code);
  notice(ctx, ctx.user, "Desactivaste el doble factor en Veltrix", `Hola ${ctx.user.name}, el ${nowText()} se desactivó el doble factor de tu cuenta. Ahora basta la contraseña para entrar.`);
});

// ── Contraseña y sesiones propias ────────────────────────────────────────
route("POST", "/auth/password", { audit: "security.password_change" }, async (ctx) => {
  const body = await parseBody(ctx.req, v.changePasswordSchema);
  await assertPasswordNotBreached(ctx.deps.breachCheck, body.newPassword);
  const closed = await sessionsModule.changePassword(ctx.db, ctx.user, body.currentPassword, body.newPassword, ctx.token);
  notice(ctx, ctx.user, "Tu contraseña de Veltrix cambió", `Hola ${ctx.user.name}, cambiaste la contraseña de tu cuenta el ${nowText()}. Cerramos las demás sesiones abiertas.`);
  return { closedSessions: closed };
});
route("GET", "/auth/sessions", { allowWithoutMfa: true }, async (ctx) => ({ sessions: await sessionsModule.listSessions(ctx.db, ctx.user.id, ctx.token) }));
route("DELETE", "/auth/sessions/:id", { audit: "security.session_revoke" }, async (ctx) => { await sessionsModule.revokeSession(ctx.db, ctx.user.id, ctx.params.id, ctx.token); });
route("POST", "/auth/sessions/revoke-others", { audit: "security.sessions_revoke_others" }, async (ctx) => ({ closedSessions: await sessionsModule.revokeOtherSessions(ctx.db, ctx.user.id, ctx.token) }));
route("POST", "/auth/account/delete", { allowWithoutMfa: true }, async (ctx) => {
  const { password } = await parseBody(ctx.req, v.confirmPasswordSchema);
  await security.deleteOwnAccount(ctx.db, ctx.user, password);
  await recordAudit(ctx.db, { organizationId: ctx.user.organizationId, actorId: ctx.user.id, action: "account.delete", resource: "account", metadata: { ip: ctx.ip } });
  ctx.headers["set-cookie"] = sessionCookie("", 0);
  return undefined;
});

// ── Eliminación de la organización (solo propietarios, con plazo de gracia) ──
const ownerOnly = (ctx: Ctx) => { if (ctx.user.role !== "owner") throw new HttpError(403, "Solo un propietario puede eliminar la organización"); };
route("GET", "/organizations/:org/deletion", { permission: "security:read" }, async (ctx) => ({ scheduledFor: await security.organizationDeletionDate(ctx.db, ctx.org) }));
route("POST", "/organizations/:org/deletion", { permission: "security:write", audit: "organization.deletion_scheduled" }, async (ctx) => {
  ownerOnly(ctx);
  const { password } = await parseBody(ctx.req, v.confirmPasswordSchema);
  const scheduledFor = await security.scheduleOrganizationDeletion(ctx.db, ctx.user, password);
  const owners = (await accounts.listMembers(ctx.db, ctx.org)).filter((member) => member.role === "owner" || member.role === "admin");
  const date = new Date(scheduledFor).toLocaleDateString("es-CO", { day: "numeric", month: "long", year: "numeric", timeZone: "America/Bogota" });
  for (const member of owners) sendLater(ctx, actionMail(member.email, "Se programó la eliminación de tu organización en Veltrix",
    `${ctx.user.name} pidió eliminar la organización y todos sus datos. Se borrarán de forma definitiva el ${date}.`, "Revisar o cancelar", appLink(ctx, "configuracion"),
    "Hasta esa fecha cualquier propietario puede cancelarlo. Descarga la exportación de datos si la necesitas."));
  return { scheduledFor };
});
route("DELETE", "/organizations/:org/deletion", { permission: "security:write", audit: "organization.deletion_cancelled" }, async (ctx) => {
  ownerOnly(ctx);
  await security.cancelOrganizationDeletion(ctx.db, ctx.org);
});

// ── Organización y miembros ──────────────────────────────────────────────
route("GET", "/organizations/:org/summary", { permission: "dashboard:read" }, async (ctx) => {
  const [members, health] = await Promise.all([accounts.listMembers(ctx.db, ctx.org), calculateHealthIndex(ctx.db, ctx.org)]);
  const pending = health.signals.filter((signal) => signal.area === "operations" && signal.direction === "warning").length;
  return { organizationId: ctx.org, metrics: { activeMembers: members.length, pendingApprovals: pending } };
});
route("PATCH", "/organizations/:org", { permission: "organization:write", audit: "organization.update" }, async (ctx) => accounts.updateOrganization(ctx.db, ctx.org, await parseBody(ctx.req, v.organizationUpdateSchema)));
route("GET", "/organizations/:org/members", { permission: "members:read" }, async (ctx) => ({ members: await accounts.listMembers(ctx.db, ctx.org) }));
route("PATCH", "/organizations/:org/members/:id", { permission: "members:write", audit: "member.role" }, async (ctx) => {
  const { role } = await parseBody(ctx.req, v.memberRoleSchema);
  return accounts.changeMemberRole(ctx.db, ctx.user, ctx.org, ctx.params.id, role);
});
route("DELETE", "/organizations/:org/members/:id", { permission: "members:write", audit: "member.remove" }, async (ctx) => { await accounts.removeMember(ctx.db, ctx.user, ctx.org, ctx.params.id); });
route("GET", "/organizations/:org/invitations", { permission: "members:read" }, async (ctx) => ({ invitations: await accounts.listInvitations(ctx.db, ctx.org) }));
route("POST", "/organizations/:org/invitations", { permission: "members:write", audit: "member.invite", status: 201 }, async (ctx) => {
  const body = await parseBody(ctx.req, v.invitationSchema);
  if (!withinLimit(await getUsage(ctx.db, ctx.org), "members")) throw new HttpError(402, "Tu plan alcanzó el límite de miembros");
  const { token, invitation } = await accounts.createInvitation(ctx.db, ctx.user, ctx.org, body);
  const organization = await getOrganization(ctx.db, ctx.org);
  await ctx.deps.mailer.send(actionMail(invitation.email, `${ctx.user.name} te invitó a ${organization?.name ?? "Veltrix"}`,
    `${ctx.user.name} te invitó a unirte a ${organization?.name ?? "su organización"} en Veltrix Suite.`, "Aceptar invitación", link(ctx, "invitacion", token),
    "La invitación vence en 7 días."));
  return invitation;
});
route("DELETE", "/organizations/:org/invitations/:id", { permission: "members:write", audit: "invitation.revoke" }, async (ctx) => { await accounts.revokeInvitation(ctx.db, ctx.org, ctx.params.id); });
route("GET", "/organizations/:org/workspaces", {}, async (ctx) => ({ workspaces: await ctx.db.select().from(workspaces).where(eq(workspaces.organizationId, ctx.org)) }));
route("GET", "/organizations/:org/teams", {}, async (ctx) => ({ teams: await ctx.db.select().from(teams).where(eq(teams.organizationId, ctx.org)) }));

// ── Centro de mando ──────────────────────────────────────────────────────
route("GET", "/organizations/:org/dashboard", { permission: "dashboard:read" }, async (ctx) => {
  const requested = ctx.url.searchParams.get("period") ?? "30d";
  const period: DashboardPeriod = ["7d", "30d", "90d", "ytd"].includes(requested) ? requested as DashboardPeriod : "30d";
  // El panel hace unas 12 consultas: se guarda 15 s por organización y periodo.
  return dashboardCache.get(ctx.org, period, () => getDashboardSummary(ctx.db, ctx.org, period));
});

// ── CRM ──────────────────────────────────────────────────────────────────
route("GET", "/organizations/:org/crm/leads", { permission: "crm:read" }, async (ctx) => {
  const filters = { stage: ctx.url.searchParams.get("stage"), source: ctx.url.searchParams.get("source"), search: ctx.url.searchParams.get("q")?.slice(0, 200) };
  const page = pageParams(ctx.url);
  if (ctx.url.searchParams.get("view") === "kanban") {
    // Tablero: cada columna trae su propia página, así una etapa con miles de leads no tapa a las demás.
    const columns = await Promise.all(crm.leadStages.map(async (stage) => { const result = await crm.pageLeads(ctx.db, ctx.org, { ...filters, stage }, page); return { stage, leads: result.leads, page: result.page }; }));
    return { columns };
  }
  return crm.pageLeads(ctx.db, ctx.org, filters, page);
});
route("POST", "/organizations/:org/crm/leads", { permission: "crm:write", audit: "lead.create", status: 201 }, async (ctx) => {
  const result = await crm.createLead(ctx.db, ctx.org, await parseBody(ctx.req, v.createLeadSchema));
  return { ...result, id: result.lead.id };
});
route("GET", "/organizations/:org/crm/leads/:id", { permission: "crm:read" }, async (ctx) => crm.getLeadWithActivities(ctx.db, ctx.org, ctx.params.id));
route("PATCH", "/organizations/:org/crm/leads/:id", { permission: "crm:write", audit: "lead.update" }, async (ctx) => crm.updateLead(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateLeadSchema)));
route("DELETE", "/organizations/:org/crm/leads/:id", { permission: "crm:write", audit: "lead.delete" }, async (ctx) => { await crm.deleteLead(ctx.db, ctx.org, ctx.params.id); });
route("POST", "/organizations/:org/crm/leads/:id/convert", { permission: "crm:write", audit: "lead.convert", status: 201 }, async (ctx) => crm.convertLead(ctx.db, ctx.org, ctx.params.id));
route("POST", "/organizations/:org/crm/leads/:id/activities", { permission: "crm:write", audit: "lead.activity", status: 201 }, async (ctx) => crm.addActivity(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.activitySchema)));
route("GET", "/organizations/:org/crm/opportunities", { permission: "crm:read" }, async (ctx) => crm.listOpportunities(ctx.db, ctx.org, ctx.url.searchParams.get("stage"), pageParams(ctx.url), searchParam(ctx.url)));
route("PATCH", "/organizations/:org/crm/opportunities/:id", { permission: "crm:write", audit: "opportunity.update" }, async (ctx) => crm.updateOpportunity(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateOpportunitySchema)));
route("DELETE", "/organizations/:org/crm/opportunities/:id", { permission: "crm:write", audit: "opportunity.delete" }, async (ctx) => { await crm.deleteOpportunity(ctx.db, ctx.org, ctx.params.id); });

// ── Proyectos ────────────────────────────────────────────────────────────
route("GET", "/organizations/:org/projects", { permission: "projects:read" }, async (ctx) => projectsModule.listProjects(ctx.db, ctx.org, pageParams(ctx.url), searchParam(ctx.url)));
route("POST", "/organizations/:org/projects", { permission: "projects:write", audit: "project.create", status: 201 }, async (ctx) => projectsModule.createProject(ctx.db, ctx.org, await parseBody(ctx.req, v.createProjectSchema)));
route("POST", "/organizations/:org/projects/from-opportunity", { permission: "projects:write", audit: "project.create", status: 201 }, async (ctx) => {
  const { opportunityId } = await parseBody(ctx.req, v.fromOpportunitySchema);
  const opportunity = await crm.getOpportunity(ctx.db, ctx.org, opportunityId);
  return projectsModule.createProjectFromOpportunity(ctx.db, { id: opportunity.id, organizationId: ctx.org, name: opportunity.name, companyName: (await crm.companyName(ctx.db, opportunity.companyId)) ?? "Cliente", stage: opportunity.stage });
});
route("GET", "/organizations/:org/projects/:id", { permission: "projects:read" }, async (ctx) => projectsModule.getProjectDetail(ctx.db, ctx.org, ctx.params.id));
route("PATCH", "/organizations/:org/projects/:id", { permission: "projects:write", audit: "project.update" }, async (ctx) => projectsModule.updateProject(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateProjectSchema)));
route("DELETE", "/organizations/:org/projects/:id", { permission: "projects:write", audit: "project.delete" }, async (ctx) => { await projectsModule.deleteProject(ctx.db, ctx.org, ctx.params.id); });
route("POST", "/organizations/:org/projects/:id/tasks", { permission: "projects:write", audit: "task.create", status: 201 }, async (ctx) => projectsModule.createTask(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.createTaskSchema)));
route("PATCH", "/organizations/:org/projects/:id/tasks/:taskId", { permission: "projects:write", audit: "task.update" }, async (ctx) => projectsModule.updateTask(ctx.db, ctx.org, ctx.params.id, ctx.params.taskId, await parseBody(ctx.req, v.updateTaskSchema)));
route("DELETE", "/organizations/:org/projects/:id/tasks/:taskId", { permission: "projects:write", audit: "task.delete" }, async (ctx) => { await projectsModule.deleteTask(ctx.db, ctx.org, ctx.params.id, ctx.params.taskId); });

// ── Finanzas ─────────────────────────────────────────────────────────────
route("GET", "/organizations/:org/finance", { permission: "finance:read" }, async (ctx) => {
  return finance.pageFinance(ctx.db, ctx.org, pageParams(ctx.url), searchParam(ctx.url));
});
route("GET", "/organizations/:org/finance/daily", { permission: "finance:read" }, async (ctx) => {
  const from = ctx.url.searchParams.get("from") ?? "";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(from) || Number.isNaN(Date.parse(from))) throw new HttpError(400, "Fecha inicial inválida", { fields: [{ field: "from", message: "Usa el formato AAAA-MM-DD" }] });
  return finance.dailyTotals(ctx.db, ctx.org, from);
});
route("GET", "/organizations/:org/finance/export", { permission: "finance:read" }, async (ctx) => {
  const data = await finance.getFinanceData(ctx.db, ctx.org);
  const csv = finance.toCsv([
    ...data.incomes.map(({ id, description, amount, source, date }) => ({ type: "income", id, description, amount, source, date })),
    ...data.expenses.map(({ id, description, amount, source, date }) => ({ type: "expense", id, description, amount, source, date }))
  ]);
  ctx.res.writeHead(200, { ...corsHeaders, ...securityHeaders, "content-type": "text/csv; charset=utf-8", "content-disposition": "attachment; filename=veltrix-finanzas.csv" });
  ctx.res.end(csv);
  return HANDLED;
});
route("POST", "/organizations/:org/finance/incomes", { permission: "finance:write", audit: "income.create", status: 201 }, async (ctx) => finance.createIncome(ctx.db, ctx.org, await parseBody(ctx.req, v.financeEntrySchema)));
route("POST", "/organizations/:org/finance/expenses", { permission: "finance:write", audit: "expense.create", status: 201 }, async (ctx) => finance.createExpense(ctx.db, ctx.org, await parseBody(ctx.req, v.financeEntrySchema)));
route("PATCH", "/organizations/:org/finance/incomes/:id", { permission: "finance:write", audit: "income.update" }, async (ctx) => finance.updateIncome(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateFinanceEntrySchema)));
route("PATCH", "/organizations/:org/finance/expenses/:id", { permission: "finance:write", audit: "expense.update" }, async (ctx) => finance.updateExpense(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateFinanceEntrySchema)));
route("DELETE", "/organizations/:org/finance/incomes/:id", { permission: "finance:write", audit: "income.delete" }, async (ctx) => { await finance.deleteIncome(ctx.db, ctx.org, ctx.params.id); });
route("DELETE", "/organizations/:org/finance/expenses/:id", { permission: "finance:write", audit: "expense.delete" }, async (ctx) => { await finance.deleteExpense(ctx.db, ctx.org, ctx.params.id); });
route("POST", "/organizations/:org/finance/invoices", { permission: "finance:write", audit: "invoice.create", status: 201 }, async (ctx) => finance.createInvoice(ctx.db, ctx.org, await parseBody(ctx.req, v.createInvoiceSchema)));
route("PATCH", "/organizations/:org/finance/invoices/:id", { permission: "finance:write", audit: "invoice.update" }, async (ctx) => finance.updateInvoice(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateInvoiceSchema)));
route("DELETE", "/organizations/:org/finance/invoices/:id", { permission: "finance:write", audit: "invoice.delete" }, async (ctx) => { await finance.deleteInvoice(ctx.db, ctx.org, ctx.params.id); });

// ── Agentes ──────────────────────────────────────────────────────────────
route("GET", "/organizations/:org/agents", { permission: "agents:read" }, async (ctx) => {
  const model = agentModel();
  return { agents: (await agentsModule.listAgents(ctx.db, ctx.org)).map((agent) => ({ ...agent, effectiveTools: toolsForAgent(agent).map((tool) => tool.name) })), runtime: { mode: model.mode, model: model.model, usage: await agentUsage(ctx.db, ctx.org) }, tools: toolNames.map((name) => ({ name, label: toolCatalog[name].label, write: toolCatalog[name].write })) };
});
route("GET", "/organizations/:org/agents/pending", { permission: "agents:read" }, async (ctx) => ({ runs: await agentsModule.listPendingRuns(ctx.db, ctx.org) }));
route("POST", "/organizations/:org/agents", { permission: "agents:write", audit: "agent.create", status: 201 }, async (ctx) => {
  const body = await parseBody(ctx.req, v.createAgentSchema);
  if (!withinLimit(await getUsage(ctx.db, ctx.org), "agents")) throw new HttpError(402, "Tu plan alcanzó el límite de agentes");
  return agentsModule.createAgent(ctx.db, ctx.org, body);
});
route("GET", "/organizations/:org/agents/:id", { permission: "agents:read" }, async (ctx) => {
  const agent = await agentsModule.getAgent(ctx.db, ctx.org, ctx.params.id);
  return { agent, runs: await agentsModule.listRuns(ctx.db, agent.id) };
});
route("PATCH", "/organizations/:org/agents/:id", { permission: "agents:write", audit: "agent.update" }, async (ctx) => agentsModule.updateAgent(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateAgentSchema)));
route("DELETE", "/organizations/:org/agents/:id", { permission: "agents:write", audit: "agent.delete" }, async (ctx) => { await agentsModule.deleteAgent(ctx.db, ctx.org, ctx.params.id); });
route("GET", "/organizations/:org/agents/:id/runs", { permission: "agents:read" }, async (ctx) => {
  const agent = await agentsModule.getAgent(ctx.db, ctx.org, ctx.params.id);
  return { runs: await agentsModule.listRuns(ctx.db, agent.id) };
});
route("GET", "/organizations/:org/agents/:id/runs/:runId", { permission: "agents:read" }, async (ctx) => {
  const agent = await agentsModule.getAgent(ctx.db, ctx.org, ctx.params.id);
  return agentsModule.getRun(ctx.db, agent.id, ctx.params.runId);
});
/** La ejecución arranca al confirmar la transacción de la ruta; la respuesta espera a que avance. */
const settleAfterCommit = (ctx: Ctx, run: { id: string }) => {
  const root = rootDb(ctx.db);
  return new AfterCommit(run, async () => agentsModule.toPublicRun(await settle(root, run.id)));
};
// La respuesta espera un momento a que la ejecución avance: en modo simulado vuelve ya terminada,
// con Claude vuelve "running" y la interfaz consulta el estado hasta que termine.
route("POST", "/organizations/:org/agents/:id/runs", { permission: "agents:write", audit: "agent.run", status: 201 }, async (ctx) => {
  const agent = await agentsModule.getAgent(ctx.db, ctx.org, ctx.params.id);
  const { input } = await parseBody(ctx.req, v.agentRunSchema);
  const run = await agentsModule.createAgentRun(ctx.db, agent, input);
  return settleAfterCommit(ctx, run);
});
for (const decision of ["approve", "reject"] as const) {
  route("POST", `/organizations/:org/agents/:id/runs/:runId/${decision}`, { permission: "agents:write", audit: `agent.run.${decision}` }, async (ctx) => {
    const agent = await agentsModule.getAgent(ctx.db, ctx.org, ctx.params.id);
    const run = await agentsModule.reviewAgentRun(ctx.db, agent, ctx.params.runId, decision, ctx.user.id);
    return settleAfterCommit(ctx, run);
  });
  route("POST", `/organizations/:org/approvals/:id/${decision}`, { permission: "automation:write", audit: `approval.${decision}` }, async (ctx) => automation.reviewApproval(ctx.db, ctx.org, ctx.params.id, decision, ctx.user.id));
}

// ── Automatizaciones ─────────────────────────────────────────────────────
route("GET", "/organizations/:org/automations", { permission: "automation:read" }, async (ctx) => ({ ...(await automation.listAutomationData(ctx.db, ctx.org)), catalog: { events: automation.eventCatalog, actions: automation.actionCatalog } }));
route("POST", "/organizations/:org/automations", { permission: "automation:write", audit: "automation.create", status: 201 }, async (ctx) => {
  const body = await parseBody(ctx.req, v.createAutomationSchema);
  if (!withinLimit(await getUsage(ctx.db, ctx.org), "automations")) throw new HttpError(402, "Tu plan alcanzó el límite de automatizaciones");
  return automation.createAutomation(ctx.db, ctx.org, body);
});
route("GET", "/organizations/:org/automations/:id", { permission: "automation:read" }, async (ctx) => automation.getAutomationDetail(ctx.db, ctx.org, ctx.params.id));
route("PATCH", "/organizations/:org/automations/:id", { permission: "automation:write", audit: "automation.update" }, async (ctx) => automation.updateAutomation(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateAutomationSchema)));
route("DELETE", "/organizations/:org/automations/:id", { permission: "automation:write", audit: "automation.delete" }, async (ctx) => { await automation.deleteAutomation(ctx.db, ctx.org, ctx.params.id); });
route("POST", "/organizations/:org/automations/:id/run", { permission: "automation:write", audit: "automation.run", status: 201 }, async (ctx) => {
  const item = await automation.getAutomation(ctx.db, ctx.org, ctx.params.id);
  const { payload } = await parseBody(ctx.req, v.automationTriggerSchema);
  return { mode: "run", run: await automation.runAutomation(ctx.db, item, { event: "manual", payload }) };
});
/** Prueba en seco: evalúa las condiciones con datos de ejemplo sin ejecutar nada. */
route("POST", "/organizations/:org/automations/:id/test", { permission: "automation:read" }, async (ctx) => {
  const item = await automation.getAutomation(ctx.db, ctx.org, ctx.params.id);
  const { payload } = await parseBody(ctx.req, v.automationTriggerSchema);
  const conditions = item.conditions.map((condition) => ({ condition, ok: automation.evaluateCondition(condition, payload) }));
  return { mode: "test", matches: conditions.every((entry) => entry.ok), conditions, action: item.action, requiresApproval: item.requiresApproval };
});

// ── Conocimiento y reuniones ─────────────────────────────────────────────
route("GET", "/organizations/:org/knowledge", { permission: "knowledge:read" }, async (ctx) => knowledge.listDocuments(ctx.db, ctx.org, pageParams(ctx.url), searchParam(ctx.url)));
route("GET", "/organizations/:org/knowledge/search", { permission: "knowledge:read" }, async (ctx) => ({ results: await knowledge.searchKnowledge(ctx.db, ctx.org, (ctx.url.searchParams.get("q") ?? "").slice(0, 200)) }));
route("POST", "/organizations/:org/knowledge", { permission: "knowledge:write", audit: "knowledge.create", status: 201 }, async (ctx) => knowledge.createDocument(ctx.db, ctx.org, await parseBody(ctx.req, v.documentSchema)));
route("PATCH", "/organizations/:org/knowledge/:id", { permission: "knowledge:write", audit: "knowledge.update" }, async (ctx) => knowledge.updateDocument(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateDocumentSchema)));
route("DELETE", "/organizations/:org/knowledge/:id", { permission: "knowledge:write", audit: "knowledge.delete" }, async (ctx) => { await knowledge.deleteDocument(ctx.db, ctx.org, ctx.params.id); });
route("GET", "/organizations/:org/meetings", { permission: "knowledge:read" }, async (ctx) => knowledge.listMeetings(ctx.db, ctx.org, pageParams(ctx.url), searchParam(ctx.url)));
route("POST", "/organizations/:org/meetings", { permission: "knowledge:write", audit: "meeting.create", status: 201 }, async (ctx) => knowledge.createMeeting(ctx.db, ctx.org, await parseBody(ctx.req, v.meetingSchema)));
route("PATCH", "/organizations/:org/meetings/:id", { permission: "knowledge:write", audit: "meeting.update" }, async (ctx) => knowledge.updateMeeting(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.updateMeetingSchema)));
route("DELETE", "/organizations/:org/meetings/:id", { permission: "knowledge:write", audit: "meeting.delete" }, async (ctx) => { await knowledge.deleteMeeting(ctx.db, ctx.org, ctx.params.id); });

// ── Reportes e inteligencia ──────────────────────────────────────────────
route("GET", "/organizations/:org/reports", { permission: "reports:read" }, async () => ({ reports: ["conversion", "pipeline", "ventas", "rentabilidad", "utilidad", "caja", "productividad", "agentes", "automatizaciones"], period: "30d", updatedAt: new Date().toISOString() }));
route("GET", "/organizations/:org/health", { permission: "reports:read" }, async (ctx) => calculateHealthIndex(ctx.db, ctx.org));
route("GET", "/organizations/:org/impact", { permission: "reports:read" }, async (ctx) => buildImpactMap({ id: (ctx.url.searchParams.get("id") ?? "organization").slice(0, 80), label: (ctx.url.searchParams.get("label") ?? "Veltrix Suite").slice(0, 120) }));
route("GET", "/organizations/:org/memory", { permission: "reports:read" }, async (ctx) => ({ memories: await listMemories(ctx.db, ctx.org) }));
route("POST", "/organizations/:org/scenarios", { permission: "reports:write" }, async (ctx) => simulateScenario(await parseBody(ctx.req, v.scenarioSchema)));

// ── Integraciones ────────────────────────────────────────────────────────
route("GET", "/organizations/:org/integrations", { permission: "integrations:read" }, async (ctx) => ({ integrations: await integrations.listIntegrations(ctx.db, ctx.org), chatbot: integrations.chatbotContract }));
route("GET", "/organizations/:org/integrations/:id", { permission: "integrations:read" }, async (ctx) => integrations.getIntegration(ctx.db, ctx.org, ctx.params.id));
const configure = async (ctx: Ctx) => integrations.configureIntegration(ctx.db, ctx.org, ctx.params.id, await parseBody(ctx.req, v.integrationUpdateSchema));
route("POST", "/organizations/:org/integrations/:id", { permission: "integrations:write", audit: "integration.configure" }, configure);
route("PATCH", "/organizations/:org/integrations/:id", { permission: "integrations:write", audit: "integration.configure" }, configure);
route("DELETE", "/organizations/:org/integrations/:id", { permission: "integrations:write", audit: "integration.disconnect" }, async (ctx) => integrations.disconnectIntegration(ctx.db, ctx.org, ctx.params.id));

// ── Seguridad ────────────────────────────────────────────────────────────
route("GET", "/organizations/:org/security", { permission: "security:read" }, async (ctx) => {
  const usage = await getUsage(ctx.db, ctx.org);
  const agentList = await agentsModule.listAgents(ctx.db, ctx.org);
  return { onboarding: { organizationCreated: true, firstMemberAdded: (usage?.members ?? 0) > 1, firstAgentConfigured: agentList.some((agent) => agent.status === "active") }, backup: { status: "documented", frequency: "daily", retentionDays: 30 } };
});
route("GET", "/organizations/:org/security/audit", { permission: "security:read" }, async (ctx) => ({ events: await listAudit(ctx.db, ctx.org) }));
route("GET", "/organizations/:org/security/usage", { permission: "security:read" }, async (ctx) => ({ usage: await getUsage(ctx.db, ctx.org) }));
route("GET", "/organizations/:org/security/limits", { permission: "security:read" }, async (ctx) => {
  const usage = await getUsage(ctx.db, ctx.org);
  return { plan: usage?.plan, limits: usage ? { members: withinLimit(usage, "members"), agents: withinLimit(usage, "agents"), automations: withinLimit(usage, "automations"), storageMb: withinLimit(usage, "storageMb") } : null };
});
route("GET", "/organizations/:org/security/export", { permission: "security:read", audit: "organization.export" }, async (ctx) => exportOrganizationData(ctx.db, ctx.org));

// ── Derechos de las personas cuyos datos carga la organización (conocer, exportar, suprimir) ──
// El correo va en el cuerpo, no en la URL, para que no quede en registros de acceso ni en el historial del navegador.
const subjectAudit = (ctx: Ctx, action: string, email: string, extra: Record<string, unknown> = {}) =>
  recordAudit(ctx.db, { organizationId: ctx.org, actorId: ctx.user.id, action, resource: "privacy", metadata: { subject: subjects.subjectFingerprint(email), ip: ctx.ip, ...extra } });
route("POST", "/organizations/:org/privacy/subjects/search", { permission: "security:read" }, async (ctx) => {
  const query = await parseBody(ctx.req, v.subjectQuerySchema);
  await subjectAudit(ctx, "privacy.subject_search", query.email);
  return subjects.findSubject(ctx.db, ctx.org, query);
});
route("POST", "/organizations/:org/privacy/subjects/export", { permission: "security:read" }, async (ctx) => {
  const query = await parseBody(ctx.req, v.subjectQuerySchema);
  await subjectAudit(ctx, "privacy.subject_export", query.email);
  return subjects.exportSubject(ctx.db, ctx.org, query);
});
route("POST", "/organizations/:org/privacy/subjects/erase", { permission: "security:write" }, async (ctx) => {
  const { confirm, ...query } = await parseBody(ctx.req, v.subjectEraseSchema);
  if (!confirm) throw new HttpError(400, "Confirma la eliminación");
  const result = await subjects.eraseSubject(ctx.db, ctx.org, query);
  await subjectAudit(ctx, "privacy.subject_erase", query.email, result.erased);
  invalidateOrganization(ctx.org);
  return result;
});

// ── Plataforma (equipo de Veltrix) ───────────────────────────────────────
route("GET", "/platform/clients", {}, async (ctx) => { assertPlatformAdmin(ctx.user, !!ctx.deps.mfaRequired); return platform.listClients(ctx.db); });
route("PUT", "/platform/clients/:id/modules", {}, async (ctx) => {
  assertPlatformAdmin(ctx.user, !!ctx.deps.mfaRequired);
  return platform.setClientModules(ctx.db, ctx.user, ctx.params.id, await parseBody(ctx.req, v.clientModulesSchema), ctx.ip);
});
