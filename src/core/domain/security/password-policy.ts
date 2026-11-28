import { createHash } from "node:crypto";
import { config } from "../../../config/config.js";
import { HttpError } from "../../../presentation/http/http.js";
import { log } from "../../../infrastructure/monitoring/monitoring.js";

export type BreachChecker = (password: string) => Promise<boolean>;

/**
 * Consulta Have I Been Pwned con k-anonimato: solo salen los 5 primeros caracteres del SHA-1,
 * nunca la contraseña ni su hash completo. Si el servicio no responde en 2 s, se deja pasar (no bloquea registros).
 */
export const pwnedPasswordsChecker: BreachChecker = async (password) => {
  const hash = createHash("sha1").update(password).digest("hex").toUpperCase();
  const prefix = hash.slice(0, 5), suffix = hash.slice(5);
  try {
    const response = await fetch(`https://api.pwnedpasswords.com/range/${prefix}`, { headers: { "add-padding": "true", "user-agent": "veltrix-suite" }, signal: AbortSignal.timeout(2000) });
    if (!response.ok) throw new Error(`respondió ${response.status}`);
    const body = await response.text();
    return body.split("\n").some((line) => { const [candidate, count] = line.trim().split(":"); return candidate === suffix && Number(count) > 0; });
  } catch (error) {
    log("warn", "no se pudo consultar contraseñas filtradas; se acepta la contraseña", { error: error instanceof Error ? error.message : String(error) });
    return false;
  }
};

export const defaultBreachChecker: BreachChecker | undefined = config.passwordBreachCheck ? pwnedPasswordsChecker : undefined;

export async function assertPasswordNotBreached(checker: BreachChecker | undefined, password: string) {
  if (checker && await checker(password)) {
    throw new HttpError(400, "Esta contraseña apareció en filtraciones de datos conocidas. Elige otra.", { fields: [{ field: "password", message: "Contraseña filtrada en otros sitios" }] });
  }
}
