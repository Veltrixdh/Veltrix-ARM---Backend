# Veltrix Suite - Backend (Spring Boot 3 + Spring Security 6)

Backend oficial de **Veltrix Suite**, desarrollado en **Java 21** con **Spring Boot 3.3.5**, **Spring Security 6**, **JPA/Hibernate** y soporte para **PostgreSQL / H2 in-memory**.

## Características

- **Spring Security 6**: Filtros de autenticación JWT (`JwtAuthenticationFilter`), BCrypt Password Encoder, control de sesiones stateless y protección RBAC.
- **Módulos y Controladores REST**:
  - `AuthController`: Registro con validaciones avanzadas, Login con JWT, Google OAuth, MFA, perfil `/me` y cierre de sesión.
  - `DashboardController`: Métricas institucionales, flujo de caja, resumen de operaciones e IA.
  - `FinanceController`: Tesorería, ingresos, egresos y balances.
  - `CrmController`: Leads, prospectos y pipeline de oportunidades.
  - `ProjectController`: Gestión de proyectos y asignaciones.
  - `AgentController`: Estado y orquestación de agentes autónomos.
  - `KnowledgeMeetingController`: Base de conocimiento vectorial y reuniones.
  - `SecurityAuditController`: Logs de auditoría, trazabilidad y sesiones activas.
  - `RutaController`: Mapa de rutas elegantes para el frontend.
  - `HealthController`: Monitoreo de estado del sistema.
- **Base de Datos**: PostgreSQL para producción, con H2 en memoria automático para desarrollo inmediato (`/h2-console`).

## Requisitos

- **Java**: 21 LTS
- **Maven**: 3.9+

## Compilación y Ejecución

```bash
# Compilar
mvn clean package -DskipTests

# Ejecutar
mvn spring-boot:run
```

El servidor iniciará por defecto en `http://localhost:4000`.
