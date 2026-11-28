import type { IncomingMessage, ServerResponse } from "node:http";
import type { ZodType } from "zod";
import { config } from "../../config/config.js";

/** Error con código HTTP que el manejador central convierte en respuesta JSON. */
export class HttpError extends Error {
  constructor(public readonly status: number, message: string, public readonly details?: unknown, public readonly headers: Record<string, string> = {}) {
    super(message);
  }
}

export const corsHeaders: Record<string, string> = {
  "access-control-allow-origin": config.API_ORIGIN,
  "access-control-allow-credentials": "true",
  "access-control-allow-methods": "GET,POST,PATCH,DELETE,OPTIONS",
  "access-control-allow-headers": "content-type,authorization",
  "access-control-max-age": "600",
  vary: "Origin"
};

export const securityHeaders: Record<string, string> = {
  "x-content-type-options": "nosniff",
  "x-frame-options": "DENY",
  "referrer-policy": "no-referrer",
  "content-security-policy": "default-src 'none'; frame-ancestors 'none'",
  "cross-origin-resource-policy": "same-site",
  "cache-control": "no-store",
  ...(config.isProduction ? { "strict-transport-security": "max-age=31536000; includeSubDomains" } : {})
};

/**
 * Protección contra solicitudes falsificadas desde otro sitio (CSRF): una solicitud que cambia datos y trae
 * `Origin` debe venir de la web de Veltrix. Las que no traen `Origin` (apps, scripts con token) no usan la cookie
 * de un navegador ajeno, así que pasan.
 */
export function assertSameOrigin(request: IncomingMessage) {
  if (["GET", "HEAD", "OPTIONS"].includes(request.method ?? "GET")) return;
  const origin = request.headers.origin;
  if (origin && origin !== config.API_ORIGIN) throw new HttpError(403, "Origen no permitido");
}

export function sendJson(response: ServerResponse, statusCode: number, payload: unknown, extraHeaders: Record<string, string | string[]> = {}) {
  const headers = { ...corsHeaders, ...securityHeaders, ...extraHeaders };
  if (statusCode === 204) { response.writeHead(204, headers); response.end(); return; }
  response.writeHead(statusCode, { "content-type": "application/json; charset=utf-8", ...headers });
  response.end(JSON.stringify(payload));
}

export function sendPreflight(response: ServerResponse) {
  response.writeHead(204, { ...corsHeaders, ...securityHeaders });
  response.end();
}

/** Lee el cuerpo como JSON con límite de tamaño. Nunca lanza errores sin controlar. */
export async function readJson(request: IncomingMessage, limit = config.BODY_LIMIT_BYTES): Promise<unknown> {
  const declared = Number(request.headers["content-length"] ?? 0);
  if (declared > limit) throw new HttpError(413, "El cuerpo de la solicitud es demasiado grande");
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of request) {
    const buffer = Buffer.from(chunk);
    size += buffer.length;
    if (size > limit) throw new HttpError(413, "El cuerpo de la solicitud es demasiado grande");
    chunks.push(buffer);
  }
  const body = Buffer.concat(chunks).toString("utf8").trim();
  if (!body) return {};
  const contentType = String(request.headers["content-type"] ?? "");
  // Siempre JSON: un formulario o un fetch "simple" de otro sitio no puede enviar este tipo sin un preflight de CORS.
  if (!contentType.includes("application/json")) throw new HttpError(415, "El contenido debe ser JSON");
  try {
    return JSON.parse(body) as unknown;
  } catch {
    throw new HttpError(400, "El cuerpo de la solicitud no es un JSON válido");
  }
}

/** Lee y valida el cuerpo con un esquema zod; responde 400 con los campos inválidos. */
export async function parseBody<T>(request: IncomingMessage, schema: ZodType<T>): Promise<T> {
  const result = schema.safeParse(await readJson(request));
  if (!result.success) {
    const fields = result.error.issues.map((issue) => ({ field: issue.path.join(".") || "(cuerpo)", message: issue.message }));
    throw new HttpError(400, "Datos inválidos", { fields });
  }
  return result.data;
}

export function sessionCookie(token: string, maxAgeSeconds: number) {
  const secure = config.isProduction ? "; Secure" : "";
  return `veltrix_session=${token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=${maxAgeSeconds}${secure}`;
}

export function clientIp(request: IncomingMessage): string {
  if (config.TRUST_PROXY) {
    // Se usa la última entrada: es la que agregó el proxy de confianza más cercano (Nginx).
    // Las primeras las controla el cliente y se podrían falsificar para esquivar los límites.
    const forwarded = request.headers["x-forwarded-for"]?.toString().split(",").map((part) => part.trim()).filter(Boolean).at(-1);
    if (forwarded) return forwarded;
  }
  return request.socket?.remoteAddress ?? "local";
}
