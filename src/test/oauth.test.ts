import { beforeAll, describe, expect, it } from "vitest";
import { authenticateWithGoogle, getGoogleAuthUrl } from "../core/application/auth/oauth.js";
import { oauthAccounts, users } from "../infrastructure/db/schema.js";
import { eq } from "drizzle-orm";
import { createTestApp, type TestApp } from "./helpers.js";

describe("OAuth de Google (registro e inicio de sesión)", () => {
  let app: TestApp;

  beforeAll(async () => {
    app = await createTestApp({ seed: false });
  });

  it("genera la URL de autorización con el ID de cliente de Google", () => {
    const url = getGoogleAuthUrl("http://localhost:5173/auth/google/callback", "test-state");
    expect(url).toContain("https://accounts.google.com/o/oauth2/v2/auth");
    expect(url).toContain("client_id=");
    expect(url).toContain("redirect_uri=http%3A%2F%2Flocalhost%3A5173%2Fauth%2Fgoogle%2Fcallback");
    expect(url).toContain("state=test-state");
  });

  it("registra un nuevo usuario y organización mediante Google OAuth", async () => {
    const googleProfile = {
      id: "google_sub_12345",
      email: "nuevo.google@empresa.com",
      name: "Usuario Google",
      emailVerified: true
    };

    const result = await authenticateWithGoogle(app.db, googleProfile, { ip: "127.0.0.1", userAgent: "vitest" });
    expect(result.isNew).toBe(true);
    expect(result.user.email).toBe("nuevo.google@empresa.com");
    expect(result.user.name).toBe("Usuario Google");
    expect(result.user.role).toBe("owner");
    expect(result.user.emailVerifiedAt).toBeTruthy();

    // Comprobar que existe la fila en oauth_accounts
    const [oauthRecord] = await app.db.select().from(oauthAccounts)
      .where(eq(oauthAccounts.providerAccountId, "google_sub_12345"));
    expect(oauthRecord).toBeDefined();
    expect(oauthRecord.userId).toBe(result.user.id);
    expect(oauthRecord.provider).toBe("google");
  });

  it("inicia sesión directamente si la cuenta de Google ya está vinculada", async () => {
    const googleProfile = {
      id: "google_sub_12345",
      email: "nuevo.google@empresa.com",
      name: "Usuario Google Actualizado",
      emailVerified: true
    };

    const result = await authenticateWithGoogle(app.db, googleProfile, { ip: "127.0.0.1", userAgent: "vitest" });
    expect(result.isNew).toBe(false);
    expect(result.user.email).toBe("nuevo.google@empresa.com");
  });

  it("vincula la cuenta de Google a un usuario existente por email", async () => {
    // Insertamos usuario previo sin vincular
    const googleProfile = {
      id: "google_sub_existing_user",
      email: "previo@empresa.com",
      name: "Previo Usuario",
      emailVerified: true
    };

    // Primero lo creamos registrándolo
    await app.call("POST", "/auth/register", {
      body: {
        name: "Previo Usuario",
        email: "previo@empresa.com",
        password: "PasswordSeguro123!",
        acceptTerms: true,
        acceptPrivacy: true
      }
    });

    const result = await authenticateWithGoogle(app.db, googleProfile, { ip: "127.0.0.1", userAgent: "vitest" });
    expect(result.isNew).toBe(false);
    expect(result.user.email).toBe("previo@empresa.com");

    const [oauthRecord] = await app.db.select().from(oauthAccounts)
      .where(eq(oauthAccounts.providerAccountId, "google_sub_existing_user"));
    expect(oauthRecord).toBeDefined();
    expect(oauthRecord.userId).toBe(result.user.id);
  });

  it("la ruta GET /auth/google responde con redirección o URL en modo JSON", async () => {
    const resJson = await app.call("GET", "/auth/google?mode=json");
    expect(resJson.status).toBe(200);
    const body = resJson.json();
    expect(body.url).toContain("accounts.google.com");

    const resRedirect = await app.call("GET", "/auth/google");
    expect(resRedirect.status).toBe(302);
    const loc = resRedirect.headers.Location || resRedirect.headers.location;
    expect(loc).toContain("accounts.google.com");
  });
});
