import { EventEmitter } from "node:events";
import { Readable } from "node:stream";
import type { IncomingMessage, ServerResponse } from "node:http";
import { connectDatabase, type Database } from "../db/client.js";
import { memoryMailer } from "../mailer.js";
import type { Deps } from "../router.js";
import { seedDemo } from "../seed.js";
import { requestHandler } from "../server.js";

export const DEMO = { email: "demo@veltrix.local", password: "Demo-segura-123" };
export type Response = { status: number; headers: Record<string, string>; body: string; json: () => any };
export type TestApp = Deps & { database: Database; outbox: ReturnType<typeof memoryMailer>["outbox"]; call: (method: string, url: string, options?: CallOptions) => Promise<Response>; login: (email?: string, password?: string) => Promise<string> };
type CallOptions = { body?: unknown; raw?: string; headers?: Record<string, string>; ip?: string; token?: string };

let ipCounter = 0;
const nextIp = () => { ipCounter += 1; return `10.${Math.floor(ipCounter / 65000) % 250}.${Math.floor(ipCounter / 250) % 250}.${ipCounter % 250}`; };

/** App completa sobre PostgreSQL embebido en memoria, con la organización demo cargada. */
export async function createTestApp(options: { seed?: boolean; deps?: Partial<Deps>; replica?: boolean } = {}): Promise<TestApp> {
  const database = await connectDatabase("pglite://memory");
  if (options.seed !== false) await seedDemo(database.db, DEMO);
  const mailer = memoryMailer();
  const deps: Deps = { db: database.db, mailer, appUrl: "http://app.test", rls: database.rls, ...(options.replica ? { readDb: database.db } : {}), ...options.deps };

  async function call(method: string, url: string, callOptions: CallOptions = {}): Promise<Response> {
    const raw = callOptions.raw ?? (callOptions.body !== undefined ? JSON.stringify(callOptions.body) : undefined);
    const request = Readable.from(raw ? [Buffer.from(raw)] : []) as unknown as IncomingMessage;
    Object.assign(request, {
      method, url,
      headers: { host: "localhost", ...(raw ? { "content-type": "application/json" } : {}), ...(callOptions.token ? { authorization: `Bearer ${callOptions.token}` } : {}), ...callOptions.headers },
      socket: { remoteAddress: callOptions.ip ?? nextIp() }
    });
    const captured = { status: 0, headers: {} as Record<string, string>, body: "", headersSent: false };
    const emitter = new EventEmitter();
    const response = Object.assign(emitter, {
      get headersSent() { return captured.headersSent; },
      get statusCode() { return captured.status; },
      writeHead(status: number, headers: Record<string, string> = {}) { captured.status = status; captured.headers = headers; captured.headersSent = true; return this; },
      end(chunk?: string) { if (chunk) captured.body += chunk; emitter.emit("finish"); }
    }) as unknown as ServerResponse;
    await requestHandler(request, response, deps);
    return { status: captured.status, headers: captured.headers, body: captured.body, json: () => JSON.parse(captured.body) };
  }

  async function login(email = DEMO.email, password = DEMO.password) {
    const result = await call("POST", "/auth/login", { body: { email, password } });
    if (result.status !== 200) throw new Error(`login falló: ${result.status} ${result.body}`);
    return /veltrix_session=([^;]+)/.exec(result.headers["set-cookie"])![1];
  }

  return { ...deps, database, outbox: mailer.outbox, call, login };
}

export const tokenFromMail = (text: string) => /token=([^\s&]+)/.exec(text)?.[1] ? decodeURIComponent(/token=([^\s&]+)/.exec(text)![1]) : undefined;

export const CONSENT = { acceptTerms: true, acceptPrivacy: true } as const;

/** Registra una cuenta, abre el enlace de verificación del correo y devuelve la sesión y la organización. */
export async function registerVerified(app: TestApp, name: string, email: string, password = "ClaveSegura2026") {
  const created = await app.call("POST", "/auth/register", { body: { name, email, password, ...CONSENT } });
  if (created.status !== 202) throw new Error(`registro falló: ${created.status} ${created.body}`);
  await new Promise((resolve) => setTimeout(resolve, 5));
  const mail = [...app.outbox].reverse().find((item) => item.to === email.toLowerCase() && item.text.includes("/verificar?"));
  const verified = await app.call("POST", "/auth/verify", { body: { token: tokenFromMail(mail!.text) } });
  if (verified.status !== 200) throw new Error(`verificación falló: ${verified.status} ${verified.body}`);
  return { token: /veltrix_session=([^;]+)/.exec(verified.headers["set-cookie"])![1], org: verified.json().user.organization.id as string, body: verified.json() };
}
