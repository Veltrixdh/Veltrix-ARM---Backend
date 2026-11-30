package com.veltrix.suite.service;

import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Component
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final FinanceRecordRepository financeRepository;
    private final LeadRepository leadRepository;
    private final OpportunityRepository opportunityRepository;
    private final ProjectRepository projectRepository;
    private final AgentRepository agentRepository;
    private final MeetingRepository meetingRepository;
    private final KnowledgeDocumentRepository knowledgeRepository;
    private final AuditLogRepository auditLogRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(
            UserRepository userRepository,
            FinanceRecordRepository financeRepository,
            LeadRepository leadRepository,
            OpportunityRepository opportunityRepository,
            ProjectRepository projectRepository,
            AgentRepository agentRepository,
            MeetingRepository meetingRepository,
            KnowledgeDocumentRepository knowledgeRepository,
            AuditLogRepository auditLogRepository,
            PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.financeRepository = financeRepository;
        this.leadRepository = leadRepository;
        this.opportunityRepository = opportunityRepository;
        this.projectRepository = projectRepository;
        this.agentRepository = agentRepository;
        this.meetingRepository = meetingRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.auditLogRepository = auditLogRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        seedUsers();
        seedFinance();
        seedLeadsAndOpportunities();
        seedProjects();
        seedAgents();
        seedMeetingsAndKnowledge();
        seedAuditLogs();
    }

    private void seedUsers() {
        if (userRepository.count() == 0) {
            String defaultOrgId = "org_veltrix_corp";
            String defaultOrgName = "Veltrix Technologies";

            userRepository.save(new User(
                    "usr_gustavo_admin",
                    "Gustavo Gonzalez",
                    "gustavoadolfogonzalezagudelo@gmail.com",
                    passwordEncoder.encode("admin"),
                    "admin",
                    defaultOrgId,
                    defaultOrgName
            ));

            userRepository.save(new User(
                    "usr_admin_default",
                    "Administrador Veltrix",
                    "admin@veltrix.demo",
                    passwordEncoder.encode("admin"),
                    "admin",
                    defaultOrgId,
                    defaultOrgName
            ));

            userRepository.save(new User(
                    "usr_director_default",
                    "Camila Restrepo",
                    "camila.director@veltrix.demo",
                    passwordEncoder.encode("admin"),
                    "director",
                    defaultOrgId,
                    defaultOrgName
            ));

            userRepository.save(new User(
                    "usr_sales_default",
                    "Carlos Mendoza",
                    "carlos.ventas@veltrix.demo",
                    passwordEncoder.encode("admin"),
                    "sales",
                    defaultOrgId,
                    defaultOrgName
            ));

            userRepository.save(new User(
                    "usr_finance_default",
                    "Valeria Osorio",
                    "valeria.finanzas@veltrix.demo",
                    passwordEncoder.encode("admin"),
                    "finance",
                    defaultOrgId,
                    defaultOrgName
            ));
        }
    }

    private void seedFinance() {
        if (financeRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            LocalDate today = LocalDate.now();

            financeRepository.save(new FinanceRecord("fin_1", orgId, "Implementación Atlas Enterprise · Hito 1", new BigDecimal("12850000.00"), "incomes", "confirmed", "confirmed", "Atlas Labs", "Tecnología", today.minusDays(2)));
            financeRepository.save(new FinanceRecord("fin_2", orgId, "Contrato Anual Banco Metropolitano", new BigDecimal("34500000.00"), "incomes", "confirmed", "confirmed", "Banco Metropolitano", "Financiero", today.minusDays(6)));
            financeRepository.save(new FinanceRecord("fin_3", orgId, "Soporte SLA y Consultoría Nova Seguros", new BigDecimal("6200000.00"), "incomes", "confirmed", "confirmed", "Nova Seguros", "Seguros", today.minusDays(12)));
            financeRepository.save(new FinanceRecord("fin_4", orgId, "Implementación Retail Solutions", new BigDecimal("18400000.00"), "incomes", "confirmed", "confirmed", "Retail Solutions", "Retail", today.minusDays(18)));
            financeRepository.save(new FinanceRecord("fin_5", orgId, "Infraestructura Nube AWS & Cloudflare", new BigDecimal("3450000.00"), "expenses", "confirmed", "confirmed", "AWS / Cloudflare", "Infraestructura", today.minusDays(3)));
            financeRepository.save(new FinanceRecord("fin_6", orgId, "Ciberseguridad y Auditoría SOC2 Datadog", new BigDecimal("1250000.00"), "expenses", "confirmed", "confirmed", "Datadog Security", "Seguridad", today.minusDays(8)));
            financeRepository.save(new FinanceRecord("fin_7", orgId, "Nómina y Compensación Especialistas", new BigDecimal("8900000.00"), "expenses", "confirmed", "confirmed", "Personal TI", "Operaciones", today.minusDays(20)));
            financeRepository.save(new FinanceRecord("fin_8", orgId, "Factura Pendiente Atlas Labs", new BigDecimal("15000000.00"), "invoices", "projected", "issued", "Atlas Labs", "Consultoría", today.plusDays(15)));
        }
    }

    private void seedLeadsAndOpportunities() {
        String orgId = "org_veltrix_corp";
        if (leadRepository.count() == 0) {
            leadRepository.save(new Lead("lead_1", orgId, "Mariana Torres", "mariana@atlaslabs.com", "Atlas Labs", "Web Inbound", "Q4 Enterprise"));
            leadRepository.save(new Lead("lead_2", orgId, "Gabriel Muñoz", "gabriel@orbita.co", "Órbita Estudio", "Referido", "Campaña Diseñadores"));
            leadRepository.save(new Lead("lead_3", orgId, "Carolina Ruiz", "carolina@bancometro.com", "Banco Metropolitano", "Evento Fintech", "Fintech 2026"));
        }

        if (opportunityRepository.count() == 0) {
            LocalDate today = LocalDate.now();
            opportunityRepository.save(new Opportunity("opp_1", orgId, "Expansión Comercial Norte Digital", "Norte Digital", new BigDecimal("8400000.00"), "proposal", 80, today.plusDays(8)));
            opportunityRepository.save(new Opportunity("opp_2", orgId, "Renovación de Servicio Atlas Labs", "Atlas Labs", new BigDecimal("18500000.00"), "negotiation", 90, today.plusDays(5)));
            opportunityRepository.save(new Opportunity("opp_3", orgId, "Automatización Integral Retail Corp", "Retail Solutions", new BigDecimal("24000000.00"), "proposal", 70, today.plusDays(20)));
            opportunityRepository.save(new Opportunity("opp_4", orgId, "Plataforma Financiera Finova", "Finova Capital", new BigDecimal("32000000.00"), "won", 100, today.minusDays(5)));
        }
    }

    private void seedProjects() {
        if (projectRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            LocalDate today = LocalDate.now();
            projectRepository.save(new Project("prj_1", orgId, "Operación Atlas Enterprise", "Atlas Labs", "Carlos Mendoza", 78, "active", today.plusDays(30)));
            projectRepository.save(new Project("prj_2", orgId, "Portal Corporativo Norte Digital", "Norte Digital", "Ana Torres", 92, "review", today.plusDays(10)));
            projectRepository.save(new Project("prj_3", orgId, "Migración de Datos Órbita Estudio", "Órbita Estudio", "Laura Díaz", 40, "planning", today.plusDays(60)));
            projectRepository.save(new Project("prj_4", orgId, "Integración ERP Banco Metropolitano", "Banco Metropolitano", "Andrés Silva", 60, "active", today.plusDays(45)));
        }
    }

    private void seedAgents() {
        if (agentRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            agentRepository.save(new AgentEntity("agt_1", orgId, "Director Operativo", "Operaciones", "Supervisa flujos de trabajo globales y decisiones críticas.", "supervised", "active", 99.4, 1240));
            agentRepository.save(new AgentEntity("agt_2", orgId, "Agente de Leads", "Ventas", "Cualifica y prioriza prospectos entrantes de canales digitales.", "approval_required", "active", 98.2, 890));
            agentRepository.save(new AgentEntity("agt_3", orgId, "Agente Financiero", "Finanzas", "Concilia extractos y alerta sobre desviaciones presupuestarias.", "approval_required", "active", 99.8, 2100));
            agentRepository.save(new AgentEntity("agt_4", orgId, "Agente de Proyectos", "Proyectos", "Monitorea bloqueos en entregables y reasigna recursos.", "supervised", "active", 97.5, 640));
            agentRepository.save(new AgentEntity("agt_5", orgId, "Agente de Calidad", "Calidad", "Audita consistencia y estándares en cada flujo ejecutado.", "supervised", "active", 99.9, 3400));
        }
    }

    private void seedMeetingsAndKnowledge() {
        String orgId = "org_veltrix_corp";
        if (meetingRepository.count() == 0) {
            meetingRepository.save(new Meeting(
                    "mtg_1",
                    orgId,
                    "Comité Directivo de Estrategia Trimestral",
                    LocalDateTime.now().minusDays(1),
                    "Carlos Mendoza, Camila Restrepo, Valeria Osorio",
                    "Revisión de metas Q4 y aprobación de nuevos agentes de ventas.",
                    "Aprobar despliegue de agente de prospección automática.\nRevisar flujo de caja quincenal."
            ));
        }

        if (knowledgeRepository.count() == 0) {
            knowledgeRepository.save(new KnowledgeDocument(
                    "doc_1",
                    orgId,
                    "Manual de Gobernanza y Políticas de Seguridad Veltrix",
                    "Seguridad",
                    "Políticas de acceso según principio de mínimo privilegio, autenticación MFA y retención de logs.",
                    "seguridad, gobernanza, politicas"
            ));
        }
    }

    private void seedAuditLogs() {
        if (auditLogRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            auditLogRepository.save(new AuditLog(
                    "aud_1",
                    orgId,
                    "admin@veltrix.demo",
                    "LOGIN_SUCCESS",
                    "Inicio de sesión exitoso desde consola web con token JWT emitido."
            ));
            auditLogRepository.save(new AuditLog(
                    "aud_2",
                    orgId,
                    "sistema",
                    "SECURITY_GUARD_INITIALIZED",
                    "Sistema de seguridad Spring Security inicializado con filtros de protección de rutas activados."
            ));
        }
    }
}
