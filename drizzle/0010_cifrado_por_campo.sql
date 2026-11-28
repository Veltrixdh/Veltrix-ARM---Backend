-- La conversación de los agentes pasa a guardarse cifrada (texto). Lo que ya existe queda como JSON en claro
-- y el mantenimiento lo cifra por tandas (field-encryption.ts).
ALTER TABLE "agent_runs" ALTER COLUMN "transcript" DROP DEFAULT;--> statement-breakpoint
ALTER TABLE "agent_runs" ALTER COLUMN "transcript" SET DATA TYPE text USING "transcript"::text;--> statement-breakpoint
ALTER TABLE "agent_runs" ALTER COLUMN "transcript" SET DEFAULT '[]';
