import { fileURLToPath } from "node:url";
import dotenv from "dotenv";

// Lee el .env de la carpeta actual y el de la raíz del monorepo (donde lo indica el README).
dotenv.config({ path: [".env", fileURLToPath(new URL("../../../../.env", import.meta.url))], quiet: true } as dotenv.DotenvConfigOptions);
import { z } from "zod";

const booleanFlag = z.enum(["true", "false", "1", "0"]).transform((value) => value === "true" || value === "1");

const envSchema = z.object({
  NODE_ENV: z.enum(["development", "test", "production"]).default("development"),
  API_PORT: z.coerce.number().int().positive().default(process.env.PORT ? Number(process.env.PORT) : 4000),
  API_ORIGIN: z.string().url().default("http://localhost:5173"),
  DATABASE_URL: z.string().min(1).default("postgresql://veltrix:veltrix@localhost:5432/veltrix"),
  /** Solo activar si la API está detrás de un proxy propio (Nginx, Caddy, balanceador) que fija X-Forwarded-For. */
  TRUST_PROXY: booleanFlag.default(false),
  /** Correos (separados por comas) de los administradores de la plataforma: ven a todos los clientes y eligen sus módulos. */
  PLATFORM_ADMIN_EMAILS: z.string().default("").transform((value) => value.split(",").map((email) => email.trim().toLowerCase()).filter(Boolean)),
  /** Crea el usuario de demostración al arrancar. Nunca se activa por defecto en producción. */
  SEED_DEMO_USER: booleanFlag.optional(),
  DEMO_USER_EMAIL: z.string().email().default("demo@veltrix.local"),
  DEMO_USER_PASSWORD: z.string().min(12).optional(),
  /** Dirección pública de la web, para los enlaces de los correos. */
  APP_URL: z.string().url().default("http://localhost:5173"),
  /** Credenciales de Google OAuth (se leen desde .env) */
  GOOGLE_CLIENT_ID: z.string().default(""),
  GOOGLE_CLIENT_SECRET: z.string().default(""),
  GOOGLE_REDIRECT_URI: z.string().optional(),
  RESEND_API_KEY: z.string().min(10).optional(),
  MAIL_FROM: z.string().min(3).default("Veltrix Suite <no-reply@veltrix.local>"),
  /** Tamaño máximo del cuerpo JSON en bytes. */
  BODY_LIMIT_BYTES: z.coerce.number().int().positive().default(1_000_000),
  /** Clave de la API de Anthropic. Sin ella los agentes corren en modo simulado. */
  ANTHROPIC_API_KEY: z.string().min(10).optional(),
  AGENT_MODEL: z.string().min(3).default("claude-opus-5-5"),
  /** Profundidad del razonamiento: low, medium, high, xhigh o max. */
  AGENT_EFFORT: z.enum(["low", "medium", "high", "xhigh", "max"]).default("medium"),
  AGENT_MAX_TOKENS: z.coerce.number().int().min(1024).max(128_000).default(16_000),
  /** Máximo de llamadas al modelo por ejecución, para acotar costo y bucles. */
  AGENT_MAX_STEPS: z.coerce.number().int().min(1).max(50).default(10),
  /** Tope de gasto por organización en una ventana móvil de 24 horas (ejecuciones iniciadas y tokens consumidos). */
  AGENT_DAILY_RUNS: z.coerce.number().int().min(1).max(100_000).default(200),
  AGENT_DAILY_TOKENS: z.coerce.number().int().min(1000).max(1_000_000_000).default(3_000_000),
  /** Webhook (Slack, Discord, Google Chat, etc.) que recibe un aviso cuando la API responde con un error 500. */
  ALERT_WEBHOOK_URL: z.url({ protocol: /^https$/ }).optional(),
  /** Registra cada solicitud en una línea JSON. Las lentas (más de 1 s) y los errores 5xx se registran siempre. */
  LOG_REQUESTS: booleanFlag.default(false),
  /** Solicitudes por minuto desde una misma IP (en cada copia). Alto a propósito: una oficina entera puede salir por una sola IP. */
  RATE_LIMIT_IP_PER_MIN: z.coerce.number().int().min(60).max(100_000).default(1200),
  /** Solicitudes por minuto de una misma persona con sesión iniciada (en cada copia). */
  RATE_LIMIT_USER_PER_MIN: z.coerce.number().int().min(60).max(100_000).default(300),
  /** Activa el programador de automatizaciones con horario (solo en una instancia de la API). */
  /** Límite por organización (todas sus personas juntas): un cliente grande o un script no frena a los demás. */
  RATE_LIMIT_ORG_PER_MIN: z.coerce.number().int().min(60).max(1_000_000).default(6000),
  SCHEDULER_ENABLED: booleanFlag.default(true),
  /** Redis compartido (opcional): límites globales entre copias y avisos entre copias sin depender de PostgreSQL. */
  REDIS_URL: z.string().url().optional().or(z.literal("").transform(() => undefined)),
  /** Réplica de lectura de PostgreSQL (opcional): las consultas GET de las organizaciones van ahí. */
  DATABASE_READ_URL: z.string().min(1).optional().or(z.literal("").transform(() => undefined)),
  /** Tras escribir, las lecturas de esa persona siguen yendo a la base principal este tiempo (la réplica puede ir atrasada). */
  READ_AFTER_WRITE_MS: z.coerce.number().int().min(0).max(60_000).default(5000),
  /** inline: los agentes corren dentro de la API. queue: la API los encola y los ejecutan los trabajadores (worker.js). */
  AGENT_EXECUTION: z.enum(["inline", "queue"]).default("inline"),
  /** Puerto de salud del trabajador (worker.js). */
  WORKER_PORT: z.coerce.number().int().positive().default(4001),
  /** Ejecuciones de agentes simultáneas por trabajador. */
  AGENT_WORKER_CONCURRENCY: z.coerce.number().int().min(1).max(200).default(8),
  /** Ejecuciones de agentes simultáneas por organización (las demás esperan en la cola o se rechazan en modo inline). */
  AGENT_MAX_CONCURRENT_PER_ORG: z.coerce.number().int().min(1).max(100).default(3),
  /** Conexiones a PostgreSQL por copia de la API. Con varias copias: copias × DB_POOL_MAX debe quedar bajo max_connections (o usa PgBouncer). */
  DB_POOL_MAX: z.coerce.number().int().min(1).max(200).default(10),
  /** false si te conectas a través de PgBouncer en modo transacción (no admite sentencias preparadas). */
  DB_PREPARE: booleanFlag.default(true),
  /** Días que se guarda el registro de auditoría. */
  AUDIT_RETENTION_DAYS: z.coerce.number().int().min(30).max(3650).default(365),
  /** Días que se guarda la conversación completa de una ejecución de agente terminada (los pasos y el resultado se conservan). */
  AGENT_TRANSCRIPT_DAYS: z.coerce.number().int().min(1).max(3650).default(30),
  /** Clave de 32 bytes en base64 para cifrar datos sensibles guardados (secretos del doble factor). Obligatoria en producción. */
  DATA_ENCRYPTION_KEY: z.string().refine((value) => Buffer.from(value, "base64").length === 32, "Debe ser una clave de 32 bytes en base64 (openssl rand -base64 32)").optional(),
  /** Clave anterior, solo mientras se rota DATA_ENCRYPTION_KEY: se usa para leer lo que todavía no se volvió a cifrar. */
  DATA_ENCRYPTION_KEY_PREVIOUS: z.string().refine((value) => Buffer.from(value, "base64").length === 32, "Debe ser una clave de 32 bytes en base64").optional(),
  /** Exige doble factor a propietarios y administradores. Activado por defecto en producción. */
  MFA_REQUIRED: booleanFlag.optional(),
  /** Consulta Have I Been Pwned (solo 5 caracteres del hash, k-anonimato) para rechazar contraseñas filtradas. Activado por defecto en producción. */
  PASSWORD_BREACH_CHECK: booleanFlag.optional(),
  /** Días de gracia antes de borrar una organización cuyo propietario pidió eliminarla. */
  ORG_DELETION_GRACE_DAYS: z.coerce.number().int().min(1).max(90).default(30),
  /** Row Level Security como segunda barrera entre organizaciones (requiere el rol veltrix_rls de la migración 0009). */
  DB_RLS: booleanFlag.default(true),
  /** Aplicar migraciones al iniciar el servidor (activado por defecto). */
  DB_MIGRATE: booleanFlag.default(true),
  /** TLS hacia PostgreSQL: disable (red privada de Docker), require (cifrado) o verify-full (cifrado y certificado validado). */
  DB_SSL: z.enum(["disable", "require", "verify-full"]).default(process.env.NODE_ENV === "production" ? "require" : "disable"),
  /** Certificado de la autoridad del proveedor (archivo PEM) para DB_SSL=verify-full, si no es una autoridad pública. */
  DB_SSL_CA: z.string().optional(),
  /** Días que se conserva una cuenta registrada que nunca confirmó su correo. */
  UNVERIFIED_ACCOUNT_DAYS: z.coerce.number().int().min(1).max(90).default(7)
});

// Una variable vacía (por ejemplo `ANTHROPIC_API_KEY=` en Docker Compose) cuenta como no definida.
const parsed = envSchema.parse(Object.fromEntries(Object.entries(process.env).filter(([, value]) => value !== undefined && value.trim() !== "")));

if (parsed.NODE_ENV === "production" && parsed.SEED_DEMO_USER && !parsed.DEMO_USER_PASSWORD) {
  throw new Error("SEED_DEMO_USER en producción requiere DEMO_USER_PASSWORD (mínimo 12 caracteres)");
}

if (parsed.NODE_ENV === "production" && !parsed.DATA_ENCRYPTION_KEY) {
  throw new Error("DATA_ENCRYPTION_KEY es obligatoria en producción (genera una con: openssl rand -base64 32)");
}

export const config = {
  ...parsed,
  isProduction: parsed.NODE_ENV === "production",
  seedDemoUser: parsed.SEED_DEMO_USER ?? parsed.NODE_ENV !== "production",
  mfaRequired: parsed.MFA_REQUIRED ?? parsed.NODE_ENV === "production",
  passwordBreachCheck: parsed.PASSWORD_BREACH_CHECK ?? parsed.NODE_ENV === "production"
};
