import { and, eq } from "drizzle-orm";
import { randomBytes } from "node:crypto";
import { config } from "../../../config/config.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { oauthAccounts, organizations, teams, users, workspaces } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { newId } from "../../domain/common/ids.js";
import { provisionOrganization } from "../platform/provisioning.js";
import { recordConsents } from "./account-security.js";
import { findUserByEmail, normalizeEmail, type User } from "./auth.js";

export type GoogleProfile = {
  id: string;
  email: string;
  name: string;
  picture?: string;
  emailVerified: boolean;
};

/** Genera la URL de autorización de Google OAuth 2.0 */
export function getGoogleAuthUrl(redirectUri: string, state = ""): string {
  const params = new URLSearchParams({
    client_id: config.GOOGLE_CLIENT_ID,
    redirect_uri: redirectUri,
    response_type: "code",
    scope: "openid email profile",
    access_type: "offline",
    prompt: "select_account",
    ...(state ? { state } : {})
  });
  return `https://accounts.google.com/o/oauth2/v2/auth?${params.toString()}`;
}

/** Intercambia el código de autorización por tokens de Google */
export async function exchangeGoogleCode(code: string, redirectUri: string) {
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      code,
      client_id: config.GOOGLE_CLIENT_ID,
      client_secret: config.GOOGLE_CLIENT_SECRET,
      redirect_uri: redirectUri,
      grant_type: "authorization_code"
    })
  });

  if (!response.ok) {
    const errorBody = await response.text();
    throw new HttpError(400, "Error al autenticar con Google: el código es inválido o ha expirado.", { details: errorBody });
  }

  return response.json() as Promise<{ access_token: string; id_token?: string; token_type: string; expires_in: number }>;
}

/** Obtiene el perfil del usuario autenticado en Google */
export async function fetchGoogleUserInfo(accessToken: string): Promise<GoogleProfile> {
  const response = await fetch("https://www.googleapis.com/oauth2/v3/userinfo", {
    headers: { Authorization: `Bearer ${accessToken}` }
  });

  if (!response.ok) {
    throw new HttpError(400, "No se pudo obtener la información de perfil desde Google");
  }

  const data = await response.json() as { sub: string; email: string; name?: string; picture?: string; email_verified?: boolean };
  return {
    id: data.sub,
    email: normalizeEmail(data.email),
    name: (data.name || data.email.split("@")[0]).trim(),
    picture: data.picture,
    emailVerified: Boolean(data.email_verified)
  };
}

/**
 * Autentica o registra un usuario a partir de su perfil de Google:
 * 1. Si la cuenta OAuth ya existe, inicia sesión directamente.
 * 2. Si existe un usuario con ese correo, enlaza la cuenta de Google y confirma el email.
 * 3. Si no existe, registra una nueva organización, usuario propietario y aprovisionamiento inicial.
 */
export async function authenticateWithGoogle(db: Db, googleProfile: GoogleProfile, meta: { ip: string; userAgent: string }) {
  // 1. Buscar en oauth_accounts
  const [existingOAuth] = await db.select().from(oauthAccounts)
    .where(and(eq(oauthAccounts.provider, "google"), eq(oauthAccounts.providerAccountId, googleProfile.id)));

  if (existingOAuth) {
    const [existingUser] = await db.select().from(users).where(eq(users.id, existingOAuth.userId));
    if (existingUser) {
      if (!existingUser.emailVerifiedAt) {
        await db.update(users).set({ emailVerifiedAt: new Date().toISOString() }).where(eq(users.id, existingUser.id));
        existingUser.emailVerifiedAt = new Date().toISOString();
      }
      return { user: existingUser as User, isNew: false };
    }
  }

  // 2. Buscar si ya existe el correo en users
  const existingUser = await findUserByEmail(db, googleProfile.email);
  if (existingUser) {
    await db.transaction(async (tx) => {
      await tx.insert(oauthAccounts).values({
        id: newId("oacc"),
        userId: existingUser.id,
        provider: "google",
        providerAccountId: googleProfile.id,
        email: googleProfile.email
      }).onConflictDoNothing();

      if (!existingUser.emailVerifiedAt) {
        await tx.update(users).set({ emailVerifiedAt: new Date().toISOString() }).where(eq(users.id, existingUser.id));
        existingUser.emailVerifiedAt = new Date().toISOString();
      }
    });
    return { user: existingUser, isNew: false };
  }

  // 3. Crear nueva cuenta (registro completo)
  const result = await db.transaction(async (tx) => {
    const organization = { id: newId("org"), name: `${googleProfile.name} · Espacio` };
    const user: User = {
      id: newId("usr"),
      organizationId: organization.id,
      email: googleProfile.email,
      name: googleProfile.name,
      role: "owner",
      passwordHash: `oauth:google:${randomBytes(16).toString("hex")}`,
      emailVerifiedAt: new Date().toISOString()
    };

    await tx.insert(organizations).values(organization);
    await tx.insert(users).values(user);
    await tx.insert(workspaces).values({ id: newId("wsp"), organizationId: organization.id, name: "Operación principal" });
    await tx.insert(teams).values({ id: newId("team"), organizationId: organization.id, name: "Operaciones" });
    await tx.insert(oauthAccounts).values({
      id: newId("oacc"),
      userId: user.id,
      provider: "google",
      providerAccountId: googleProfile.id,
      email: googleProfile.email
    });

    await provisionOrganization(tx as unknown as Db, organization.id, user);
    await recordConsents(tx as unknown as Db, user, meta);

    return { user, organization };
  });

  return { user: result.user, isNew: true };
}
