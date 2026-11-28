import { and, desc, eq, inArray } from "drizzle-orm";
import { z } from "zod";
import * as crm from "../../application/crm/crm.js";
import { getDashboardSummary } from "../../application/dashboard/dashboard.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { expenses, invoices, tasks } from "../../../infrastructure/db/schema.js";
import * as finance from "../../application/finance/finance.js";
import * as knowledge from "../../application/knowledge/knowledge.js";
import * as projectsModule from "../../application/projects/projects.js";
import { listAudit } from "../../application/security/security.js";

/**
 * Herramientas que un agente puede usar. Todas trabajan solo dentro de la organización del agente:
 * el modelo nunca elige la organización, la pone el servidor.
 * - `write: false` → solo lectura, se ejecuta siempre.
 * - `write: true`  → cambia datos; según la autonomía del agente se ejecuta, se pide aprobación o queda como sugerencia.
 */
export type ToolContext = { db: Db; organizationId: string; agentName: string };
type JsonSchema = { type: "object"; properties: Record<string, unknown>; required: string[]; additionalProperties: false };
export type AgentTool<I = any> = {
  name: string;
  label: string;
  description: string;
  write: boolean;
  schema: z.ZodType<I>;
  input_schema: JsonSchema;
  /** Frase corta para la tarjeta de aprobación. */
  summarize: (input: I) => string;
  run: (ctx: ToolContext, input: I) => Promise<unknown>;
};

const tool = <I>(definition: AgentTool<I>) => definition;
const MAX_RESULT_CHARS = 8000;

const leadStage = z.enum(["new", "qualified", "contacted", "proposal", "won", "lost"]);
const stageNames: Record<string, string> = { new: "nuevo", qualified: "calificado", contacted: "contactado", proposal: "propuesta", won: "ganado", lost: "perdido" };

