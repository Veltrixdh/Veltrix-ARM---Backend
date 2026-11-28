DROP INDEX "knowledge_org_idx";--> statement-breakpoint
DROP INDEX "meetings_org_idx";--> statement-breakpoint
CREATE INDEX "invoices_org_due_idx" ON "invoices" USING btree ("organization_id","due_date");--> statement-breakpoint
CREATE INDEX "leads_org_created_idx" ON "leads" USING btree ("organization_id","created_at");--> statement-breakpoint
CREATE INDEX "opportunities_org_created_idx" ON "opportunities" USING btree ("organization_id","created_at");--> statement-breakpoint
CREATE INDEX "projects_org_created_idx" ON "projects" USING btree ("organization_id","created_at");--> statement-breakpoint
CREATE INDEX "knowledge_org_idx" ON "knowledge_documents" USING btree ("organization_id","updated_at");--> statement-breakpoint
CREATE INDEX "meetings_org_idx" ON "meetings" USING btree ("organization_id","starts_at");