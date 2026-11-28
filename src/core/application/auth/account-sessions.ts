import { and, desc, eq, gt, like, ne } from "drizzle-orm";
import { forgetUser, hashPassword, hashToken, verifyPassword, type User } from "./auth.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { sessions, users } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";

// El id público de una sesión es el comienzo del hash de su token: identifica la fila sin revelar el token.
const PUBLIC_ID_LENGTH = 16;
const publicId = (tokenHash: string) => tokenHash.slice(0, PUBLIC_ID_LENGTH);

/** Sesiones abiertas de la persona, la más reciente primero, marcando la actual. */
export async function listSessions(db: Db, userId: string, currentToken: string | undefined, now = Date.now()) {
  const current = currentToken ? hashToken(currentToken) : "";
  const rows = await db.select().from(sessions).where(and(eq(sessions.userId, userId), gt(sessions.expiresAt, new Date(now)))).orderBy(desc(sessions.createdAt)).limit(50);
  return rows.map((row) => ({ id: publicId(row.tokenHash), ip: row.ip, userAgent: row.userAgent, createdAt: row.createdAt, expiresAt: row.expiresAt.toISOString(), current: row.tokenHash === current }));
}

/** Cierra una sesión propia por su id público. La actual se cierra con /auth/logout. */
export async function revokeSession(db: Db, userId: string, id: string, currentToken: string | undefined) {
  if (!/^[A-Za-z0-9_-]{16}$/.test(id)) throw new HttpError(404, "Sesión no encontrada");
  if (currentToken && publicId(hashToken(currentToken)) === id) throw new HttpError(409, "Para cerrar esta sesión usa «Cerrar sesión».");
  const removed = await db.delete(sessions).where(and(eq(sessions.userId, userId), like(sessions.tokenHash, `${id}%`))).returning({ tokenHash: sessions.tokenHash });
  if (!removed.length) throw new HttpError(404, "Sesión no encontrada");
  forgetUser(userId);
}

/** Cierra todas las sesiones de la persona menos la actual. Devuelve cuántas cerró. */
export async function revokeOtherSessions(db: Db, userId: string, currentToken: string | undefined) {
  const keep = currentToken ? hashToken(currentToken) : "";
  const removed = await db.delete(sessions).where(and(eq(sessions.userId, userId), ne(sessions.tokenHash, keep))).returning({ tokenHash: sessions.tokenHash });
  forgetUser(userId);
  return removed.length;
}

/** Cambia la contraseña conociendo la actual y cierra las demás sesiones (por si alguien más la conocía). */
export async function changePassword(db: Db, user: User, currentPassword: string, newPassword: string, currentToken: string | undefined) {
  if (!(await verifyPassword(currentPassword, user.passwordHash))) throw new HttpError(403, "La contraseña actual no es correcta");
  if (currentPassword === newPassword) throw new HttpError(400, "La nueva contraseña debe ser distinta de la actual");
  await db.update(users).set({ passwordHash: await hashPassword(newPassword) }).where(eq(users.id, user.id));
  return revokeOtherSessions(db, user.id, currentToken);
}

/** Red de la que viene una IP (los primeros 3 bloques en IPv4, los primeros 4 en IPv6): un equipo que cambia de IP dentro de la misma red no es "nuevo". */
export const networkOf = (ip: string) => ip.includes(":") ? ip.split(":").slice(0, 4).join(":") : ip.split(".").slice(0, 3).join(".");

/**
 * true si la persona ya había entrado antes y ninguna de sus sesiones vigentes viene del mismo navegador y la misma red.
 * La primera sesión de una cuenta no cuenta como "nueva": no hay con qué comparar.
 */
export async function isUnfamiliarDevice(db: Db, userId: string, origin: { ip: string; userAgent: string }) {
  const known = await db.select({ ip: sessions.ip, userAgent: sessions.userAgent }).from(sessions).where(eq(sessions.userId, userId)).limit(50);
  if (!known.length) return false;
  const network = networkOf(origin.ip), agent = origin.userAgent.slice(0, 300);
  return !known.some((session) => session.userAgent === agent && session.ip !== null && networkOf(session.ip) === network);
}

/** Descripción corta del navegador y sistema para los correos y la lista de sesiones del lado del servidor. */
export function describeDevice(userAgent: string) {
  const browser = /Edg\//.test(userAgent) ? "Edge" : /OPR\//.test(userAgent) ? "Opera" : /Firefox\//.test(userAgent) ? "Firefox" : /Chrome\//.test(userAgent) ? "Chrome" : /Safari\//.test(userAgent) ? "Safari" : "Navegador desconocido";
  const system = /Windows/.test(userAgent) ? "Windows" : /iPhone|iPad/.test(userAgent) ? "iOS" : /Mac OS X/.test(userAgent) ? "macOS" : /Android/.test(userAgent) ? "Android" : /Linux/.test(userAgent) ? "Linux" : "";
  return system ? `${browser} en ${system}` : browser;
}
