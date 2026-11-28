ALTER TABLE "agent_runs" ADD COLUMN "resume" text;--> statement-breakpoint
CREATE INDEX "agent_runs_queue_idx" ON "agent_runs" USING btree ("started_at") WHERE "agent_runs"."status" = 'queued';