import { z } from "zod";

// Mensajes de validación por defecto en español (los propios de cada campo tienen prioridad).
z.config(z.locales.es());

const text = (max: number, min = 1) => z.string().trim().min(min, "Es obligatorio").max(max, `Máximo ${max} caracteres`);
const email = z.string().trim().toLowerCase().max(254).email("Correo inválido");
const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, "Usa el formato AAAA-MM-DD");
const stringList = (maxItems: number, maxLength = 80) => z.array(text(maxLength)).max(maxItems);

export const loginSchema = z.object({ email, password: z.string().min(1, "Es obligatorio").max(200) });

export const passwordSchema = z.string()
  .min(12, "Mínimo 12 caracteres")
  .max(200)
  .refine((value) => /[a-záéíóúñ]/i.test(value) && /\d/.test(value), "Debe incluir letras y números");

/** Casillas que la persona marca a mano (nunca vienen marcadas): autorización de datos y términos. */
const consentFields = {
  acceptTerms: z.literal(true, "Debes aceptar los términos y condiciones"),
  acceptPrivacy: z.literal(true, "Debes autorizar el tratamiento de tus datos personales")
};
export const registerSchema = z.object({ name: text(80, 2), email, password: passwordSchema, ...consentFields });

export const googleAuthSchema = z.object({
  code: z.string().min(1, "El código de Google es requerido"),
  redirectUri: z.string().url().optional()
});

export const recoverySchema = z.object({ email });

export const financeEntrySchema = z.object({
  description: text(200),
  amount: z.number().finite().positive("Debe ser mayor que cero").max(1e13),
  source: z.enum(["confirmed", "estimated", "projected"]),
  date: isoDate.optional(),
  category: text(80).optional()
});

export const createAgentSchema = z.object({
  name: text(80),
  area: text(60),
  objective: text(500),
  autonomy: z.enum(["suggest", "approval_required", "supervised", "automatic"]).optional(),
  tools: stringList(30).optional(),
  sources: stringList(30, 200).optional()
});

export const agentRunSchema = z.object({ input: text(4000) });
export const automationTriggerSchema = z.object({ payload: z.record(z.string().max(80), z.union([z.string().max(2000), z.number().finite(), z.boolean(), z.null()])).refine((value) => Object.keys(value).length <= 50, "Máximo 50 campos").default({}) });

export const createAutomationSchema = z.object({
  name: text(120),
  trigger: text(80),
  action: text(200),
  conditions: stringList(20, 200).default([]),
  requiresApproval: z.boolean().default(false),
  schedule: text(80).optional(),
  retries: z.number().int().min(0).max(10).default(2)
});

export const scenarioSchema = z.object({
  conversionRate: z.number().finite().min(0).max(1e6),
  averageDeal: z.number().finite().min(0).max(1e13),
  monthlyExpenses: z.number().finite().min(0).max(1e13),
  extraHiringCost: z.number().finite().min(0).max(1e13).default(0)
});

export const integrationUpdateSchema = z.object({
  endpoint: z.string().trim().url("URL inválida").max(500)
    .refine((value) => value.startsWith("https://"), "La URL debe usar https://").optional(),
  accountLabel: text(120).optional()
});

export const createLeadSchema = z.object({
  name: text(120),
  email,
  company: text(160),
  source: text(80),
  campaign: text(120).optional(),
  customFields: z.record(z.string().max(60), z.string().max(500)).refine((value) => Object.keys(value).length <= 30, "Máximo 30 campos").optional()
});

export const fromOpportunitySchema = z.object({ opportunityId: text(80) });

// ── Etapa 2: edición, miembros y recuperación ───────────────────────────
const nonEmpty = <T extends z.ZodRawShape>(shape: T) => z.object(shape).partial().refine((value) => Object.values(value).some((item) => item !== undefined), "Envía al menos un campo para actualizar");
const token = z.string().trim().min(20, "Enlace inválido").max(200);

