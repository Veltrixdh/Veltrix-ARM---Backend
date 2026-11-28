import { sql, type SQL } from "drizzle-orm";
import { z } from "zod";
import { HttpError } from "../../../presentation/http/http.js";

/** Paginación por desplazamiento. Ninguna lista de la API devuelve más de MAX_LIMIT filas por solicitud. */
export const DEFAULT_LIMIT = 50;
export const MAX_LIMIT = 500;
export type PageParams = { limit: number; offset: number };
export type PageInfo = PageParams & { total: number; hasMore: boolean };

const schema = z.object({
  limit: z.coerce.number().int().min(1).max(MAX_LIMIT).default(DEFAULT_LIMIT),
  offset: z.coerce.number().int().min(0).max(1_000_000).default(0)
});

/** Lee `limit` y `offset` de la URL; rechaza valores fuera de rango con 400. */
export function pageParams(url: URL): PageParams {
  const parsed = schema.safeParse({ limit: url.searchParams.get("limit") ?? undefined, offset: url.searchParams.get("offset") ?? undefined });
  if (!parsed.success) throw new HttpError(400, "Parámetros de paginación inválidos", { fields: parsed.error.issues.map((issue) => ({ field: issue.path.join("."), message: issue.message })) });
  return parsed.data;
}

export const pageInfo = (params: PageParams, returned: number, total: number): PageInfo => ({ ...params, total, hasMore: params.offset + returned < total });
export const firstPage = (limit = DEFAULT_LIMIT): PageParams => ({ limit, offset: 0 });

/** Texto de búsqueda de la URL (`q`), recortado; undefined si viene vacío. */
export const searchParam = (url: URL) => url.searchParams.get("q")?.trim().slice(0, 200) || undefined;
/** Patrón ILIKE con los comodines escapados. */
/**
 * Búsqueda parcial sobre una expresión de texto. Cada expresión usada aquí tiene un índice de trigramas
 * (pg_trgm, migración 0006) con exactamente la misma forma; si cambias una, cambia también su índice.
 */
export const textMatches = (expression: SQL, term: string) => sql`${expression} ilike ${likePattern(term)}`;
export const likePattern = (term: string) => `%${term.replace(/[\\%_]/g, (char) => `\\${char}`)}%`;
