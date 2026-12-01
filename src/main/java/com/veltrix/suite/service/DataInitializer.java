package com.veltrix.suite.service;

import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.PermissionMatrix;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Local dev demo data seeder. Strictly disabled in prod and test (SEC-02-CA01, OPS-01-CA03).
 */
@Component
@ConditionalOnProperty(name = "veltrix.seed-demo", havingValue = "true")
public class DataInitializer implements CommandLineRunner {

    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final FinanceRecordRepository financeRepository;
    private final LeadRepository leadRepository;
    private final OpportunityRepository opportunityRepository;
    private final ProjectRepository projectRepository;
    private final MeetingRepository meetingRepository;
    private final KnowledgeDocumentRepository knowledgeRepository;
    private final AuditLogRepository auditLogRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            UserRepository userRepository,
            FinanceRecordRepository financeRepository,
            LeadRepository leadRepository,
            OpportunityRepository opportunityRepository,
            ProjectRepository projectRepository,
            MeetingRepository meetingRepository,
            KnowledgeDocumentRepository knowledgeRepository,
            AuditLogRepository auditLogRepository,
            PasswordEncoder passwordEncoder) {
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.financeRepository = financeRepository;
        this.leadRepository = leadRepository;
        this.opportunityRepository = opportunityRepository;
        this.projectRepository = projectRepository;
        this.meetingRepository = meetingRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.auditLogRepository = auditLogRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        seedOrgAndUsers();
        seedFinance();
        seedLeadsAndOpportunities();
        seedProjects();
        seedMeetingsAndKnowledge();
        seedAuditLogs();
    }

    private void seedOrgAndUsers() {
        String orgId = "org_veltrix_corp";
        String orgName = "Veltrix Technologies";

        if (organizationRepository.findById(orgId).isEmpty()) {
            organizationRepository.save(new Organization(orgId, orgName, "enterprise", PermissionMatrix.ALL_MODULES));
        }

        if (userRepository.count() == 0) {
            seedUser("usr_gustavo_admin", "Gustavo Gonzalez", "gustavoadolfogonzalezagudelo@gmail.com", "owner", true, orgId, orgName);
            seedUser("usr_admin_default", "Administrador Veltrix", "admin@veltrix.demo", "owner", true, orgId, orgName);
            seedUser("usr_director_default", "Camila Restrepo", "camila.director@veltrix.demo", "director", false, orgId, orgName);
            seedUser("usr_sales_default", "Carlos Mendoza", "carlos.ventas@veltrix.demo", "sales", false, orgId, orgName);
            seedUser("usr_finance_default", "Valeria Osorio", "valeria.finanzas@veltrix.demo", "finance", false, orgId, orgName);
            seedUser("usr_reader_default", "Sofia Lectura", "sofia.lectura@veltrix.demo", "reader", false, orgId, orgName);
        }
    }

    private void seedUser(String id, String name, String email, String role, boolean platformAdmin, String orgId, String orgName) {
        User u = new User(id, name, email, passwordEncoder.encode("VeltrixDemo2026!"), role, orgId, orgName);
        u.setEmailVerificado(true);
        u.setPlatformAdmin(platformAdmin);
        userRepository.save(u);
        membershipRepository.save(new Membership("mem_" + id, id, orgId, role));
    }

    private void seedFinance() {
        if (financeRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            LocalDate today = LocalDate.now();
            financeRepository.save(new FinanceRecord("fin_1", orgId, "Implementación Atlas Enterprise · Hito 1", new BigDecimal("12850000.00"), "incomes", "confirmed", "confirmed", "Atlas Labs", "Tecnología", today.minusDays(2)));
            financeRepository.save(new FinanceRecord("fin_2", orgId, "Contrato Anual Banco Metropolitano", new BigDecimal("34500000.00"), "incomes", "confirmed", "confirmed", "Banco Metropolitano", "Financiero", today.minusDays(6)));
            financeRepository.save(new FinanceRecord("fin_5", orgId, "Infraestructura Nube AWS & Cloudflare", new BigDecimal("3450000.00"), "expenses", "confirmed", "confirmed", "AWS / Cloudflare", "Infraestructura", today.minusDays(3)));
            financeRepository.save(new FinanceRecord("fin_8", orgId, "Factura Pendiente Atlas Labs", new BigDecimal("15000000.00"), "invoices", "projected", "sent", "Atlas Labs", "Consultoría", today.plusDays(15)));
        }
    }

    private void seedLeadsAndOpportunities() {
        String orgId = "org_veltrix_corp";
        if (leadRepository.count() == 0) {
            leadRepository.save(new Lead("lead_1", orgId, "Mariana Torres", "mariana@atlaslabs.com", "Atlas Labs", "Web Inbound", "Q4 Enterprise"));
            leadRepository.save(new Lead("lead_2", orgId, "Gabriel Muñoz", "gabriel@orbita.co", "Órbita Estudio", "Referido", "Campaña Diseñadores"));
        }
        if (opportunityRepository.count() == 0) {
            LocalDate today = LocalDate.now();
            opportunityRepository.save(new Opportunity("opp_1", orgId, "Expansión Comercial Norte Digital", "Norte Digital", new BigDecimal("8400000.00"), "proposal", 80, today.plusDays(8)));
            opportunityRepository.save(new Opportunity("opp_2", orgId, "Renovación de Servicio Atlas Labs", "Atlas Labs", new BigDecimal("18500000.00"), "negotiation", 90, today.plusDays(5)));
        }
    }

    private void seedProjects() {
        if (projectRepository.count() == 0) {
            String orgId = "org_veltrix_corp";
            LocalDate today = LocalDate.now();
            projectRepository.save(new Project("prj_1", orgId, "Operación Atlas Enterprise", "Atlas Labs", "Carlos Mendoza", 78, "active", today.plusDays(30)));
        }
    }

    private void seedMeetingsAndKnowledge() {
        String orgId = "org_veltrix_corp";
        if (meetingRepository.count() == 0) {
            meetingRepository.save(new Meeting("mtg_1", orgId, "Comité Directivo de Estrategia Trimestral",
                    LocalDateTime.now().minusDays(1), "carlos.ventas@veltrix.demo, camila.director@veltrix.demo",
                    "Revisión de metas trimestrales.", "Revisar flujo de caja quincenal."));
        }
        if (knowledgeRepository.count() == 0) {
            knowledgeRepository.save(new KnowledgeDocument("doc_1", orgId, "Manual de Gobernanza y Seguridad Veltrix",
                    "Seguridad", "Políticas de mínimo privilegio, 2FA TOTP y auditoría.", "seguridad, gobernanza"));
        }
    }

    private void seedAuditLogs() {
        if (auditLogRepository.count() == 0) {
            auditLogRepository.save(new AuditLog("aud_1", "org_veltrix_corp", "system", "sistema",
                    "security.initialized", "security", null, "success", null,
                    "Sistema multi-tenant Spring Security inicializado en modo desarrollo."));
        }
    }
}
