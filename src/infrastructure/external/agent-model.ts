import Anthropic from "@anthropic-ai/sdk";
import type { AgentTool } from "../../core/domain/agents/agent-tools.js";

/**
 * Capa del modelo. El ciclo del agente (agent-runtime.ts) habla con esta interfaz y no sabe
 * si detrás está Claude o el modo simulado, así que ambos recorren exactamente el mismo camino:
 * herramientas, aprobaciones, pasos y resultado.
 */
export type Block = { type: string; [key: string]: unknown };
export type Message = { role: "user" | "assistant"; content: string | Block[] };
export type ModelRequest = { system: string; tools: AgentTool[]; messages: Message[] };
export type ModelResponse = {
  content: Block[];
  stop_reason: string | null;
  stop_details?: { category?: string | null; explanation?: string | null } | null;
  usage: { input_tokens: number; output_tokens: number };
  model: string;
};
export interface AgentModel {
  mode: "claude" | "simulado";
  model: string;
  create(request: ModelRequest): Promise<ModelResponse>;
}

/** Error del proveedor ya traducido a un mensaje para el usuario. */
export class ModelError extends Error {
  constructor(message: string, readonly retryable = false) { super(message); }
}

export type ClaudeOptions = { apiKey: string; model: string; effort: "low" | "medium" | "high" | "xhigh" | "max"; maxTokens: number };

/**
 * Claude por la API de Mensajes, con el ciclo de herramientas en nuestro servidor:
 * las herramientas tocan la base de datos de la organización y las aprobaciones pausan
 * una ejecución entre peticiones HTTP, así que el ciclo tiene que vivir aquí.
 * - Herramientas `strict: true`: la entrada siempre cumple el esquema.
 * - `fallbacks: "default"`: si el modelo declina por política, la API reintenta en el modelo recomendado.
 * - El razonamiento está siempre activo en este modelo; la profundidad se controla con `effort`.
 */
export function claudeModel(options: ClaudeOptions): AgentModel {
  const client = new Anthropic({ apiKey: options.apiKey, maxRetries: 2, timeout: 10 * 60_000 });
  return {
    mode: "claude",
    model: options.model,
    async create({ system, tools, messages }) {
      try {
        const stream = client.beta.messages.stream({
          model: options.model,
          max_tokens: options.maxTokens,
          betas: ["server-side-fallback-2026-07-01"],
          fallbacks: "default",
          output_config: { effort: options.effort },
          system,
          tools: tools.map((tool) => ({ name: tool.name, description: tool.description, strict: true, input_schema: tool.input_schema })),
          tool_choice: { type: "auto" },
          messages: messages as Anthropic.Beta.BetaMessageParam[]
        });
        const response = await stream.finalMessage();
        return {
          content: response.content as unknown as Block[],
          stop_reason: response.stop_reason,
          stop_details: response.stop_details,
          usage: { input_tokens: response.usage.input_tokens, output_tokens: response.usage.output_tokens },
          model: response.model
        };
      } catch (error) {
        if (error instanceof Anthropic.AuthenticationError) throw new ModelError("La clave de Anthropic no es válida. Revisa ANTHROPIC_API_KEY.");
        if (error instanceof Anthropic.PermissionDeniedError) throw new ModelError("La clave de Anthropic no tiene permiso para usar este modelo.");
        if (error instanceof Anthropic.RateLimitError) throw new ModelError("Se alcanzó el límite de uso de Anthropic. Intenta de nuevo en unos minutos.", true);
        if (error instanceof Anthropic.BadRequestError) throw new ModelError(`Anthropic rechazó la petición: ${error.message}`);
        if (error instanceof Anthropic.APIConnectionError) throw new ModelError("No se pudo conectar con Anthropic. Revisa la salida a internet del servidor.", true);
        if (error instanceof Anthropic.APIError) throw new ModelError(`Error de Anthropic (${error.status ?? "sin estado"}): ${error.message}`, (error.status ?? 500) >= 500);
        throw error;
      }
    }
  };
}

// ── Modo simulado ────────────────────────────────────────────────────────
// Sin clave de Anthropic, el agente sigue un plan fijo y verificable: consulta datos reales
// con sus herramientas de lectura, propone como mucho una acción si el pedido la menciona,
// y redacta un resumen con las cifras que obtuvo. Sirve para demos, pruebas y desarrollo.

