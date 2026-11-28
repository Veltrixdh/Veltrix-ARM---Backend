/**
 * Caché en memoria con vencimiento, por organización. Cada copia de la API tiene la suya:
 * los cambios hechos en esta copia la limpian al instante y los de otras copias se notan al vencer (TTL corto).
 * Si se piden dos veces lo mismo mientras se calcula, ambas esperan el mismo resultado.
 */
export class OrgCache<T> {
  private readonly entries = new Map<string, { value: Promise<T>; until: number; org: string }>();
  constructor(private readonly ttlMs: number, private readonly max = 5000) {}

  get(org: string, key: string, compute: () => Promise<T>, now = Date.now()): Promise<T> {
    const id = `${org}|${key}`;
    const hit = this.entries.get(id);
    if (hit && hit.until > now) return hit.value;
    if (this.entries.size >= this.max) this.entries.clear();
    // Las consultas de Drizzle se ejecutan en cada `then`; se fija el resultado para no repetirla (ni usar una transacción ya cerrada).
    const value = Promise.resolve(compute());
    this.entries.set(id, { value, until: now + this.ttlMs, org });
    value.catch(() => this.entries.delete(id));
    return value;
  }

  invalidate(org: string) { for (const [id, entry] of this.entries) if (entry.org === org) this.entries.delete(id); }
}

const caches: OrgCache<unknown>[] = [];
export function orgCache<T>(ttlMs: number) { const cache = new OrgCache<T>(ttlMs); caches.push(cache as OrgCache<unknown>); return cache; }
// Con varias copias, el cambio se avisa a las demás (bus.ts) para que no sirvan datos viejos hasta que venza el TTL.
let broadcast: ((org: string) => void) | undefined;
export function setCacheBroadcast(send: ((org: string) => void) | undefined) { broadcast = send; }
/** Aplica un aviso que llegó de otra copia (sin volver a avisarlo). */
export function applyCacheBroadcast(org: string) { for (const cache of caches) cache.invalidate(org); }
/** Se llama después de cualquier cambio en una organización. */
export function invalidateOrganization(org: string) { applyCacheBroadcast(org); broadcast?.(org); }
