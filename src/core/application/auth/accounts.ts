import { and, desc, eq, gt, isNull, ne, sql } from "drizzle-orm";
import { deleteUserSessions, forgetUser, findUserByEmail, hashPassword, hashToken, newToken, normalizeEmail, type Role, type User } from "./auth.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { invitations, organizations, passwordResets, teamMembers, teams, users, workspaces } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { newId } from "../../domain/common/ids.js";
import { provisionOrganization } from "../platform/provisioning.js";
import { markEmailVerified, recordConsents } from "./account-security.js";

export const INVITATION_TTL_MS = 1000 * 60 * 60 * 24 * 7;
export const RESET_TTL_MS = 1000 * 60 * 30;
export type InvitableRole = Exclude<Role, "owner">;

const isUniqueViolation = (error: unknown) => {
  const value = error as { code?: string; cause?: { code?: string } } | undefined;
  return value?.code === "23505" || value?.cause?.code === "23505";
};

/**
 * Crea organización, propietario (sin verificar), espacio de trabajo y catálogo inicial en una sola transacción.
 * Si el correo ya existe no se revela: quien llama responde igual y avisa por correo al titular.
 */
export async function registerAccount(db: Db, input: { name: string; email: string; password: string }, meta: { ip: string; userAgent: string }) {
  const email = normalizeEmail(input.email);
  const name = input.name.trim();
  const existing = await findUserByEmail(db, email);
  if (existing) return { status: "exists" as const, user: existing };
  try {
    const created = await db.transaction(async (tx) => {
      const organization = { id: newId("org"), name: `${name} · Espacio` };
      const user: User = { id: newId("usr"), organizationId: organization.id, email, name, role: "owner", passwordHash: await hashPassword(input.password) };
      await tx.insert(organizations).values(organization);
      await tx.insert(users).values(user);
      await tx.insert(workspaces).values({ id: newId("wsp"), organizationId: organization.id, name: "Operación principal" });
      await tx.insert(teams).values({ id: newId("team"), organizationId: organization.id, name: "Operaciones" });
      await provisionOrganization(tx as unknown as Db, organization.id, user);
      await recordConsents(tx as unknown as Db, user, meta);
      return { user, organization };
    });
    return { status: "created" as const, ...created };
  } catch (error) {
    // Dos registros simultáneos con el mismo correo: el segundo se trata como "ya existe".
    if (isUniqueViolation(error)) { const user = await findUserByEmail(db, email); if (user) return { status: "exists" as const, user }; }
    throw error;
  }
}

export async function updateOrganization(db: Db, organizationId: string, input: { name: string }) {
  const [organization] = await db.update(organizations).set({ name: input.name }).where(eq(organizations.id, organizationId)).returning({ id: organizations.id, name: organizations.name });
  return organization;
}

// ── Miembros ─────────────────────────────────────────────────────────────
export async function listMembers(db: Db, organizationId: string) {
  return db.select({ id: users.id, organizationId: users.organizationId, email: users.email, name: users.name, role: users.role, createdAt: users.createdAt })
    .from(users).where(eq(users.organizationId, organizationId)).orderBy(users.createdAt);
}

async function countOwners(db: Db, organizationId: string, excludingUserId?: string) {
  const filters = [eq(users.organizationId, organizationId), eq(users.role, "owner")];
  if (excludingUserId) filters.push(ne(users.id, excludingUserId));
  const [row] = await db.select({ count: sql<number>`count(*)::int` }).from(users).where(and(...filters));
  return row?.count ?? 0;
}

async function findMember(db: Db, organizationId: string, userId: string) {
  const [member] = await db.select().from(users).where(and(eq(users.id, userId), eq(users.organizationId, organizationId))).limit(1);
  if (!member) throw new HttpError(404, "Miembro no encontrado");
  return member;
}

/** Solo un propietario puede asignar o quitar el rol de propietario, y siempre debe quedar al menos uno. */
export async function changeMemberRole(db: Db, actor: User, organizationId: string, userId: string, role: Role) {
  const member = await findMember(db, organizationId, userId);
  if ((role === "owner" || member.role === "owner") && actor.role !== "owner") throw new HttpError(403, "Solo un propietario puede cambiar el rol de propietario");
  if (member.role === "owner" && role !== "owner" && await countOwners(db, organizationId, userId) === 0) throw new HttpError(409, "La organización debe conservar al menos un propietario");
  const [updated] = await db.update(users).set({ role }).where(eq(users.id, userId)).returning({ id: users.id, email: users.email, name: users.name, role: users.role });
  forgetUser(userId);
  return updated;
}

export async function removeMember(db: Db, actor: User, organizationId: string, userId: string) {
  if (actor.id === userId) throw new HttpError(409, "No puedes quitarte a ti mismo de la organización");
  const member = await findMember(db, organizationId, userId);
  if (member.role === "owner" && actor.role !== "owner") throw new HttpError(403, "Solo un propietario puede quitar a otro propietario");
  await db.delete(teamMembers).where(and(eq(teamMembers.id, userId), eq(teamMembers.organizationId, organizationId)));
  await db.delete(users).where(eq(users.id, userId));
  forgetUser(userId);
  return member;
}

