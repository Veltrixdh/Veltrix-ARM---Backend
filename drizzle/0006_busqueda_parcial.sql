-- Índices de trigramas para la búsqueda parcial (ilike '%texto%') de las listas. Sin ellos, cada búsqueda
-- recorría todas las filas de la organización (unos 25 ms por consulta con 20.000 leads, creciendo con el volumen).
-- Las expresiones deben coincidir exactamente con las de textMatches(...) en crm.ts, finance.ts y projects.ts.
CREATE EXTENSION IF NOT EXISTS pg_trgm;--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "leads_search_trgm_idx" ON "leads" USING gin (("name" || ' ' || "company" || ' ' || "email") gin_trgm_ops);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "opportunities_search_trgm_idx" ON "opportunities" USING gin ("name" gin_trgm_ops);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "incomes_search_trgm_idx" ON "incomes" USING gin (("description" || ' ' || coalesce("client_name", '')) gin_trgm_ops);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "expenses_search_trgm_idx" ON "expenses" USING gin (("description" || ' ' || "category" || ' ' || coalesce("vendor", '')) gin_trgm_ops);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "invoices_search_trgm_idx" ON "invoices" USING gin ("client_name" gin_trgm_ops);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "projects_search_trgm_idx" ON "projects" USING gin (("name" || ' ' || "client_name") gin_trgm_ops);
