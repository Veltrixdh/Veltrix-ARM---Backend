import { and, eq, gt, isNull, lt, or, sql } from "drizzle-orm";
import { deleteUserSessions, forgetAllSessions, forgetUser, findUserByEmail, hashToken, newToken, verifyPassword, type User } from "./auth.js";
import { config } from "../../../config/config.js";
import { decrypt, encrypt, needsReencrypt, hashBackupCode, matchTotp, newBackupCode, newTotpSecret, otpauthUrl } from "../../../infrastructure/security/crypto-box.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { consents, emailVerifications, mfaBackupCodes, mfaChallenges, organizations, teamMembers, users } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { newId } from "../../domain/common/ids.js";
import { LEGAL_VERSION } from "../legal/legal.js";

const loadUser = async (db: Db, userId: string) => {
  const [user] = await db.select().from(users).where(eq(users.id, userId)).limit(1);
  if (!user) throw new HttpError(404, "Usuario no encontrado");
  return user;
};

// ── Verificación de correo ───────────────────────────────────────────────
export const VERIFY_TTL_MS = 1000 * 60 * 60 * 24;

/** Crea un enlace de verificación nuevo (los anteriores dejan de servir). */
export async function issueEmailVerification(db: Db, userId: string) {
  await db.delete(emailVerifications).where(eq(emailVerifications.userId, userId));
  const token = newToken();
  await db.insert(emailVerifications).values({ tokenHash: hashToken(token), userId, expiresAt: new Date(Date.now() + VERIFY_TTL_MS) });
  return token;
}

/** Marca el correo como verificado con un token de un solo uso. */
export async function confirmEmailVerification(db: Db, token: string) {
  const [row] = await db.update(emailVerifications).set({ usedAt: new Date().toISOString() })
    .where(and(eq(emailVerifications.tokenHash, hashToken(token)), isNull(emailVerifications.usedAt), gt(emailVerifications.expiresAt, new Date()))).returning();
  if (!row) throw new HttpError(400, "El enlace no es válido o ya venció. Pide uno nuevo desde la pantalla de inicio de sesión.");
  await markEmailVerified(db, row.userId);
  return loadUser(db, row.userId) as Promise<User>;
}

/** Abrir un enlace enviado al correo (invitación, recuperación) también prueba que el correo es de la persona. */
export async function markEmailVerified(db: Db, userId: string) {
  await db.update(users).set({ emailVerifiedAt: new Date().toISOString() }).where(and(eq(users.id, userId), isNull(users.emailVerifiedAt)));
  forgetUser(userId);
}

// ── Bloqueo por cuenta ───────────────────────────────────────────────────
/** A partir de este número de fallos seguidos, la cuenta se bloquea (15 min, luego 30, 60… hasta 24 h). */
export const LOCK_THRESHOLD = 10;
const lockMs = (failures: number) => Math.min(15 * 60_000 * 2 ** (failures - LOCK_THRESHOLD), 24 * 60 * 60_000);

export function lockedFor(user: Pick<User, "lockedUntil">, now = Date.now()) {
  const until = user.lockedUntil ? new Date(user.lockedUntil).getTime() : 0;
  return until > now ? Math.ceil((until - now) / 1000) : 0;
}

/** Cuenta un fallo de contraseña. Devuelve `justLocked` la primera vez que se alcanza el umbral, para avisar al titular. */
export async function recordFailedLogin(db: Db, userId: string) {
  const [row] = await db.update(users).set({ failedLogins: sql`${users.failedLogins} + 1` }).where(eq(users.id, userId)).returning({ failedLogins: users.failedLogins });
  const failures = row?.failedLogins ?? 0;
  if (failures < LOCK_THRESHOLD) return { failures, justLocked: false };
  await db.update(users).set({ lockedUntil: new Date(Date.now() + lockMs(failures)) }).where(eq(users.id, userId));
  forgetUser(userId);
  return { failures, justLocked: failures === LOCK_THRESHOLD };
}

export async function clearFailedLogins(db: Db, user: User) {
  if (!user.failedLogins && !user.lockedUntil) return;
  await db.update(users).set({ failedLogins: 0, lockedUntil: null }).where(eq(users.id, user.id));
}

// ── Doble factor (TOTP) ──────────────────────────────────────────────────
export const MFA_CHALLENGE_TTL_MS = 5 * 60_000;
const MFA_MAX_ATTEMPTS = 5;
const BACKUP_CODES = 10;

export const mfaRequiredFor = (user: Pick<User, "role">) => user.role === "owner" || user.role === "admin";

