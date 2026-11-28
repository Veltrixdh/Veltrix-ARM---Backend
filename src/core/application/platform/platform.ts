import { asc, eq, sql } from "drizzle-orm";
import { isPlatformAdmin, type User } from "../auth/auth.js";
import { invalidateOrganization } from "../../../infrastructure/cache/cache.js";
import { rootDb, type Db } from "../../../infrastructure/db/client.js";
import { organizations, users } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { enabledModules, isModule, MODULES, moduleLabels, type Module } from "../../domain/common/modules.js";
import { recordAudit } from "../security/security.js";

/**
 * Panel de la plataforma (equipo de Veltrix): lista de clientes y módulos contratados.
 * Solo muestra datos de la cuenta (nombre, plan, dueño, miembros); nunca los datos que cada cliente guarda.
 */
export function assertPlatformAdmin(user: User, mfaRequired: boolean) {
  // 404 y no 403: para el resto de personas, esta parte de la API no existe.
  if (!isPlatformAdmin(user)) throw new HttpError(404, "Ruta no encontrada");
  if (mfaRequired && !user.totpEnabledAt) throw new HttpError(403, "Activa el doble factor para administrar la plataforma.", { code: "mfa_setup_required" });
}

export async function listClients(scoped: Db) {
  // Lectura entre organizaciones: solo metadatos de cuenta, con la conexión sin RLS.
  const db = rootDb(scoped);
  const rows = await db.select({
    id: organizations.id, name: organizations.name, plan: organizations.plan, modules: organizations.modules, createdAt: organizations.createdAt,
    deletionScheduledFor: organizations.deletionScheduledFor,
    members: sql<number>`(select count(*)::int from ${users} where ${users.organizationId} = "organizations"."id")`,
    ownerName: sql<string | null>`(select ${users.name} from ${users} where ${users.organizationId} = "organizations"."id" and ${users.role} = 'owner' order by ${users.id} limit 1)`,
    ownerEmail: sql<string | null>`(select ${users.email} from ${users} where ${users.organizationId} = "organizations"."id" and ${users.role} = 'owner' order by ${users.id} limit 1)`
  }).from(organizations).orderBy(asc(organizations.createdAt)).limit(1000);
  return {
    modules: MODULES.map((id) => ({ id, label: moduleLabels[id] })),
    clients: rows.map((row) => ({ ...row, modules: enabledModules(row.modules) }))
  };
}

export async function setClientModules(scoped: Db, actor: User, organizationId: string, input: unknown, ip: string) {
  const list = (input as { modules?: unknown })?.modules;
  if (!Array.isArray(list) || !list.every((item) => typeof item === "string" && isModule(item))) throw new HttpError(400, "Lista de módulos no válida.");
  const db = rootDb(scoped);
  const modules: Module[] = MODULES.filter((m) => list.includes(m));
  const [updated] = await db.update(organizations).set({ modules }).where(eq(organizations.id, organizationId)).returning({ id: organizations.id, name: organizations.name });
  if (!updated) throw new HttpError(404, "Cliente no encontrado");
  invalidateOrganization(organizationId);
  // Queda en la auditoría del cliente: puede ver cuándo el equipo de Veltrix cambió sus módulos.
  await recordAudit(db, { organizationId, actorId: `system:veltrix:${actor.id}`, action: "platform.modules", resource: "organization", metadata: { modules: modules.join(",") || "ninguno", ip } });
  return { id: updated.id, name: updated.name, modules };
}