export const toolCatalog = {
  resumen_empresa: tool({
    name: "resumen_empresa", label: "Resumen de la empresa", write: false,
    description: "Devuelve las cifras de los últimos 30 días (ingresos confirmados, pipeline, agentes activos, salud operativa), los asuntos que requieren atención y la actividad reciente. Úsala para dar contexto general antes de recomendar prioridades.",
    schema: z.object({}).strict(),
    input_schema: { type: "object", properties: {}, required: [], additionalProperties: false },
    summarize: () => "Consultar el resumen de la empresa",
    run: async ({ db, organizationId }) => {
      const summary = await getDashboardSummary(db, organizationId, "30d");
      return { periodo: "últimos 30 días", metricas: summary.metrics, atencion: summary.attention, actividad: summary.activity.slice(0, 8) };
    }
  }),

  buscar_leads: tool({
    name: "buscar_leads", label: "Buscar leads", write: false,
    description: "Lista los leads del CRM con su etapa, puntuación, origen y próxima acción. Filtra por etapa (usa \"todas\" para no filtrar) y por un texto que aparezca en el nombre, la empresa o el correo (cadena vacía para no filtrar). Devuelve como máximo `limite` leads, ordenados por puntuación.",
    schema: z.object({ etapa: z.union([leadStage, z.literal("todas")]), texto: z.string().max(120), limite: z.number().int().min(1).max(50) }).strict(),
    input_schema: {
      type: "object",
      properties: {
        etapa: { type: "string", enum: ["todas", "new", "qualified", "contacted", "proposal", "won", "lost"], description: "Etapa del embudo o \"todas\"" },
        texto: { type: "string", description: "Texto a buscar; vacío para no filtrar" },
        limite: { type: "integer", description: "Cuántos leads devolver (1 a 50)" }
      },
      required: ["etapa", "texto", "limite"], additionalProperties: false
    },
    summarize: (input) => `Buscar leads (${input.etapa === "todas" ? "todas las etapas" : stageNames[input.etapa]})`,
    run: async ({ db, organizationId }, input) => {
      // Filtra y ordena en PostgreSQL: nunca carga todos los leads de la organización.
      const rows = await crm.listLeads(db, organizationId, { stage: input.etapa === "todas" ? null : input.etapa, search: input.texto }, { limit: Math.min(Math.max(input.limite, 1), 50), offset: 0 }, "score");
      return { total: rows.length, leads: rows.map((lead) => ({ id: lead.id, nombre: lead.name, empresa: lead.company, etapa: lead.stage, puntuacion: lead.score, origen: lead.source, proximaAccion: lead.nextAction, creado: lead.createdAt })) };
    }
  }),

  resumen_finanzas: tool({
    name: "resumen_finanzas", label: "Resumen financiero", write: false,
    description: "Devuelve ingresos y gastos confirmados, estimados y proyectados, flujo de caja, utilidad proyectada, rentabilidad por cliente y facturas vencidas o por cobrar. Cifras en pesos colombianos (COP).",
    schema: z.object({}).strict(),
    input_schema: { type: "object", properties: {}, required: [], additionalProperties: false },
    summarize: () => "Consultar el resumen financiero",
    run: async ({ db, organizationId }) => {
      const [summary, recent, pending] = await Promise.all([
        finance.financeSummary(db, organizationId),
        db.select().from(expenses).where(eq(expenses.organizationId, organizationId)).orderBy(desc(expenses.date)).limit(10),
        db.select().from(invoices).where(and(eq(invoices.organizationId, organizationId), inArray(invoices.status, ["sent", "overdue"]))).orderBy(invoices.dueDate).limit(50)
      ]);
      const today = new Date().toISOString().slice(0, 10);
      return {
        moneda: "COP", resumen: summary,
        facturasPendientes: pending.map((invoice) => ({ id: invoice.id, cliente: invoice.clientName, monto: invoice.amount, vence: invoice.dueDate, vencida: invoice.status === "overdue" || invoice.dueDate < today })),
        gastosRecientes: recent.map((expense) => ({ descripcion: expense.description, monto: expense.amount, origen: expense.source, fecha: expense.date }))
      };
    }
  }),

  estado_proyectos: tool({
    name: "estado_proyectos", label: "Estado de proyectos", write: false,
    description: "Lista los proyectos con su estado, cliente, fecha de entrega y tareas abiertas, más la carga y disponibilidad del equipo. Úsala para detectar retrasos, bloqueos o sobrecarga.",
    schema: z.object({}).strict(),
    input_schema: { type: "object", properties: {}, required: [], additionalProperties: false },
    summarize: () => "Consultar el estado de los proyectos",
    run: async ({ db, organizationId }) => {
      const { projects, team } = await projectsModule.listProjects(db, organizationId, { limit: 100, offset: 0 });
      const taskRows = projects.length ? await db.select().from(tasks).where(inArray(tasks.projectId, projects.map((project) => project.id))) : [];
      const today = new Date().toISOString().slice(0, 10);
      return {
        proyectos: projects.map((project) => {
          const open = taskRows.filter((task) => task.projectId === project.id && task.status !== "done");
          return { id: project.id, nombre: project.name, cliente: project.clientName, estado: project.status, entrega: project.dueDate, atrasado: project.status !== "completed" && project.dueDate < today,
            tareasAbiertas: open.slice(0, 15).map((task) => ({ titulo: task.title, estado: task.status, prioridad: task.priority, vence: task.dueDate })) };
        }),
        equipo: team.map((member) => ({ nombre: member.name, rol: member.role, disponibilidad: member.availability, tareasActivas: member.activeTasks }))
      };
    }
  }),

  buscar_conocimiento: tool({
    name: "buscar_conocimiento", label: "Buscar en conocimiento", write: false,
    description: "Busca en los documentos internos y en las notas y decisiones de reuniones. Devuelve título, origen y un extracto. Úsala para fundamentar recomendaciones en políticas o acuerdos de la empresa.",
    schema: z.object({ consulta: z.string().min(1).max(200) }).strict(),
    input_schema: { type: "object", properties: { consulta: { type: "string", description: "Palabra o frase a buscar" } }, required: ["consulta"], additionalProperties: false },
    summarize: (input) => `Buscar “${input.consulta}” en conocimiento`,
    run: async ({ db, organizationId }, input) => {
      const rows = await knowledge.searchKnowledge(db, organizationId, input.consulta);
      return { resultados: rows.slice(0, 10).map((row) => ({ id: row.id, titulo: row.title, origen: row.source, extracto: String(row.content ?? "").slice(0, 600) })) };
    }
  }),

  registro_auditoria: tool({
    name: "registro_auditoria", label: "Registro de auditoría", write: false,
    description: "Devuelve los eventos de seguridad y auditoría más recientes (inicios de sesión, cambios de permisos, eliminaciones, ejecuciones de agentes). Úsala para revisar riesgos o actividad inusual.",
    schema: z.object({ limite: z.number().int().min(1).max(100) }).strict(),
    input_schema: { type: "object", properties: { limite: { type: "integer", description: "Cuántos eventos devolver (1 a 100)" } }, required: ["limite"], additionalProperties: false },
    summarize: () => "Revisar el registro de auditoría",
    run: async ({ db, organizationId }, input) => ({ eventos: (await listAudit(db, organizationId, input.limite)).map((event) => ({ accion: event.action, recurso: event.resource, actor: event.actorId, fecha: event.createdAt })) })
  }),

  registrar_actividad_lead: tool({
    name: "registrar_actividad_lead", label: "Registrar actividad en un lead", write: true,
    description: "Agrega una actividad (correo, llamada o nota) al historial de un lead existente. Requiere el id del lead obtenido con buscar_leads. No envía nada al cliente: solo deja constancia en el CRM.",
    schema: z.object({ lead_id: z.string().min(1).max(80), tipo: z.enum(["email", "call", "note"]), nota: z.string().min(1).max(2000) }).strict(),
    input_schema: {
      type: "object",
      properties: { lead_id: { type: "string" }, tipo: { type: "string", enum: ["email", "call", "note"] }, nota: { type: "string", description: "Contenido de la actividad" } },
      required: ["lead_id", "tipo", "nota"], additionalProperties: false
    },
    summarize: (input) => `Registrar ${input.tipo === "note" ? "una nota" : input.tipo === "call" ? "una llamada" : "un correo"} en el lead ${input.lead_id}: “${input.nota.slice(0, 120)}”`,
    run: async ({ db, organizationId, agentName }, input) => {
      const activity = await crm.addActivity(db, organizationId, input.lead_id, { type: input.tipo, body: `[${agentName}] ${input.nota}` });
      return { ok: true, actividad: activity.id };
    }
  }),

  actualizar_etapa_lead: tool({
    name: "actualizar_etapa_lead", label: "Mover un lead de etapa", write: true,
    description: "Cambia la etapa de un lead en el embudo y opcionalmente su próxima acción (cadena vacía para no cambiarla).",
    schema: z.object({ lead_id: z.string().min(1).max(80), etapa: leadStage, proxima_accion: z.string().max(300) }).strict(),
    input_schema: {
      type: "object",
      properties: { lead_id: { type: "string" }, etapa: { type: "string", enum: ["new", "qualified", "contacted", "proposal", "won", "lost"] }, proxima_accion: { type: "string" } },
      required: ["lead_id", "etapa", "proxima_accion"], additionalProperties: false
    },
    summarize: (input) => `Mover el lead ${input.lead_id} a “${stageNames[input.etapa]}”${input.proxima_accion ? ` · próxima acción: ${input.proxima_accion}` : ""}`,
    run: async ({ db, organizationId }, input) => {
      const lead = await crm.updateLead(db, organizationId, input.lead_id, { stage: input.etapa, ...(input.proxima_accion ? { nextAction: input.proxima_accion } : {}) });
      return { ok: true, lead: { id: lead.id, etapa: lead.stage } };
    }
  }),

  crear_tarea: tool({
    name: "crear_tarea", label: "Crear tarea en un proyecto", write: true,
    description: "Crea una tarea en un proyecto existente (id obtenido con estado_proyectos), con prioridad y fecha límite AAAA-MM-DD (cadena vacía si no hay fecha).",
    schema: z.object({ proyecto_id: z.string().min(1).max(80), titulo: z.string().min(1).max(200), prioridad: z.enum(["low", "medium", "high"]), vence: z.union([z.literal(""), z.string().regex(/^\d{4}-\d{2}-\d{2}$/)]) }).strict(),
    input_schema: {
      type: "object",
      properties: { proyecto_id: { type: "string" }, titulo: { type: "string" }, prioridad: { type: "string", enum: ["low", "medium", "high"] }, vence: { type: "string", description: "AAAA-MM-DD o vacío" } },
      required: ["proyecto_id", "titulo", "prioridad", "vence"], additionalProperties: false
    },
    summarize: (input) => `Crear la tarea “${input.titulo}” (${input.prioridad === "high" ? "alta" : input.prioridad === "medium" ? "media" : "baja"}) en el proyecto ${input.proyecto_id}`,
    run: async ({ db, organizationId }, input) => {
      const task = await projectsModule.createTask(db, organizationId, input.proyecto_id, { title: input.titulo, priority: input.prioridad, dueDate: input.vence || null });
      return { ok: true, tarea: task.id };
    }
  }),

  crear_documento: tool({
    name: "crear_documento", label: "Guardar informe", write: true,
    description: "Guarda un informe o resumen en la base de conocimiento de la empresa, con título, contenido en texto y etiquetas.",
    schema: z.object({ titulo: z.string().min(1).max(200), contenido: z.string().min(1).max(20_000), etiquetas: z.array(z.string().max(40)).max(10) }).strict(),
    input_schema: {
      type: "object",
      properties: { titulo: { type: "string" }, contenido: { type: "string" }, etiquetas: { type: "array", items: { type: "string" } } },
      required: ["titulo", "contenido", "etiquetas"], additionalProperties: false
    },
    summarize: (input) => `Guardar el informe “${input.titulo}” en conocimiento`,
    run: async ({ db, organizationId }, input) => {
      const document = await knowledge.createDocument(db, organizationId, { title: input.titulo, content: input.contenido, tags: ["agente", ...input.etiquetas] });
      return { ok: true, documento: document.id };
    }
  })
} satisfies Record<string, AgentTool>;

