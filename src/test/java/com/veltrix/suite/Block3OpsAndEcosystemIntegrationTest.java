package com.veltrix.suite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veltrix.suite.security.CryptoService;
import com.veltrix.suite.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Block3OpsAndEcosystemIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuthService authService;
    @Autowired private CryptoService cryptoService;

    private record SessionInfo(String token, String orgId) {}

    private SessionInfo registerAndLogin(String prefix) throws Exception {
        String email = (prefix + "_" + UUID.randomUUID().toString().substring(0, 6) + "@veltrix.test").toLowerCase();
        String password = "StrongPassword123!";
        MvcResult reg = mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Block3 User",
                                "email", email,
                                "password", password,
                                "organizationName", "Veltrix B3 Org",
                                "acceptTerms", true,
                                "acceptPrivacy", true
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        String orgId = objectMapper.readTree(reg.getResponse().getContentAsString()).path("organizationId").asText();
        String verifyToken = authService.getDevIssuedToken("verify:" + email).orElseThrow();
        MvcResult ver = mockMvc.perform(post("/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = objectMapper.readTree(ver.getResponse().getContentAsString());
        return new SessionInfo(json.path("token").asText(), orgId);
    }

    @Test
    void automationsDryRunIdempotencyAndApprovalsWorkEndToEnd() throws Exception {
        SessionInfo session = registerAndLogin("b3auto");

        // Create rule requiring approval
        MvcResult createRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/automations")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Escalar leads calientes",
                                "triggerEvent", "lead.created",
                                "conditionsText", "score >= 80",
                                "actionPattern", "crear actividad de seguimiento",
                                "requiresApproval", true,
                                "retries", 2
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();
        String automationId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asText();

        // AUT-02: Dry-run with zero side effects
        mockMvc.perform(post("/organizations/" + session.orgId() + "/automations/" + automationId + "/test")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("score", 92))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.sideEffects").value(false))
                .andExpect(jsonPath("$.matched").value(true));

        // AUT-03: Idempotent execution creates approval
        MvcResult runRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/automations/" + automationId + "/run")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "idempotencyKey", "idem-001",
                                "payload", Map.of("score", 95, "apiSecret", "top-secret")
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(false))
                .andExpect(jsonPath("$.run.status").value("waiting_approval"))
                .andExpect(jsonPath("$.approval.payloadRedacted", containsString("[REDACTED]")))
                .andReturn();

        String approvalId = objectMapper.readTree(runRes.getResponse().getContentAsString())
                .get("approval").get("id").asText();

        // Re-running with same idempotencyKey deduplicates
        mockMvc.perform(post("/organizations/" + session.orgId() + "/automations/" + automationId + "/run")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "idempotencyKey", "idem-001",
                                "payload", Map.of("score", 95)
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(true));

        // AUT-04: Approve once succeeds, second decision returns 409 Conflict
        mockMvc.perform(post("/organizations/" + session.orgId() + "/approvals/" + approvalId + "/approve")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("comment", "Aprobado por dirección"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("approved"));

        mockMvc.perform(post("/organizations/" + session.orgId() + "/approvals/" + approvalId + "/reject")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    void meetingsConsentCommitmentsAndKnowledgeVersioningWork() throws Exception {
        SessionInfo session = registerAndLogin("b3meet");

        // Create project for commitment conversion
        MvcResult projRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/projects")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Implementación Q3",
                                "clientName", "Acme",
                                "owner", "Dir"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String projectId = objectMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText();

        // REU-01 & REU-03: Create meeting without recording consent
        MvcResult mtgRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/meetings")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Comité Operativo",
                                "participants", "Ana, Luis, Ana",
                                "recordingConsent", false,
                                "externalEventId", "gcal-evt-99"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.participants").value("Ana, Luis"))
                .andReturn();
        String meetingId = objectMapper.readTree(mtgRes.getResponse().getContentAsString()).get("id").asText();

        // Recording blocked without consent
        mockMvc.perform(post("/organizations/" + session.orgId() + "/meetings/" + meetingId + "/recording/start")
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isUnprocessableEntity());

        // REU-02: Manual commitment -> confirm into ProjectTask
        MvcResult cmtRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/meetings/" + meetingId + "/commitments")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Enviar propuesta actualizada",
                                "sourceQuote", "Se acordó enviar antes del viernes"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String commitmentId = objectMapper.readTree(cmtRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/organizations/" + session.orgId() + "/meetings/" + meetingId + "/commitments/" + commitmentId + "/confirm")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("projectId", projectId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(false))
                .andExpect(jsonPath("$.taskId").isNotEmpty());

        // KNO-01 & KNO-02: Knowledge document creation & version history
        MvcResult docRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/knowledge")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Manual de Onboarding",
                                "category", "Operaciones",
                                "content", "Versión inicial",
                                "tags", "onboarding, ops, onboarding"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();
        String docId = objectMapper.readTree(docRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(patch("/organizations/" + session.orgId() + "/knowledge/" + docId)
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("content", "Versión revisada"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(get("/organizations/" + session.orgId() + "/knowledge/" + docId + "/versions")
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.versions", hasSize(2)));
    }

    @Test
    void integrationsWebhooksCsvAndModularEcosystemWorkEndToEnd() throws Exception {
        SessionInfo session = registerAndLogin("b3eco");

        // INT-01: SSRF blocked
        mockMvc.perform(post("/organizations/" + session.orgId() + "/integrations")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "kind", "webhook",
                                "name", "Bad SSRF",
                                "endpoint", "http://127.0.0.1:8080/internal",
                                "secret", "my-secret"
                        ))))
                .andExpect(status().isBadRequest());

        // Create valid integration (secret never returned)
        String webhookSecret = "whsec_live_123456";
        MvcResult intRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/integrations")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "kind", "webhook",
                                "name", "ERP Webhook",
                                "endpoint", "https://hooks.example.com/erp",
                                "secret", webhookSecret
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.secretConfigured").value(true))
                .andExpect(jsonPath("$.secretEncrypted").doesNotExist())
                .andReturn();
        String integrationId = objectMapper.readTree(intRes.getResponse().getContentAsString()).get("id").asText();

        // INT-02: Signed inbound webhook + deduplication
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String body = "{\"orderId\":\"ORD-77\"}";
        String sig = cryptoService.hmacSha256Hex(webhookSecret, ts + "." + body);

        mockMvc.perform(post("/organizations/" + session.orgId() + "/webhooks/inbound")
                        .header("X-Veltrix-Integration-Id", integrationId)
                        .header("X-Veltrix-Event-Id", "wh-evt-1")
                        .header("X-Veltrix-Event-Type", "order.created")
                        .header("X-Veltrix-Timestamp", ts)
                        .header("X-Veltrix-Signature", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(false));

        mockMvc.perform(post("/organizations/" + session.orgId() + "/webhooks/inbound")
                        .header("X-Veltrix-Integration-Id", integrationId)
                        .header("X-Veltrix-Event-Id", "wh-evt-1")
                        .header("X-Veltrix-Timestamp", ts)
                        .header("X-Veltrix-Signature", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(true));

        // INT-03: CSV import with duplicate detection
        String csv = "name,company,email,source\n"
                + "Laura Gómez,Norte SAS,laura@norte.co,web\n"
                + "Laura Duplicada,Norte SAS,laura@norte.co,web\n";
        mockMvc.perform(post("/organizations/" + session.orgId() + "/integrations/import/leads-csv")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("csvContent", csv))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.duplicates").value(1));

        // ECO-01..06: Connect modular app, rotate secret, inbox DLQ + replay, disconnect
        MvcResult connRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/ecosystem/connections")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "productKey", "veltrix-billing-ext",
                                "productVersion", "1.2.0",
                                "scopes", "events:read,events:write",
                                "standaloneMode", true
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode connJson = objectMapper.readTree(connRes.getResponse().getContentAsString());
        String installId = connJson.get("connection").get("id").asText();
        String secret1 = connJson.get("serviceSecret").asText();

        // Duplicate connection rejected with 409
        mockMvc.perform(post("/organizations/" + session.orgId() + "/ecosystem/connections")
                        .header("Authorization", "Bearer " + session.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("productKey", "veltrix-billing-ext"))))
                .andExpect(status().isConflict());

        // Rotate secret: old secret still works during rollover
        MvcResult rotRes = mockMvc.perform(post("/organizations/" + session.orgId() + "/ecosystem/connections/" + installId + "/rotate-secret")
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andReturn();
        String secret2 = objectMapper.readTree(rotRes.getResponse().getContentAsString()).get("serviceSecret").asText();

        // Inbox event with permanent failure goes to DLQ
        MvcResult dlqEvt = mockMvc.perform(post("/api/v1/integrations/events/inbox")
                        .header("X-Veltrix-Installation", installId)
                        .header("X-Veltrix-Service-Secret", secret1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "eventId", "eco-fail-1",
                                "eventType", "billing.sync",
                                "simulatePermanentFailure", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event.status").value("dlq"))
                .andReturn();
        String dlqRecordId = objectMapper.readTree(dlqEvt.getResponse().getContentAsString())
                .get("event").get("id").asText();

        // Replay DLQ event succeeds
        mockMvc.perform(post("/organizations/" + session.orgId() + "/ecosystem/dlq/" + dlqRecordId + "/replay")
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"));

        // Disconnect revokes credentials immediately
        mockMvc.perform(post("/organizations/" + session.orgId() + "/ecosystem/connections/" + installId + "/disconnect")
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("disconnected"));

        mockMvc.perform(get("/api/v1/integrations/events/outbox")
                        .header("X-Veltrix-Installation", installId)
                        .header("X-Veltrix-Service-Secret", secret2))
                .andExpect(status().isUnauthorized());
    }
}
