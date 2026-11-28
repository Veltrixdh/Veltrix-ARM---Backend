import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { config } from "../../config/config.js";

// ── Cifrado de datos guardados (AES-256-GCM) ─────────────────────────────
// Formato: v1.<id de clave>.<iv>.<tag>.<texto cifrado>, todo en base64url. El id permite rotar la clave
// sin perder lo cifrado con la anterior (DATA_ENCRYPTION_KEY_PREVIOUS).
type Key = { id: string; bytes: Buffer };
const keyFrom = (base64: string): Key => { const bytes = Buffer.from(base64, "base64"); return { id: createHash("sha256").update(bytes).digest("base64url").slice(0, 8), bytes }; };
// En desarrollo y pruebas, sin clave configurada, se usa una fija (en producción la configuración la exige).
const current = keyFrom(config.DATA_ENCRYPTION_KEY ?? createHash("sha256").update("veltrix-solo-desarrollo").digest("base64"));
const keys = [current, ...(config.DATA_ENCRYPTION_KEY_PREVIOUS ? [keyFrom(config.DATA_ENCRYPTION_KEY_PREVIOUS)] : [])];

export function encrypt(plain: string): string {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", current.bytes, iv);
  const data = Buffer.concat([cipher.update(plain, "utf8"), cipher.final()]);
  return ["v1", current.id, iv.toString("base64url"), cipher.getAuthTag().toString("base64url"), data.toString("base64url")].join(".");
}

export function decrypt(boxed: string): string {
  const [version, keyId, iv, tag, data] = boxed.split(".");
  const key = keys.find((candidate) => candidate.id === keyId);
  if (version !== "v1" || !key || !iv || !tag || data === undefined) throw new Error("No se puede descifrar: clave desconocida o formato inválido");
  const decipher = createDecipheriv("aes-256-gcm", key.bytes, Buffer.from(iv, "base64url"));
  decipher.setAuthTag(Buffer.from(tag, "base64url"));
  return Buffer.concat([decipher.update(Buffer.from(data, "base64url")), decipher.final()]).toString("utf8");
}

/** Id de la clave actual (segundo campo del texto cifrado). */
export const currentKeyId = current.id;
const BOXED = /^v1\.[A-Za-z0-9_-]{8}\.[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]*$/;
/** true si el texto tiene el formato de un valor cifrado (los datos anteriores al cifrado se guardaron en claro). */
export const isEncrypted = (value: string) => BOXED.test(value);

/** true si el valor fue cifrado con una clave que no es la actual (hay que volver a cifrarlo). */
export const needsReencrypt = (boxed: string) => boxed.split(".")[1] !== current.id;

// ── TOTP (RFC 6238): códigos de 6 dígitos cada 30 segundos ───────────────
const BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
export function base32Encode(bytes: Buffer) {
  let bits = 0, value = 0, output = "";
  for (const byte of bytes) {
    value = (value << 8) | byte; bits += 8;
    while (bits >= 5) { output += BASE32[(value >>> (bits - 5)) & 31]; bits -= 5; }
  }
  if (bits > 0) output += BASE32[(value << (5 - bits)) & 31];
  return output;
}
export function base32Decode(text: string) {
  let bits = 0, value = 0; const bytes: number[] = [];
  for (const char of text.replace(/=+$/, "").toUpperCase()) {
    const index = BASE32.indexOf(char);
    if (index < 0) throw new Error("base32 inválido");
    value = (value << 5) | index; bits += 5;
    if (bits >= 8) { bytes.push((value >>> (bits - 8)) & 255); bits -= 8; }
  }
  return Buffer.from(bytes);
}

export const TOTP_STEP_SECONDS = 30;
export const newTotpSecret = () => base32Encode(randomBytes(20));
export const currentStep = (now = Date.now()) => Math.floor(now / 1000 / TOTP_STEP_SECONDS);

export function totpAt(secret: string, step: number) {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(step));
  const hmac = createHmac("sha1", base32Decode(secret)).update(counter).digest();
  const offset = hmac[hmac.length - 1] & 15;
  const code = (hmac.readUInt32BE(offset) & 0x7fffffff) % 1_000_000;
  return code.toString().padStart(6, "0");
}

/** Devuelve el intervalo que coincide (se acepta uno antes y uno después por desfase de reloj), o undefined. */
export function matchTotp(secret: string, code: string, now = Date.now()) {
  if (!/^\d{6}$/.test(code)) return undefined;
  const step = currentStep(now);
  for (const candidate of [step, step - 1, step + 1]) {
    if (timingSafeEqual(Buffer.from(totpAt(secret, candidate)), Buffer.from(code))) return candidate;
  }
  return undefined;
}

export const otpauthUrl = (secret: string, email: string) =>
  `otpauth://totp/${encodeURIComponent(`Veltrix Suite:${email}`)}?secret=${secret}&issuer=${encodeURIComponent("Veltrix Suite")}&algorithm=SHA1&digits=6&period=${TOTP_STEP_SECONDS}`;

// ── Códigos de respaldo ──────────────────────────────────────────────────
const BACKUP_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
export function newBackupCode() {
  const bytes = randomBytes(10);
  const chars = [...bytes].map((byte) => BACKUP_ALPHABET[byte % BACKUP_ALPHABET.length]).join("");
  return `${chars.slice(0, 5)}-${chars.slice(5)}`;
}
export const normalizeBackupCode = (code: string) => code.trim().toLowerCase().replace(/[^a-z0-9]/g, "");
export const hashBackupCode = (code: string) => createHash("sha256").update(`veltrix-backup:${normalizeBackupCode(code)}`).digest("hex");