export type ToolName = keyof typeof toolCatalog;
export const toolNames = Object.keys(toolCatalog) as ToolName[];

const areaDefaults: Record<string, ToolName[]> = {
  operaciones: ["resumen_empresa", "estado_proyectos", "resumen_finanzas", "buscar_leads", "buscar_conocimiento", "crear_tarea", "crear_documento"],
  ventas: ["buscar_leads", "buscar_conocimiento", "registrar_actividad_lead", "actualizar_etapa_lead"],
  proyectos: ["estado_proyectos", "buscar_conocimiento", "crear_tarea"],
  finanzas: ["resumen_finanzas", "buscar_conocimiento", "crear_documento"],
  personal: ["estado_proyectos", "buscar_conocimiento", "crear_tarea"],
  inteligencia: ["resumen_empresa", "resumen_finanzas", "buscar_leads", "estado_proyectos", "buscar_conocimiento", "crear_documento"],
  calidad: ["registro_auditoria", "resumen_empresa", "buscar_conocimiento", "crear_documento"]
};

const normalize = (value: string) => value.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase().trim();

/** Herramientas del agente: las que nombra explícitamente en `tools` más las de su área. */
export function toolsForAgent(agent: { area: string; tools: string[] }): AgentTool[] {
  const explicit = agent.tools.filter((name): name is ToolName => name in toolCatalog);
  const byArea = areaDefaults[normalize(agent.area)] ?? ["resumen_empresa", "buscar_conocimiento"];
  return [...new Set<ToolName>([...explicit, ...byArea])].map((name) => toolCatalog[name]);
}

/** Resultado en texto para devolver al modelo, recortado para no inflar el contexto. */
/** Quita las etiquetas con las que se delimitan datos externos, para que un texto no pueda "cerrar" el bloque y hablarle al modelo. */
export const untrusted = (text: string) => text.replace(/<\/?\s*(datos_externos|resultado_herramienta)\s*>/gi, "");

/** Resultado de una herramienta, delimitado como datos (lo que contiene lo escribieron personas o sistemas externos). */
export function serializeResult(result: unknown) {
  const raw = JSON.stringify(result);
  const text = raw.length > MAX_RESULT_CHARS ? `${raw.slice(0, MAX_RESULT_CHARS)}… [resultado recortado]` : raw;
  return `<resultado_herramienta>\n${untrusted(text)}\n</resultado_herramienta>`;
}
