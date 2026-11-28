import type { IncomingMessage, ServerResponse } from "node:http";
import { config } from "../../config/config.js";

/** Una línea JSON por evento: fácil de filtrar con `docker compose logs api | grep '"level":"error"'` o de enviar a un servicio de logs. */
export function log(level: "info" | "warn" | "error", message: string, fields: Record<string, unknown> = {}) {
  const line = JSON.stringify({ time: new Date().toISOString(), level, message, ...fields });
  (level === "error" ? console.error : console.log)(line);
}

const SLOW_MS = 1000;
/** Registra la solicitud al terminar: siempre si es lenta o falló en el servidor; todas si LOG_REQUESTS=true. */
export function trackRequest(request: IncomingMessage, response: ServerResponse, ip: string) {
  const started = performance.now();
  response.once("finish", () => {
    const ms = Math.round(performance.now() - started);
    const status = response.statusCode;
    if (!config.LOG_REQUESTS && status < 500 && ms < SLOW_MS) return;
    // Solo la ruta: los parámetros de búsqueda pueden traer datos personales.
    const path = (request.url ?? "/").split("?")[0];
    log(status >= 500 ? "error" : ms >= SLOW_MS ? "warn" : "info", status >= 500 ? "solicitud fallida" : ms >= SLOW_MS ? "solicitud lenta" : "solicitud", { method: request.method, path, status, ms, ip });
  });
}

// ── Alertas ──────────────────────────────────────────────────────────────
const THROTTLE_MS = 5 * 60_000;
const lastSent = new Map<string, { at: number; suppressed: number }>();
type Sender = (url: string, body: unknown) => Promise<unknown>;
let sender: Sender = (url, body) => fetch(url, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body), signal: AbortSignal.timeout(5000) });
/** Solo para pruebas. */
export function setAlertSender(next: Sender) { sender = next; lastSent.clear(); }

/**
 * Avisa al webhook de ALERT_WEBHOOK_URL. El mismo tipo de error se avisa a lo sumo una vez cada 5 minutos
 * (con el número de repeticiones omitidas), para no inundar el canal durante una caída.
 * Envía `text` (Slack, Google Chat, Mattermost) y `content` (Discord) en el mismo cuerpo.
 */
export function alert(kind: string, detail: string, now = Date.now()) {
  const url = config.ALERT_WEBHOOK_URL;
  if (!url) return false;
  const previous = lastSent.get(kind);
  if (previous && now - previous.at < THROTTLE_MS) { previous.suppressed += 1; return false; }
  const repeated = previous?.suppressed ? ` (se repitió ${previous.suppressed} vez/veces en los últimos minutos)` : "";
  lastSent.set(kind, { at: now, suppressed: 0 });
  const text = `⚠️ Veltrix Suite · ${kind}${repeated}\n${detail.slice(0, 1500)}`;
  void sender(url, { text, content: text }).catch((error) => log("warn", "no se pudo enviar la alerta", { error: String(error) }));
  return true;
}

const errorText = (error: unknown) => error instanceof Error ? `${error.name}: ${error.message}` : String(error);
/** Error no controlado: queda en el log con su pila y se avisa al webhook. */
export function reportError(context: string, error: unknown, fields: Record<string, unknown> = {}) {
  log("error", context, { ...fields, error: errorText(error), stack: error instanceof Error ? error.stack : undefined });
  alert(context, `${errorText(error)}${fields.path ? `\n${fields.method ?? ""} ${fields.path}` : ""}`);
}
