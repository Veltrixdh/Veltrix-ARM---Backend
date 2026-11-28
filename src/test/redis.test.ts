import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { connectRedis, useRedis, type SharedRedis } from "../redis.js";
import { RequestLimiter, SharedRateLimiter } from "../rate-limit.js";
import type { Db } from "../db/client.js";

// Necesita un Redis de verdad: REDIS_TEST_URL=redis://localhost:6379 (en la CI lo levanta un servicio).
const url = process.env.REDIS_TEST_URL;
const prefix = `veltrix-test-${process.pid}-${Date.now()}:`;
let a: SharedRedis, b: SharedRedis;

describe.skipIf(!url)("Redis compartido entre copias", () => {
  beforeAll(async () => { a = await connectRedis(url!, prefix); b = await connectRedis(url!, prefix); });
  afterAll(async () => { useRedis(undefined); await a?.close(); await b?.close(); });

  it("cuenta los intentos de todas las copias en un solo contador con vencimiento", async () => {
    for (let i = 0; i < 3; i++) await a.hit("ip:1.2.3.4", 60_000);
    const fromB = await b.hit("ip:1.2.3.4", 60_000);
    expect(fromB.count).toBe(4);
    expect(fromB.ttlMs).toBeGreaterThan(50_000);
    expect((await a.peek("ip:1.2.3.4"))?.count).toBe(4);
    await b.del("ip:1.2.3.4");
    expect(await a.peek("ip:1.2.3.4")).toBeNull();
  });

  it("los limitadores usan Redis cuando está configurado", async () => {
    useRedis(a);
    const perMinute = new RequestLimiter("prueba", 60);
    let allowed = 0;
    for (let i = 0; i < 65; i++) if ((await perMinute.hit("persona")).allowed) allowed++;
    expect(allowed).toBe(60);
    const login = new SharedRateLimiter("login-prueba", 2, 60_000);
    const db = {} as Db; // con Redis no toca la base
    await login.hit(db, "x"); await login.hit(db, "x");
    expect((await login.check(db, "x")).blocked).toBe(true);
    await login.reset(db, "x");
    expect((await login.check(db, "x")).blocked).toBe(false);
  });

  it("los avisos de una copia llegan a la otra", async () => {
    const received: string[] = [];
    await b.subscribe("prueba", (payload) => received.push(payload));
    await a.publish("prueba", "user_123");
    for (let i = 0; i < 40 && !received.length; i++) await new Promise((r) => setTimeout(r, 25));
    expect(received).toEqual(["user_123"]);
  });

  it("marca lecturas recientes con vencimiento", async () => {
    await a.mark("rw:persona", 200);
    expect(await b.has("rw:persona")).toBe(true);
    await new Promise((r) => setTimeout(r, 300));
    expect(await b.has("rw:persona")).toBe(false);
  });
});