/** Genera un secreto nuevo (todavía sin activar) y devuelve lo que la app de autenticación necesita. */
export async function startMfaSetup(db: Db, user: User) {
  const current = await loadUser(db, user.id);
  if (current.totpEnabledAt) throw new HttpError(409, "El doble factor ya está activo");
  const secret = newTotpSecret();
  await db.update(users).set({ totpSecret: encrypt(secret) }).where(eq(users.id, user.id));
  return { secret, otpauthUrl: otpauthUrl(secret, user.email) };
}

async function replaceBackupCodes(db: Db, userId: string) {
  const codes = Array.from({ length: BACKUP_CODES }, newBackupCode);
  await db.delete(mfaBackupCodes).where(eq(mfaBackupCodes.userId, userId));
  await db.insert(mfaBackupCodes).values(codes.map((code) => ({ id: newId("bkp"), userId, codeHash: hashBackupCode(code) })));
  return codes;
}

/** Activa el doble factor si el código coincide con el secreto pendiente. Devuelve los códigos de respaldo (solo esta vez). */
export async function enableMfa(db: Db, user: User, code: string) {
  const current = await loadUser(db, user.id);
  if (current.totpEnabledAt) throw new HttpError(409, "El doble factor ya está activo");
  if (!current.totpSecret) throw new HttpError(400, "Primero genera la clave del autenticador");
  const step = matchTotp(decrypt(current.totpSecret), code.trim());
  if (step === undefined) throw new HttpError(400, "El código no coincide. Revisa la hora del teléfono e intenta con el código nuevo.");
  await db.update(users).set({ totpEnabledAt: new Date().toISOString(), totpLastStep: step }).where(eq(users.id, user.id));
  forgetUser(user.id);
  return replaceBackupCodes(db, user.id);
}

/** Comprueba un código del autenticador (sin reutilizar uno ya aceptado) o un código de respaldo (se gasta). */
export async function checkSecondFactor(db: Db, userId: string, code: string): Promise<"totp" | "backup" | undefined> {
  const current = await loadUser(db, userId);
  if (!current.totpEnabledAt || !current.totpSecret) return undefined;
  const secret = decrypt(current.totpSecret);
  const step = matchTotp(secret, code.trim());
  if (step !== undefined) {
    // Tras rotar DATA_ENCRYPTION_KEY, cada ingreso vuelve a cifrar el secreto con la clave nueva.
    if (needsReencrypt(current.totpSecret)) await db.update(users).set({ totpSecret: encrypt(secret) }).where(eq(users.id, userId));
    // Solo pasa si el intervalo es posterior al último aceptado: el mismo código no sirve dos veces.
    const [updated] = await db.update(users).set({ totpLastStep: step })
      .where(and(eq(users.id, userId), or(isNull(users.totpLastStep), lt(users.totpLastStep, step)))).returning({ id: users.id });
    return updated ? "totp" : undefined;
  }
  const [backup] = await db.update(mfaBackupCodes).set({ usedAt: new Date().toISOString() })
    .where(and(eq(mfaBackupCodes.userId, userId), eq(mfaBackupCodes.codeHash, hashBackupCode(code)), isNull(mfaBackupCodes.usedAt))).returning({ id: mfaBackupCodes.id });
  return backup ? "backup" : undefined;
}

export async function regenerateBackupCodes(db: Db, user: User, code: string) {
  if (!(await checkSecondFactor(db, user.id, code))) throw new HttpError(400, "Código incorrecto");
  return replaceBackupCodes(db, user.id);
}

export async function disableMfa(db: Db, user: User, password: string, code: string) {
  const current = await loadUser(db, user.id);
  if (!(await verifyPassword(password, current.passwordHash))) throw new HttpError(400, "Contraseña incorrecta");
  if (!(await checkSecondFactor(db, user.id, code))) throw new HttpError(400, "Código incorrecto");
  await db.update(users).set({ totpSecret: null, totpEnabledAt: null, totpLastStep: null }).where(eq(users.id, user.id));
  await db.delete(mfaBackupCodes).where(eq(mfaBackupCodes.userId, user.id));
  forgetUser(user.id);
}

export async function remainingBackupCodes(db: Db, userId: string) {
  const [row] = await db.select({ count: sql<number>`count(*)::int` }).from(mfaBackupCodes).where(and(eq(mfaBackupCodes.userId, userId), isNull(mfaBackupCodes.usedAt)));
  return row?.count ?? 0;
}

/** Primer paso superado (contraseña correcta): se entrega un reto de 5 minutos en lugar de la sesión. */
export async function createMfaChallenge(db: Db, userId: string) {
  await db.delete(mfaChallenges).where(and(eq(mfaChallenges.userId, userId), lt(mfaChallenges.expiresAt, new Date())));
  const token = newToken();
  await db.insert(mfaChallenges).values({ tokenHash: hashToken(token), userId, expiresAt: new Date(Date.now() + MFA_CHALLENGE_TTL_MS) });
  return token;
}

