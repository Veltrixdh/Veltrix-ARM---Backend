# Veltrix Suite - Backend API

API modular empresarial de Veltrix Suite, desarrollada en TypeScript bajo la **Arquitectura Cebolla (Onion Architecture)**.

## Características

- **Arquitectura Cebolla (Onion Architecture)**:
  - `src/core/domain/`: Entidades, políticas de seguridad y contratos de negocio.
  - `src/core/application/`: Casos de uso (Auth, Agentes, CRM, Finanzas, Automatizaciones).
  - `src/infrastructure/`: Persistencia (Drizzle ORM con PostgreSQL / Supabase), Redis caché, Mailer, Anthropic LLM y rate limiting.
  - `src/presentation/`: Servidor HTTP nativo, router centralizado y controladores.
- **Autenticación completa**: Sesiones HttpOnly, 2FA/MFA (TOTP), contraseñas seguras y **Google OAuth 2.0**.
- **Base de Datos**: PostgreSQL en Supabase con migraciones automáticas (`drizzle/`).
- **Agentes IA y Automatizaciones**: Orquestación y ejecución de herramientas con IA.

## Requisitos

- Node.js 20+
- npm 10+
- PostgreSQL (Supabase o local)

## Inicio Rápido

```bash
cp .env.example .env
npm install
npm run dev
```

## Scripts Disponibles

- `npm run dev`: Inicia el servidor de desarrollo en `http://localhost:4000` con recarga en caliente (`tsx watch`).
- `npm run build`: Compila TypeScript a `dist/`.
- `npm run start`: Ejecuta la versión compilada en producción (`dist/server.js`).
- `npm test`: Ejecuta la suite de 112 pruebas unitarias y de integración (`vitest`).
- `npm run typecheck`: Comprueba los tipos de TypeScript sin emitir archivos.
- `npm run db:push`: Sincroniza el esquema con PostgreSQL/Supabase.
- `npm run db:generate`: Genera nuevas migraciones SQL en `drizzle/`.
