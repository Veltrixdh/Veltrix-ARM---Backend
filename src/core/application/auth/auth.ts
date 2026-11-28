import { createHash, randomBytes, scrypt, scryptSync, timingSafeEqual } from "node:crypto";
import { promisify } from "node:util";
import { and, eq, gt, lt } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { organizations, sessions, users } from "../../../infrastructure/db/schema.js";
import { config } from "../../../config/config.js";
import { enabledModules, type Module } from "../../domain/common/modules.js";

export type Role = "owner" | "admin" | "director" | "finance" | "sales" | "operations" | "reader";
export type Permission = "dashboard:read" | "members:read" | "members:write" | "organization:write" | "crm:read" | "crm:write" | "projects:read" | "projects:write" | "finance:read" | "finance:write" | "agents:read" | "agents:write" | "automation:read" | "automation:write" | "knowledge:read" | "knowledge:write" | "reports:read" | "reports:write" | "integrations:read" | "integrations:write" | "security:read" | "security:write";

const allPermissions: Permission[] = ["dashboard:read", "members:read", "members:write", "organization:write", "crm:read", "crm:write", "projects:read", "projects:write", "finance:read", "finance:write", "agents:read", "agents:write", "automation:read", "automation:write", "knowledge:read", "knowledge:write", "reports:read", "reports:write", "integrations:read", "integrations:write", "security:read", "security:write"];

const rolePermissions: Record<Role, Permission[]> = {
  owner: allPermissions,
  admin: allPermissions,
  director: ["dashboard:read", "members:read", "crm:read", "crm:write", "projects:read", "projects:write", "finance:read", "agents:read", "agents:write", "automation:read", "automation:write", "knowledge:read", "knowledge:write", "reports:read", "reports:write", "integrations:read"],
  finance: ["dashboard:read", "finance:read", "finance:write", "reports:read"],
  sales: ["dashboard:read", "crm:read", "crm:write", "knowledge:read"],
  operations: ["dashboard:read", "projects:read", "projects:write", "agents:read", "knowledge:read"],
  reader: ["dashboard:read"]
};

export const roles = Object.keys(rolePermissions) as Role[];

export type Organization = { id: string; name: string; modules: Module[] };
export type User = {
  id: string; organizationId: string; email: string; name: string; role: Role; passwordHash: string;
  emailVerifiedAt?: string | null; totpEnabledAt?: string | null; failedLogins?: number; lockedUntil?: Date | null;
};

export const SESSION_TTL_MS = 1000 * 60 * 60 * 8;

export function normalizeEmail(email: string) {
  return email.trim().toLowerCase();
}

// scrypt asíncrono: el cálculo (unos 50 ms de CPU, a propósito) corre en el grupo de hilos de Node y no congela
// el resto de solicitudes. Con la versión síncrona, 150 inicios de sesión a la vez bloqueaban toda la API varios segundos.
const scryptAsync = promisify(scrypt) as (password: string, salt: string, keylen: number) => Promise<Buffer>;

export async function hashPassword(password: string): Promise<string> {
  const salt = randomBytes(16).toString("hex");
  return `${salt}:${(await scryptAsync(password, salt, 64)).toString("hex")}`;
}

export async function verifyPassword(password: string, storedHash: string): Promise<boolean> {
  const [salt, key] = storedHash.split(":");
  if (!salt || !key) return false;
  const expected = Buffer.from(key, "hex");
  const actual = await scryptAsync(password, salt, 64);
  return expected.length === actual.length && timingSafeEqual(expected, actual);
}

/** Los tokens se guardan como hash: si alguien lee la base, no puede usar las sesiones. */
export function hashToken(token: string) {
  return createHash("sha256").update(token).digest("hex");
}

export function newToken() {
  return randomBytes(32).toString("base64url");
}

// Hash de relleno para que verificar un correo inexistente tarde lo mismo que uno real.
const dummySalt = randomBytes(16).toString("hex");
const dummyHash = `${dummySalt}:${scryptSync(randomBytes(16).toString("hex"), dummySalt, 64).toString("hex")}`;

export async function findUserByEmail(db: Db, email: string): Promise<User | undefined> {
  const [user] = await db.select().from(users).where(eq(users.email, normalizeEmail(email))).limit(1);
  return user;
}

/** Busca al usuario por correo (sin distinguir mayúsculas) y verifica la contraseña en tiempo constante. */
export async function authenticate(db: Db, email: string, password: string): Promise<User | undefined> {
  const user = await findUserByEmail(db, email);
  const valid = await verifyPassword(password, user?.passwordHash ?? dummyHash);
  return user && valid ? user : undefined;
}