const cop = new Intl.NumberFormat("es-CO", { style: "currency", currency: "COP", notation: "compact", maximumFractionDigits: 1 });
const normalize = (value: string) => value.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase();

const readPreference: [RegExp, string][] = [
  [/lead|venta|cliente|comercial|embudo|pipeline/, "buscar_leads"],
  [/finanz|gasto|ingreso|factura|caja|dinero|cobr/, "resumen_finanzas"],
  [/proyect|tarea|entrega|equipo|carga|retras/, "estado_proyectos"],
  [/segur|auditor|permiso|riesgo|acceso/, "registro_auditoria"],
  [/politica|guia|documento|acuerdo|reunion|conocimiento/, "buscar_conocimiento"]
];
const actionWords = /\b(crea|crear|registra|registrar|guarda|guardar|mueve|mover|anota|anotar|programa|agenda|informe|reporte)\b/;

const toolUse = (name: string, input: Record<string, unknown>, index: number): Block => ({ type: "tool_use", id: `toolu_sim_${Date.now().toString(36)}_${index}`, name, input });

function defaultInput(name: string, request: string): Record<string, unknown> {
  switch (name) {
    case "buscar_leads": return { etapa: "todas", texto: "", limite: 10 };
    case "registro_auditoria": return { limite: 20 };
    case "buscar_conocimiento": {
      const word = normalize(request).split(/[^a-z0-9]+/).find((term) => term.length > 5) ?? "agentes";
      return { consulta: word };
    }
    default: return {};
  }
}

type ToolResults = Map<string, any>;

function collectResults(messages: Message[]): ToolResults {
  const names = new Map<string, string>();
  const results: ToolResults = new Map();
  for (const message of messages) {
    if (typeof message.content === "string") continue;
    for (const block of message.content) {
      if (block.type === "tool_use") names.set(String(block.id), String(block.name));
      if (block.type === "tool_result") {
        const name = names.get(String(block.tool_use_id));
        if (!name) continue;
        const raw = (typeof block.content === "string" ? block.content : "").replace(/^<resultado_herramienta>\n|\n<\/resultado_herramienta>$/g, "");
        try { results.set(name, block.is_error ? { error: raw } : JSON.parse(raw)); } catch { results.set(name, { texto: raw }); }
      }
    }
  }
  return results;
}

function proposeAction(available: Set<string>, request: string, results: ToolResults): Block | undefined {
  const text = normalize(request);
  if (!actionWords.test(text)) return undefined;
  const topLead = results.get("buscar_leads")?.leads?.[0];
  const firstProject = results.get("estado_proyectos")?.proyectos?.find((project: any) => project.estado !== "completed");
  if (/lead|seguimiento|cliente/.test(text) && topLead && available.has("registrar_actividad_lead"))
    return toolUse("registrar_actividad_lead", { lead_id: topLead.id, tipo: "note", nota: `Seguimiento sugerido: contactar a ${topLead.nombre} (${topLead.empresa}), puntuación ${topLead.puntuacion}.` }, 9);
  if (/tarea|proyecto|entrega/.test(text) && firstProject && available.has("crear_tarea"))
    return toolUse("crear_tarea", { proyecto_id: firstProject.id, titulo: `Revisar avance de ${firstProject.nombre}`, prioridad: firstProject.atrasado ? "high" : "medium", vence: "" }, 9);
  if (available.has("crear_documento"))
    return toolUse("crear_documento", { titulo: `Informe automático · ${new Date().toISOString().slice(0, 10)}`, contenido: summarize(results).join("\n"), etiquetas: ["informe"] }, 9);
  return undefined;
}

