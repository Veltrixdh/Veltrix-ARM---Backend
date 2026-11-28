import { defineConfig } from "vitest/config";

// Cada archivo levanta su propio PostgreSQL embebido (PGlite) con migraciones y datos demo: con toda la suite
// en paralelo eso puede tardar más que los 5 s por defecto en máquinas lentas o en la CI.
export default defineConfig({ test: { testTimeout: 20_000, hookTimeout: 30_000 } });