export async function createSession(db: Db, userId: string, origin: { ip?: string; userAgent?: string } = {}, now = Date.now()): Promise<{ token: string; expiresAt: Date }> {
  const token = newToken();
  const expiresAt = new Date(now + SESSION_TTL_MS);
  await db.insert(sessions).values({ tokenHash: hashToken(token), userId, expiresAt, ip: origin.ip ?? null, userAgent: origin.userAgent?.slice(0, 300) ?? null });
  return { token, expiresAt };
}

/**
 * Caché corta de sesiones: evita una consulta a la base de datos en cada solicitud.
 * En esta copia de la API, cerrar sesión, cambiar el rol o quitar a un miembro la invalida al instante;
 * en las demás copias el cambio tarda como máximo SESSION_CACHE_MS en notarse.
 */
export const SESSION_CACHE_MS = 10_000;
const SESSION_CACHE_MAX = 20_000;
const sessionCache = new Map<string, { user: User; until: number }>();
/** Olvida las sesiones en caché de un usuario (cambio de rol, retiro de la organización, nueva contraseña). */
// Con varias copias de la API, cada olvido se avisa a las demás por PostgreSQL (server.ts conecta el canal):
// cerrar una sesión o cambiar la contraseña surte efecto en todas casi al instante, no a los 10 s.
let broadcast: ((payload: string) => void) | undefined;
export function setSessionBroadcast(send: ((payload: string) => void) | undefined) { broadcast = send; }
/** Aplica un olvido que llegó desde otra copia (sin volver a avisarlo). */
export function applySessionBroadcast(payload: string) {
  if (payload === "*") sessionCache.clear();
  else if (payload.startsWith("t:")) sessionCache.delete(payload.slice(2));
  else forgetLocal(payload);
}
const forgetLocal = (userId: string) => { for (const [key, entry] of sessionCache) if (entry.user.id === userId) sessionCache.delete(key); };
export function forgetAllSessions() { sessionCache.clear(); broadcast?.("*"); }
/** Olvida las sesiones en caché de un usuario (cambio de rol, retiro de la organización, nueva contraseña). */
export function forgetUser(userId: string) { forgetLocal(userId); broadcast?.(userId); }

export async function getUserFromSession(db: Db, token: string | undefined, now = Date.now()): Promise<User | undefined> {
  if (!token || token.length > 200) return undefined;
  const key = hashToken(token);
  const cached = sessionCache.get(key);
  if (cached && cached.until > now) return cached.user;
  const [row] = await db.select({ user: users, expiresAt: sessions.expiresAt }).from(sessions).innerJoin(users, eq(users.id, sessions.userId))
    .where(and(eq(sessions.tokenHash, key), gt(sessions.expiresAt, new Date(now)))).limit(1);
  if (!row) { sessionCache.delete(key); return undefined; }
  if (sessionCache.size >= SESSION_CACHE_MAX) sessionCache.clear();
  sessionCache.set(key, { user: row.user, until: Math.min(now + SESSION_CACHE_MS, new Date(row.expiresAt).getTime()) });
  return row.user;
}

export async function deleteSession(db: Db, token: string | undefined) {
  if (!token) return;
  sessionCache.delete(hashToken(token));
  broadcast?.(`t:${hashToken(token)}`);
  await db.delete(sessions).where(eq(sessions.tokenHash, hashToken(token)));
}

export async function deleteUserSessions(db: Db, userId: string) {
  forgetUser(userId);
  await db.delete(sessions).where(eq(sessions.userId, userId));
}

/** Elimina las sesiones vencidas. Se ejecuta periódicamente desde el servidor. */
export async function pruneSessions(db: Db, now = Date.now()) {
  await db.delete(sessions).where(lt(sessions.expiresAt, new Date(now)));
}

export async function getOrganization(db: Db, organizationId: string): Promise<Organization | undefined> {
  const [organization] = await db.select({ id: organizations.id, name: organizations.name, modules: organizations.modules }).from(organizations).where(eq(organizations.id, organizationId)).limit(1);
  return organization && { ...organization, modules: enabledModules(organization.modules) };
}

/** Lista completa de permisos del rol, para que la interfaz oculte lo que el usuario no puede usar. */
export function permissionsFor(user: Pick<User, "role">): Permission[] {
  return [...rolePermissions[user.role]];
}

export function can(user: Pick<User, "role">, permission: Permission): boolean {
  return rolePermissions[user.role].includes(permission);
}

export function sameOrganization(user: Pick<User, "organizationId">, organizationId: string): boolean {
  return user.organizationId === organizationId;
}

/** Administrador de la plataforma (el equipo de Veltrix), según PLATFORM_ADMIN_EMAILS. */
export function isPlatformAdmin(user: Pick<User, "email">) { return config.PLATFORM_ADMIN_EMAILS.includes(normalizeEmail(user.email)); }

export function publicUser(user: User, organization: Organization) {
  return { id: user.id, email: user.email, name: user.name, role: user.role, mfaEnabled: !!user.totpEnabledAt, organization, platformAdmin: isPlatformAdmin(user) };
}
