import { eq } from "drizzle-orm";
import type { Db } from "../../../infrastructure/db/client.js";
import { findInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { integrations } from "../../../infrastructure/db/schema.js";

export type IntegrationKind = "api" | "webhook" | "whatsapp" | "email" | "calendar" | "excel" | "csv";
export type IntegrationStatus = "connected" | "disconnected" | "error" | "pending_configuration";
type IntegrationRow = typeof integrations.$inferSelect;
export type Integration = { id: string; organizationId: string; kind: IntegrationKind; name: string; status: IntegrationStatus; lastCheckedAt?: string; config: { endpoint?: string; accountLabel?: string; secretConfigured: boolean } };

export const chatbotContract = { version: "v1", status: "reserved", conversations: "conversationId", leadSource: "source", intent: "detectedIntent", humanHandoff: "handoffRequested", crmLink: "contactId/opportunityId" } as const;

/** Forma pública: nunca expone secretos, solo si están configurados. */
export function safeIntegration(row: IntegrationRow): Integration {
  return { id: row.id, organizationId: row.organizationId, kind: row.kind, name: row.name, status: row.status, lastCheckedAt: row.lastCheckedAt ?? undefined,
    config: { endpoint: row.endpoint ?? undefined, accountLabel: row.accountLabel ?? undefined, secretConfigured: row.secretConfigured } };
}

const notFound = "Integración no encontrada";

export async function listIntegrations(db: Db, organizationId: string) {
  return (await db.select().from(integrations).where(eq(integrations.organizationId, organizationId)).orderBy(integrations.name)).map(safeIntegration);
}

export async function getIntegration(db: Db, organizationId: string, id: string) {
  return safeIntegration(await findInOrg(db, integrations, organizationId, id, notFound));
}

export async function configureIntegration(db: Db, organizationId: string, id: string, input: { endpoint?: string; accountLabel?: string }) {
  return safeIntegration(await updateInOrg(db, integrations, organizationId, id, { ...input, status: "connected", lastCheckedAt: new Date().toISOString() }, notFound));
}

export async function disconnectIntegration(db: Db, organizationId: string, id: string) {
  return safeIntegration(await updateInOrg(db, integrations, organizationId, id, { status: "disconnected", endpoint: null, accountLabel: null, secretConfigured: false, lastCheckedAt: new Date().toISOString() }, notFound));
}
