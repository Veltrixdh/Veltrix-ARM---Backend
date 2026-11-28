-- Búsqueda de texto completo con el vector guardado: calcular to_tsvector en cada consulta era lento
-- (unos 0,2 ms por documento, 670 ms para contar 3.000 documentos). Ver db/schema.ts.
DROP INDEX IF EXISTS "knowledge_fts_idx";--> statement-breakpoint
ALTER TABLE "knowledge_documents" ADD COLUMN IF NOT EXISTS "search_vector" tsvector GENERATED ALWAYS AS (to_tsvector('spanish', "title" || ' ' || "content")) STORED;--> statement-breakpoint
CREATE INDEX IF NOT EXISTS "knowledge_search_idx" ON "knowledge_documents" USING gin ("search_vector");
