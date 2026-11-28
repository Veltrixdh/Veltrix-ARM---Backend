// Crea la cuenta de dueño (owner) de una organización nueva sin poner una contraseña en ningún lado:
// imprime un enlace de un solo uso para que la persona elija la suya. Después pide activar el doble factor.
// Uso: node dist/create-owner.js <correo> "<Nombre>" "<Nombre de la organización>"
import { randomBytes } from "node:crypto";
import { eq } from "drizzle-orm";
import { registerAccount, requestPasswordReset } from "../../core/application/auth/accounts.js";
import { markEmailVerified } from "../../core/application/auth/account-security.js";
import { config } from "../../config/config.js";
import { connectDatabase } from "../../infrastructure/db/client.js";
import { organizations } from "../../infrastructure/db/schema.js";

const [email, name = "Administrador", orgName] = process.argv.slice(2);
if (!email || !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) { console.error("Uso: node dist/create-owner.js <correo> \"<Nombre>\" \"<Organización>\""); process.exit(1); }
const database = await connectDatabase(config.DATABASE_URL, { poolMax: 2, prepare: config.DB_PREPARE, ssl: config.DB_SSL, sslCa: config.DB_SSL_CA });
try {
  const result = await registerAccount(database.db, { name, email, password: randomBytes(32).toString("base64url") }, { ip: "consola", userAgent: "create-owner" });
  if (result.status === "exists") console.log("Ya existía una cuenta con ese correo: solo se genera un enlace nuevo para poner la contraseña.");
  else if (orgName) await database.db.update(organizations).set({ name: orgName }).where(eq(organizations.id, result.organization.id));
  await markEmailVerified(database.db, result.user.id);
  const reset = await requestPasswordReset(database.db, email);
  console.log(`Cuenta de dueño lista para ${result.user.email}.`);
  console.log(`Enlace para elegir la contraseña (un solo uso, vence pronto):\n${config.APP_URL.replace(/\/$/, "")}/#/restablecer?token=${encodeURIComponent(reset!.token)}`);
} finally { await database.close(); }