export const recoveryConfirmSchema = z.object({ token, password: passwordSchema });
export const acceptInvitationSchema = z.object({ token, name: text(80, 2), password: passwordSchema, ...consentFields });
export const verifyEmailSchema = z.object({ token });
const otp = z.string().trim().min(6, "Código inválido").max(20, "Código inválido");
export const mfaCodeSchema = z.object({ code: otp });
export const mfaLoginSchema = z.object({ challenge: token, code: otp });
export const mfaDisableSchema = z.object({ password: z.string().min(1, "Es obligatorio").max(200), code: otp });
export const subjectQuerySchema = z.object({ email, name: z.string().trim().min(2).max(120).optional() });
export const subjectEraseSchema = subjectQuerySchema.extend({ confirm: z.literal(true) });
export const changePasswordSchema = z.object({ currentPassword: z.string().min(1, "Es obligatorio").max(200), newPassword: passwordSchema });
export const confirmPasswordSchema = z.object({ password: z.string().min(1, "Es obligatorio").max(200) });
export const invitationSchema = z.object({ email, role: z.enum(["admin", "director", "finance", "sales", "operations", "reader"]) });
export const memberRoleSchema = z.object({ role: z.enum(["owner", "admin", "director", "finance", "sales", "operations", "reader"]) });
export const organizationUpdateSchema = z.object({ name: text(120, 2) });

export const updateLeadSchema = nonEmpty({
  name: text(120), email, company: text(160), source: text(80), campaign: text(120),
  stage: z.enum(["new", "qualified", "contacted", "proposal", "won", "lost"]), nextAction: text(200), tags: stringList(20, 40)
});
export const activitySchema = z.object({ type: z.enum(["email", "call", "note"]), body: text(2000) });
export const updateOpportunitySchema = nonEmpty({
  name: text(160), stage: z.enum(["discovery", "proposal", "negotiation", "won", "lost"]),
  value: z.number().finite().min(0).max(1e13), probability: z.number().int().min(0).max(100), lossReason: text(300)
});

const projectStatus = z.enum(["planning", "active", "blocked", "completed"]);
export const createProjectSchema = z.object({ name: text(160), clientName: text(160), dueDate: isoDate.optional(), status: projectStatus.optional() });
export const updateProjectSchema = nonEmpty({ name: text(160), clientName: text(160), dueDate: isoDate, status: projectStatus });
const taskFields = { title: text(200), status: z.enum(["todo", "in_progress", "review", "done"]), priority: z.enum(["low", "medium", "high"]), assigneeId: text(80).nullable(), dueDate: isoDate.nullable() };
export const createTaskSchema = z.object(taskFields).partial().required({ title: true });
export const updateTaskSchema = nonEmpty(taskFields);

export const updateFinanceEntrySchema = nonEmpty({
  description: text(200), amount: z.number().finite().positive("Debe ser mayor que cero").max(1e13),
  source: z.enum(["confirmed", "estimated", "projected"]), date: isoDate, category: text(80), clientName: text(160), vendor: text(160)
});
const invoiceStatus = z.enum(["draft", "sent", "paid", "overdue"]);
export const createInvoiceSchema = z.object({ clientName: text(160), amount: z.number().finite().positive().max(1e13), dueDate: isoDate, status: invoiceStatus.optional() });
export const updateInvoiceSchema = nonEmpty({ clientName: text(160), amount: z.number().finite().positive().max(1e13), dueDate: isoDate, status: invoiceStatus });

export const updateAgentSchema = nonEmpty({
  name: text(80), area: text(60), objective: text(500), status: z.enum(["active", "paused", "review", "error"]),
  autonomy: z.enum(["suggest", "approval_required", "supervised", "automatic"]), tools: stringList(30), sources: stringList(30, 200)
});
export const updateAutomationSchema = nonEmpty({
  name: text(120), trigger: text(80), action: text(200), conditions: stringList(20, 200), requiresApproval: z.boolean(),
  schedule: text(80), retries: z.number().int().min(0).max(10), paused: z.boolean()
});

export const documentSchema = z.object({ title: text(200), content: text(50_000), tags: stringList(20, 40).optional() });
export const updateDocumentSchema = nonEmpty({ title: text(200), content: text(50_000), tags: stringList(20, 40) });
const isoDateTime = z.string().datetime({ offset: true, message: "Usa fecha y hora ISO 8601" });
export const meetingSchema = z.object({ title: text(200), startsAt: isoDateTime, participants: stringList(50, 120).optional(), notes: z.string().max(20_000).optional(), decisions: stringList(50, 500).optional() });
export const updateMeetingSchema = nonEmpty({ title: text(200), startsAt: isoDateTime, participants: stringList(50, 120), notes: z.string().max(20_000), decisions: stringList(50, 500) });
export const clientModulesSchema = z.object({ modules: z.array(z.enum(["agents", "crm", "finance", "projects", "automation", "knowledge", "reports", "integrations"])).max(20) });
