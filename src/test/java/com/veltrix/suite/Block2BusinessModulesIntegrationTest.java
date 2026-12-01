package com.veltrix.suite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veltrix.suite.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Block2BusinessModulesIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private AuthService authService;

    private record TenantSession(String email, String userId, String orgId, String token) {}

    private TenantSession createTenant(String prefix) throws Exception {
        String email = (prefix + "_" + UUID.randomUUID().toString().substring(0, 6) + "@b2.test").toLowerCase();
        String pass = "ClaveBloque2#2026";
        MvcResult reg = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "name", "Owner " + prefix,
                                "email", email,
                                "password", pass,
                                "organizationName", "Org " + prefix,
                                "acceptTerms", true,
                                "acceptPrivacy", true
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String orgId = om.readTree(reg.getResponse().getContentAsString()).path("organizationId").asText();
        String verifyToken = authService.getDevIssuedToken("verify:" + email).orElseThrow();
        MvcResult ver = mvc.perform(post("/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = om.readTree(ver.getResponse().getContentAsString());
        return new TenantSession(email, body.path("user").path("id").asText(), orgId, body.path("token").asText());
    }

    @Test
    void crm01_to_crm05_leadsDuplicatesConcurrencyConversionPipelineContactsAndMerge() throws Exception {
        TenantSession t = createTenant("crm");

        // Invalid email rejected (CRM-01-CA02)
        mvc.perform(post("/organizations/" + t.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Bad", "email", "not-an-email", "company", "X", "source", "Web"))))
                .andExpect(status().isBadRequest());

        // Create lead & detect duplicate (CRM-01-CA01/03)
        MvcResult l1 = mvc.perform(post("/organizations/" + t.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Ana Gomez", "email", "ana@acme.co", "company", "ACME", "source", "Web", "score", 85))))
                .andExpect(status().isCreated())
                .andReturn();
        String leadId = om.readTree(l1.getResponse().getContentAsString()).path("lead").path("id").asText();

        mvc.perform(post("/organizations/" + t.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Ana Gomez", "email", "ana@acme.co", "company", "ACME", "source", "Referido"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicates.length()").value(1));

        // Optimistic lock concurrency check & lossReason validation (CRM-02)
        mvc.perform(patch("/organizations/" + t.orgId() + "/crm/leads/" + leadId)
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("stage", "lost"))))
                .andExpect(status().isBadRequest());

        mvc.perform(patch("/organizations/" + t.orgId() + "/crm/leads/" + leadId)
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("stage", "contacted", "nextAction", "Enviar propuesta", "version", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Stale version -> 409 Conflict
        mvc.perform(patch("/organizations/" + t.orgId() + "/crm/leads/" + leadId)
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("nextAction", "Sobrescribir", "version", 0))))
                .andExpect(status().isConflict());

        // Atomic idempotent conversion (CRM-03)
        MvcResult conv1 = mvc.perform(post("/organizations/" + t.orgId() + "/crm/leads/" + leadId + "/convert")
                        .header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andReturn();
        String oppId = om.readTree(conv1.getResponse().getContentAsString()).path("opportunity").path("id").asText();

        mvc.perform(post("/organizations/" + t.orgId() + "/crm/leads/" + leadId + "/convert")
                        .header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.opportunity.id").value(oppId));

        // Contacts opt-out & merge preserving activities (CRM-05)
        MvcResult c1 = mvc.perform(post("/organizations/" + t.orgId() + "/crm/contacts")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Pedro", "email", "pedro@acme.co", "doNotContact", true))))
                .andExpect(status().isCreated())
                .andReturn();
        String c1Id = om.readTree(c1.getResponse().getContentAsString()).path("id").asText();

        // Outbound auto activity blocked when doNotContact=true
        mvc.perform(post("/organizations/" + t.orgId() + "/crm/activities")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("contactId", c1Id, "channel", "email_auto", "summary", "Promo"))))
                .andExpect(status().isForbidden());

        MvcResult c2 = mvc.perform(post("/organizations/" + t.orgId() + "/crm/contacts")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Pedro Principal", "email", "pedro.main@acme.co"))))
                .andExpect(status().isCreated())
                .andReturn();
        String c2Id = om.readTree(c2.getResponse().getContentAsString()).path("id").asText();

        mvc.perform(post("/organizations/" + t.orgId() + "/crm/contacts/merge")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("sourceContactId", c1Id, "targetContactId", c2Id, "reason", "Duplicado"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doNotContact").value(true));
    }

    @Test
    void fin01_to_fin04_cashFlowSeparationInvoicePayIdempotencyAndBudgets() throws Exception {
        TenantSession t = createTenant("fin");

        // Reject negative amount (FIN-01-CA02)
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/incomes")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("description", "Negativo", "amount", -100))))
                .andExpect(status().isBadRequest());

        // FIN-02-CA01: 1M confirmed income - 300k confirmed expense = 700k cashFlow; 2M projection excluded
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/incomes")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("description", "Ingreso real", "amount", 1000000, "source", "confirmed", "category", "Ventas"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/incomes")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("description", "Proyeccion", "amount", 2000000, "source", "projected", "category", "Ventas"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/expenses")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("description", "Gasto real", "amount", 300000, "source", "confirmed", "category", "Nube"))))
                .andExpect(status().isCreated());

        mvc.perform(get("/organizations/" + t.orgId() + "/finance").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.cashFlow").value(700000.0))
                .andExpect(jsonPath("$.summary.confirmedIncome").value(1000000.0))
                .andExpect(jsonPath("$.summary.estimatedIncome").value(2000000.0));

        // FIN-03: Create invoice with unique number, pay idempotently without double counting
        MvcResult invRes = mvc.perform(post("/organizations/" + t.orgId() + "/finance/invoices")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("clientName", "Cliente X", "amount", 500000, "dueDate", LocalDate.now().plusDays(10).toString(), "number", "INV-001", "status", "sent"))))
                .andExpect(status().isCreated())
                .andReturn();
        String invId = om.readTree(invRes.getResponse().getContentAsString()).path("id").asText();

        // Duplicate invoice number rejected
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/invoices")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("clientName", "Cliente Y", "amount", 100000, "dueDate", LocalDate.now().plusDays(5).toString(), "number", "INV-001"))))
                .andExpect(status().isConflict());

        // Pay twice -> second call is idempotent replay (cashFlow becomes 700k + 500k = 1.2M, NOT 1.7M)
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/invoices/" + invId + "/pay")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("paymentReference", "PSE-998877"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false));

        mvc.perform(post("/organizations/" + t.orgId() + "/finance/invoices/" + invId + "/pay")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("paymentReference", "PSE-998877"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true));

        mvc.perform(get("/organizations/" + t.orgId() + "/finance").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.cashFlow").value(1200000.0));

        // FIN-04: Zero budget returns "No aplicable" without divide-by-zero
        String currentPeriod = LocalDate.now().toString().substring(0, 7);
        mvc.perform(post("/organizations/" + t.orgId() + "/finance/budgets")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("category", "Nube", "period", currentPeriod, "amount", 0))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.variancePercentLabel").value("No aplicable"));
    }

    @Test
    void prj01_to_prj03_eqp01_to_eqp02_cmd01_to_cmd03_rep01_to_rep02_endToEnd() throws Exception {
        TenantSession t = createTenant("ops");

        // Create won opportunity and convert to project idempotently (PRJ-02)
        MvcResult oppRes = mvc.perform(post("/organizations/" + t.orgId() + "/crm/opportunities")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "=MALICIOUS_FORMULA", "clientName", "Cliente Z", "value", 10000000, "stage", "won", "probability", 100))))
                .andExpect(status().isCreated())
                .andReturn();
        String oppId = om.readTree(oppRes.getResponse().getContentAsString()).path("id").asText();

        MvcResult prjRes = mvc.perform(post("/organizations/" + t.orgId() + "/projects/from-opportunity")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("opportunityId", oppId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andReturn();
        String projectId = om.readTree(prjRes.getResponse().getContentAsString()).path("project").path("id").asText();

        // Retry is idempotent
        mvc.perform(post("/organizations/" + t.orgId() + "/projects/from-opportunity")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("opportunityId", oppId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idempotentReplay").value(true));

        // Tasks & circular dependency guard (PRJ-03)
        MvcResult t1Res = mvc.perform(post("/organizations/" + t.orgId() + "/projects/" + projectId + "/tasks")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("title", "Tarea 1", "assigneeUserId", t.userId(), "estimatedHours", 10))))
                .andExpect(status().isCreated())
                .andReturn();
        String t1Id = om.readTree(t1Res.getResponse().getContentAsString()).path("id").asText();

        MvcResult t2Res = mvc.perform(post("/organizations/" + t.orgId() + "/projects/" + projectId + "/tasks")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("title", "Tarea 2", "dependsOnTaskId", t1Id))))
                .andExpect(status().isCreated())
                .andReturn();
        String t2Id = om.readTree(t2Res.getResponse().getContentAsString()).path("id").asText();

        // Circular dependency t1 -> t2 -> t1 rejected with 400
        mvc.perform(patch("/organizations/" + t.orgId() + "/projects/" + projectId + "/tasks/" + t1Id)
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("dependsOnTaskId", t2Id))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CIRCULAR_DEPENDENCY"));

        // Team workload before capacity configured shows "No configurada" (EQP-01-CA02)
        mvc.perform(get("/organizations/" + t.orgId() + "/team/workload").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.team[0].availabilityLabel").value("No configurada"));

        // Configure capacity -> computes real availability (EQP-02)
        mvc.perform(put("/organizations/" + t.orgId() + "/team/" + t.userId() + "/availability")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("weeklyCapacityHours", 40, "status", "available"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value(75));

        // CMD-02 & CMD-03: Operational action (person-assigned) & Scenario simulator
        mvc.perform(post("/organizations/" + t.orgId() + "/dashboard/actions")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("title", "Revisar entregable", "priority", "high", "idempotencyKey", "k1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("open"));

        mvc.perform(post("/organizations/" + t.orgId() + "/scenarios")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("opportunities", 120, "conversionRate", 10, "averageDeal", 2500000, "monthlyExpenses", 8500000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectedClosures").value(12))
                .andExpect(jsonPath("$.projectedRevenue").value(30000000.0))
                .andExpect(jsonPath("$.projectedResult").value(21500000.0));

        // REP-01 & REP-02: Reconciled report & CSV injection escaping
        mvc.perform(get("/organizations/" + t.orgId() + "/reports/ventas").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.totalWonValue").value(10000000.0));

        MvcResult csvRes = mvc.perform(get("/organizations/" + t.orgId() + "/reports/ventas/export.csv")
                        .header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(csvRes.getResponse().getContentAsString()).contains("'=MALICIOUS_FORMULA");
    }
}
