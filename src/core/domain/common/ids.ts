import { randomUUID } from "node:crypto";

/** Identificador único e impredecible con prefijo legible (p. ej. `lead_3f2a…`). */
export function newId(prefix: string): string {
  return `${prefix}_${randomUUID().replace(/-/g, "")}`;
}