// ── Invitaciones ─────────────────────────────────────────────────────────
export async function createInvitation(db: Db, actor: User, organizationId: string, input: { email: string; role: InvitableRole }) {
  const email = normalizeEmail(input.email);
  if (await findUserByEmail(db, email)) throw new HttpError(409, "Ese correo ya tiene una cuenta en Veltrix");
  await db.delete(invitations).where(and(eq(invitations.organizationId, organizationId), eq(invitations.email, email), isNull(invitations.acceptedAt)));
  const token = newToken();
  const invitation = { id: newId("inv"), organizationId, email, role: input.role, tokenHash: hashToken(token), invitedBy: actor.id, expiresAt: new Date(Date.now() + INVITATION_TTL_MS) };
  await db.insert(invitations).values(invitation);
  return { token, invitation: { id: invitation.id, email, role: invitation.role, expiresAt: invitation.expiresAt.toISOString() } };
}

export async function listInvitations(db: Db, organizationId: string) {
  return db.select({ id: invitations.id, email: invitations.email, role: invitations.role, expiresAt: invitations.expiresAt, createdAt: invitations.createdAt })
    .from(invitations).where(and(eq(invitations.organizationId, organizationId), isNull(invitations.acceptedAt), gt(invitations.expiresAt, new Date())))
    .orderBy(desc(invitations.createdAt));
}

export async function revokeInvitation(db: Db, organizationId: string, invitationId: string) {
  const deleted = await db.delete(invitations).where(and(eq(invitations.id, invitationId), eq(invitations.organizationId, organizationId))).returning({ id: invitations.id });
  if (!deleted.length) throw new HttpError(404, "Invitación no encontrada");
}

async function pendingInvitation(db: Db, token: string) {
  const [row] = await db.select({ invitation: invitations, organizationName: organizations.name }).from(invitations)
    .innerJoin(organizations, eq(organizations.id, invitations.organizationId))
    .where(and(eq(invitations.tokenHash, hashToken(token)), isNull(invitations.acceptedAt), gt(invitations.expiresAt, new Date()))).limit(1);
  if (!row) throw new HttpError(404, "La invitación no existe o ya venció");
  return row;
}

export async function describeInvitation(db: Db, token: string) {
  const { invitation, organizationName } = await pendingInvitation(db, token);
  return { email: invitation.email, role: invitation.role, organization: { id: invitation.organizationId, name: organizationName } };
}

/** Aceptar la invitación prueba que el correo es de la persona: la cuenta nace verificada. */
export async function acceptInvitation(db: Db, input: { token: string; name: string; password: string }, meta: { ip: string; userAgent: string }) {
  const { invitation, organizationName } = await pendingInvitation(db, input.token);
  try {
    return await db.transaction(async (tx) => {
      const user: User = { id: newId("usr"), organizationId: invitation.organizationId, email: invitation.email, name: input.name.trim(), role: invitation.role, passwordHash: await hashPassword(input.password), emailVerifiedAt: new Date().toISOString() };
      await tx.insert(users).values(user);
      await recordConsents(tx as unknown as Db, user, meta);
      await tx.insert(teamMembers).values({ id: user.id, organizationId: user.organizationId, name: user.name, role: user.role, team: "Operaciones" });
      await tx.update(invitations).set({ acceptedAt: new Date().toISOString() }).where(eq(invitations.id, invitation.id));
      return { user, organization: { id: invitation.organizationId, name: organizationName } };
    });
  } catch (error) {
    if (isUniqueViolation(error)) throw new HttpError(409, "Ese correo ya tiene una cuenta en Veltrix");
    throw error;
  }
}

// ── Recuperación de contraseña ───────────────────────────────────────────
/** Devuelve el token solo si la cuenta existe; quien llama nunca revela ese dato al cliente. */
export async function requestPasswordReset(db: Db, email: string) {
  const user = await findUserByEmail(db, email);
  if (!user) return undefined;
  await db.delete(passwordResets).where(eq(passwordResets.userId, user.id));
  const token = newToken();
  await db.insert(passwordResets).values({ tokenHash: hashToken(token), userId: user.id, expiresAt: new Date(Date.now() + RESET_TTL_MS) });
  return { token, user };
}

/** Cambia la contraseña con un token de un solo uso y cierra todas las sesiones abiertas. */
export async function confirmPasswordReset(db: Db, token: string, password: string) {
  const passwordHash = await hashPassword(password);
  // Se marca como usado en una sola operación: si llegan dos solicitudes con el mismo enlace, solo una pasa.
  const [reset] = await db.update(passwordResets).set({ usedAt: new Date().toISOString() })
    .where(and(eq(passwordResets.tokenHash, hashToken(token)), isNull(passwordResets.usedAt), gt(passwordResets.expiresAt, new Date()))).returning();
  if (!reset) throw new HttpError(400, "El enlace no es válido o ya venció. Solicita uno nuevo.");
  await db.update(users).set({ passwordHash }).where(eq(users.id, reset.userId));
  // Los demás enlaces pendientes de esa persona dejan de servir.
  await db.update(passwordResets).set({ usedAt: new Date().toISOString() }).where(and(eq(passwordResets.userId, reset.userId), isNull(passwordResets.usedAt)));
  await deleteUserSessions(db, reset.userId);
  // El enlace llegó a su correo: si la cuenta no estaba verificada, ahora lo está. También se levanta el bloqueo por intentos.
  await markEmailVerified(db, reset.userId);
  await db.update(users).set({ failedLogins: 0, lockedUntil: null }).where(eq(users.id, reset.userId));
  const [user] = await db.select().from(users).where(eq(users.id, reset.userId)).limit(1);
  return user!;
}