/** Segundo paso. Cinco códigos incorrectos invalidan el reto y hay que volver a poner la contraseña. */
export async function completeMfaChallenge(db: Db, token: string, code: string) {
  const key = hashToken(token);
  const [challenge] = await db.update(mfaChallenges).set({ attempts: sql`${mfaChallenges.attempts} + 1` })
    .where(and(eq(mfaChallenges.tokenHash, key), gt(mfaChallenges.expiresAt, new Date()))).returning();
  if (!challenge || challenge.attempts > MFA_MAX_ATTEMPTS) {
    await db.delete(mfaChallenges).where(eq(mfaChallenges.tokenHash, key));
    throw new HttpError(401, "La verificación venció. Inicia sesión de nuevo.");
  }
  const method = await checkSecondFactor(db, challenge.userId, code);
  if (!method) throw new HttpError(401, "Código incorrecto");
  await db.delete(mfaChallenges).where(eq(mfaChallenges.tokenHash, key));
  return { user: await loadUser(db, challenge.userId) as User, method };
}

// ── Autorización de datos y términos ─────────────────────────────────────
export async function recordConsents(db: Db, user: Pick<User, "id" | "organizationId" | "email">, meta: { ip: string; userAgent: string }) {
  await db.insert(consents).values((["terms", "privacy"] as const).map((document) => ({
    id: newId("consent"), userId: user.id, organizationId: user.organizationId, email: user.email, document, version: LEGAL_VERSION, ip: meta.ip, userAgent: meta.userAgent.slice(0, 300)
  })));
}

// ── Eliminación de cuenta y de organización ──────────────────────────────
async function assertPassword(db: Db, userId: string, password: string) {
  const current = await loadUser(db, userId);
  if (!(await verifyPassword(password, current.passwordHash))) throw new HttpError(400, "Contraseña incorrecta");
  return current;
}

/** Una persona borra su propia cuenta. El último propietario debe eliminar la organización o nombrar a otro propietario. */
export async function deleteOwnAccount(db: Db, user: User, password: string) {
  await assertPassword(db, user.id, password);
  if (user.role === "owner") {
    const [row] = await db.select({ count: sql<number>`count(*)::int` }).from(users).where(and(eq(users.organizationId, user.organizationId), eq(users.role, "owner")));
    if ((row?.count ?? 0) <= 1) throw new HttpError(409, "Eres el único propietario. Nombra a otro propietario o elimina la organización completa.");
  }
  await deleteUserSessions(db, user.id);
  await db.delete(teamMembers).where(and(eq(teamMembers.id, user.id), eq(teamMembers.organizationId, user.organizationId)));
  await db.delete(users).where(eq(users.id, user.id));
}

export async function scheduleOrganizationDeletion(db: Db, user: User, password: string) {
  await assertPassword(db, user.id, password);
  const when = new Date(Date.now() + config.ORG_DELETION_GRACE_DAYS * 86_400_000).toISOString();
  await db.update(organizations).set({ deletionScheduledFor: when }).where(eq(organizations.id, user.organizationId));
  return when;
}

export async function cancelOrganizationDeletion(db: Db, organizationId: string) {
  await db.update(organizations).set({ deletionScheduledFor: null }).where(eq(organizations.id, organizationId));
}

export async function organizationDeletionDate(db: Db, organizationId: string) {
  const [row] = await db.select({ when: organizations.deletionScheduledFor }).from(organizations).where(eq(organizations.id, organizationId)).limit(1);
  return row?.when ?? null;
}

/**
 * Limpieza (desde el mantenimiento por hora): borra en cascada las organizaciones cuyo plazo de gracia terminó,
 * las cuentas que nunca confirmaron su correo y los retos y enlaces vencidos.
 */
export async function purgeAccounts(db: Db, now = Date.now()) {
  const due = await db.delete(organizations).where(lt(organizations.deletionScheduledFor, new Date(now).toISOString())).returning({ id: organizations.id });
  const cutoff = new Date(now - config.UNVERIFIED_ACCOUNT_DAYS * 86_400_000).toISOString();
  const abandoned = await db.delete(organizations).where(sql`${organizations.id} in (
    select ${users.organizationId} from ${users} group by ${users.organizationId}
    having bool_and(${users.emailVerifiedAt} is null) and max(${users.createdAt}) < ${cutoff})`).returning({ id: organizations.id });
  if (due.length || abandoned.length) forgetAllSessions();
  await db.delete(mfaChallenges).where(lt(mfaChallenges.expiresAt, new Date(now)));
  await db.delete(emailVerifications).where(lt(emailVerifications.expiresAt, new Date(now - VERIFY_TTL_MS)));
  return { deletedOrganizations: due.length, abandonedSignups: abandoned.length };
}

export { findUserByEmail };
