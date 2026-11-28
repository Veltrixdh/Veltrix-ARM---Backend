import type { Db } from "../../../infrastructure/db/client.js";
import { agents, integrations, teamMembers } from "../../../infrastructure/db/schema.js";
import { newId } from "../../domain/common/ids.js";

export const agentTemplates = [
  ["Director Operativo", "Operaciones", "Resume el estado de la empresa y propone prioridades"],
  ["Agente de Leads", "Ventas", "Captura, limpia y puntúa leads"],
  ["Agente Comercial", "Ventas", "Prepara seguimientos y detecta ventas estancadas"],
  ["Agente de Proyectos", "Proyectos", "Convierte acuerdos en entregables y revisa retrasos"],
  ["Agente Financiero", "Finanzas", "Clasifica movimientos y detecta anomalías"],
  ["Agente de Personal", "Personal", "Organiza carga, disponibilidad y objetivos"],
  ["Agente de Reportes", "Inteligencia", "Genera informes verificables con enlaces al origen"],
  ["Agente de Calidad y Seguridad", "Calidad", "Revisa errores, permisos y señales de riesgo"]
] as const;

const integrationCatalog = ["api", "webhook", "whatsapp", "email", "calendar", "excel", "csv"] as const;

/** Lo que recibe toda organización nueva: catálogo de agentes (pausados), conectores y su primer miembro de equipo. */
export async function provisionOrganization(db: Db, organizationId: string, owner: { id: string; name: string }) {
  await db.insert(agents).values(agentTemplates.map(([name, area, objective]) => ({
    id: newId("agent"), organizationId, name, area, objective, status: "paused" as const,
    // Todos nacen pidiendo aprobación antes de cambiar datos; la organización decide si les da más autonomía.
    autonomy: "approval_required" as const, tools: ["dashboard.read", "audit.write"], sources: ["Veltrix Suite"]
  })));
  await db.insert(integrations).values(integrationCatalog.map((kind) => ({
    id: newId("integration"), organizationId, kind, name: kind === "whatsapp" ? "WhatsApp Business" : kind.toUpperCase(),
    status: kind === "csv" ? "connected" as const : "pending_configuration" as const
  })));
  await db.insert(teamMembers).values({ id: owner.id, organizationId, name: owner.name, role: "Propietario", team: "Operaciones", availability: 100, activeTasks: 0 });
}