function summarize(results: ToolResults): string[] {
  const lines: string[] = [];
  const company = results.get("resumen_empresa");
  if (company?.metricas) {
    lines.push(`- Ingresos confirmados (30 días): ${cop.format(company.metricas.revenue.value)}; pipeline abierto: ${cop.format(company.metricas.pipeline.value)}; salud operativa: ${company.metricas.operationalHealth.value}%.`);
    if (company.atencion?.length) lines.push(`- Requieren atención: ${company.atencion.slice(0, 3).map((item: any) => item.title).join("; ")}.`);
  }
  const leads = results.get("buscar_leads");
  if (leads?.leads) lines.push(leads.leads.length
    ? `- ${leads.total} leads revisados. Los más prometedores: ${leads.leads.slice(0, 3).map((lead: any) => `${lead.nombre} (${lead.empresa}, ${lead.puntuacion} pts)`).join(", ")}.`
    : "- No hay leads que coincidan con la búsqueda.");
  const money = results.get("resumen_finanzas");
  if (money?.resumen) {
    const overdue = (money.facturasPendientes ?? []).filter((invoice: any) => invoice.vencida);
    lines.push(`- Flujo de caja confirmado: ${cop.format(money.resumen.cashFlow)}; utilidad proyectada: ${cop.format(money.resumen.projectedProfit)}.`);
    lines.push(overdue.length ? `- ${overdue.length} factura(s) vencida(s) por ${cop.format(overdue.reduce((total: number, invoice: any) => total + invoice.monto, 0))}.` : "- No hay facturas vencidas.");
  }
  const work = results.get("estado_proyectos");
  if (work?.proyectos) {
    const late = work.proyectos.filter((project: any) => project.atrasado);
    lines.push(`- ${work.proyectos.length} proyecto(s); ${late.length ? `atrasados: ${late.map((project: any) => project.nombre).join(", ")}` : "ninguno atrasado"}.`);
    const busy = (work.equipo ?? []).filter((member: any) => member.disponibilidad < 30);
    if (busy.length) lines.push(`- Personas con poca disponibilidad: ${busy.map((member: any) => member.nombre).join(", ")}.`);
  }
  const audit = results.get("registro_auditoria");
  if (audit?.eventos) lines.push(`- ${audit.eventos.length} eventos de auditoría recientes revisados.`);
  const docs = results.get("buscar_conocimiento");
  if (docs?.resultados) lines.push(docs.resultados.length ? `- Referencia interna: “${docs.resultados[0].titulo}”.` : "- No encontré documentos internos relacionados.");
  return lines;
}

export function simulatedModel(): AgentModel {
  return {
    mode: "simulado",
    model: "simulado",
    async create({ tools, messages }) {
      const request = typeof messages[0]?.content === "string" ? messages[0].content : "";
      const available = new Set(tools.map((tool) => tool.name));
      const assistantTurns = messages.filter((message) => message.role === "assistant").length;
      const results = collectResults(messages);
      const usage = { input_tokens: 0, output_tokens: 0 };

      if (assistantTurns === 0) {
        const text = normalize(request);
        const reads = tools.filter((tool) => !tool.write).map((tool) => tool.name);
        const preferred = readPreference.filter(([pattern, name]) => pattern.test(text) && available.has(name)).map(([, name]) => name);
        const chosen = [...new Set([...preferred, ...reads])].slice(0, 2);
        if (chosen.length) return { content: chosen.map((name, index) => toolUse(name, defaultInput(name, request), index)), stop_reason: "tool_use", usage, model: "simulado" };
      }
      if (assistantTurns === 1) {
        const action = proposeAction(available, request, results);
        if (action) return { content: [action], stop_reason: "tool_use", usage, model: "simulado" };
      }
      const lines = summarize(results);
      const actionResult = [...results.entries()].find(([name]) => ["registrar_actividad_lead", "crear_tarea", "crear_documento", "actualizar_etapa_lead"].includes(name));
      const outcome = actionResult ? (actionResult[1]?.ok ? "La acción propuesta se ejecutó." : actionResult[1]?.error ? `La acción propuesta no se ejecutó: ${String(actionResult[1].error).slice(0, 160)}` : "") : "";
      const text = [
        "**Resumen**",
        lines.length ? lines.join("\n") : "- No encontré datos suficientes para este pedido.",
        outcome,
        "",
        "Modo simulado: configura ANTHROPIC_API_KEY para que el agente razone con Claude."
      ].filter((line) => line !== "").join("\n");
      return { content: [{ type: "text", text }], stop_reason: "end_turn", usage, model: "simulado" };
    }
  };
}
