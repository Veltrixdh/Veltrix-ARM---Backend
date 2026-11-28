import { eq } from "drizzle-orm";
import type { Permission } from "../../application/auth/auth.js";
import { orgCache } from "../../../infrastructure/cache/cache.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { organizations } from "../../../infrastructure/db/schema.js";

/**
 * Módulos que el administrador de la plataforma puede activar o quitar a cada cliente (organización).
 * Inicio, Seguridad, Configuración, Equipo y Ayuda están siempre disponibles.
 * Cada módulo corresponde al recurso de los permisos (por ejemplo, "crm:read" pertenece a "crm").
 */
export const MODULES = ["agents", "crm", "finance", "projects", "automation", "knowledge", "reports", "integrations"] as const;
export type Module = (typeof MODULES)[number];
export const moduleLabels: Record<Module, string> = {
  agents: "Agentes IA", crm: "CRM y ventas", finance: "Finanzas", projects: "Proyectos y personal",
  automation: "Automatizaciones", knowledge: "Conocimiento y reuniones", reports: "Reportes", integrations: "Integraciones"
};

export const isModule = (value: string): value is Module => (MODULES as readonly string[]).includes(value);
export function moduleOf(permission: Permission): Module | undefined {
  const resource = permission.split(":")[0];
  return isModule(resource) ? resource : undefined;
}
/** Sin configuración guardada (null), la organización tiene todos los módulos. */
export const enabledModules = (modules: readonly string[] | null | undefined): Module[] => modules ? MODULES.filter((m) => modules.includes(m)) : [...MODULES];

const cache = orgCache<Module[]>(15_000);
/** Módulos activos de una organización, con caché corta (un cambio la limpia en todas las copias). */
export function organizationModules(db: Db, organizationId: string): Promise<Module[]> {
  return cache.get(organizationId, "modules", async () => {
    const [row] = await db.select({ modules: organizations.modules }).from(organizations).where(eq(organizations.id, organizationId)).limit(1);
    return row ? enabledModules(row.modules) : []; // sin fila visible: nada habilitado
  });
}
export const MODULE_DISABLED = "Tu plan no incluye este módulo. Pide al equipo de Veltrix que lo active.";
