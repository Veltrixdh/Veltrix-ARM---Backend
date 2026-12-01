package com.veltrix.suite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.veltrix.suite.controller.MembersController;
import com.veltrix.suite.model.User;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.TotpService;
import com.veltrix.suite.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Block1SecurityAndAuthIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private AuthService authService;
    @Autowired private TotpService totpService;
    @Autowired private MembersController membersController;
    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private record RegisteredTenant(String email, String userId, String orgId, String token) {}

    private RegisteredTenant registerAndVerify(String prefix, String orgName) throws Exception {
        String email = (prefix + "_" + UUID.randomUUID().toString().substring(0, 6) + "@empresa.test").toLowerCase();
        String password = "PasswordSeguro#2026";

        MvcResult reg = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "name", "Usuario " + prefix,
                                "email", email,
                                "password", password,
                                "organizationName", orgName,
                                "acceptTerms", true,
                                "acceptPrivacy", true
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.verificationRequired").value(true))
                .andReturn();

        String orgId = om.readTree(reg.getResponse().getContentAsString()).path("organizationId").asText();

        // Cannot login before email verification (ACC-01-CA01)
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("email_not_verified"));

        String rawVerifyToken = authService.getDevIssuedToken("verify:" + email).orElseThrow();
        MvcResult verified = mvc.perform(post("/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("token", rawVerifyToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true))
                .andReturn();

        // Reusing verification token must fail (ACC-01-CA03)
        mvc.perform(post("/auth/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("token", rawVerifyToken))))
                .andExpect(status().isBadRequest());

        JsonNode body = om.readTree(verified.getResponse().getContentAsString());
        return new RegisteredTenant(email, body.path("user").path("id").asText(), orgId, body.path("token").asText());
    }

    @Test
    void acc01_acc02_acc03_registerVerifyLoginLogoutRevocationAndGoogleRejection() throws Exception {
        RegisteredTenant t = registerAndVerify("acc", "Empresa ACC");

        // /auth/me works with valid token
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(t.email()))
                .andExpect(jsonPath("$.user.organization.id").value(t.orgId()));

        // Logout revokes token immediately (ACC-02-CA03)
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk());

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isUnauthorized());

        // Forged Google body without verified idToken must return 401 and create NO user (ACC-03-CA02)
        long usersBefore = userRepository.count();
        mvc.perform(post("/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "email", "attacker@evil.test",
                                "sub", "forged-sub-123",
                                "name", "Attacker"
                        ))))
                .andExpect(status().isUnauthorized());
        assertThat(userRepository.count()).isEqualTo(usersBefore);
    }

    @Test
    void acc04_acc05_acc06_recoveryMfaTotpBackupCodesAndSessionControl() throws Exception {
        RegisteredTenant t = registerAndVerify("mfa", "Empresa MFA");

        // Setup 2FA TOTP (ACC-05-CA01)
        MvcResult setup = mvc.perform(post("/auth/mfa/setup").header("Authorization", "Bearer " + t.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").isNotEmpty())
                .andExpect(jsonPath("$.otpauthUrl").isNotEmpty())
                .andReturn();
        String secret = om.readTree(setup.getResponse().getContentAsString()).path("secret").asText();

        // Wrong TOTP fails
        mvc.perform(post("/auth/mfa/enable")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("code", "000000"))))
                .andExpect(status().isBadRequest());

        // Valid TOTP activates MFA and returns 8 backup codes
        String validCode = totpService.generateCurrentCode(secret);
        MvcResult enabled = mvc.perform(post("/auth/mfa/enable")
                        .header("Authorization", "Bearer " + t.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("code", validCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.backupCodes.length()").value(8))
                .andReturn();
        String firstBackupCode = om.readTree(enabled.getResponse().getContentAsString()).path("backupCodes").get(0).asText();

        // Login now requires MFA challenge (ACC-05-CA02)
        MvcResult challengeRes = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", t.email(), "password", "PasswordSeguro#2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mfaRequired").value(true))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn();
        String challenge = om.readTree(challengeRes.getResponse().getContentAsString()).path("challenge").asText();

        // Backup code works ONCE (ACC-05-CA03)
        MvcResult mfaLogin = mvc.perform(post("/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("challenge", challenge, "code", firstBackupCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();
        String secondSessionToken = om.readTree(mfaLogin.getResponse().getContentAsString()).path("token").asText();

        // Reusing same backup code on a new challenge must fail
        MvcResult challenge2Res = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", t.email(), "password", "PasswordSeguro#2026"))))
                .andExpect(status().isOk())
                .andReturn();
        String challenge2 = om.readTree(challenge2Res.getResponse().getContentAsString()).path("challenge").asText();
        mvc.perform(post("/auth/mfa/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("challenge", challenge2, "code", firstBackupCode))))
                .andExpect(status().isUnauthorized());

        // Sessions list & cross-user revoke protection (ACC-06)
        MvcResult sessionsRes = mvc.perform(get("/auth/sessions").header("Authorization", "Bearer " + secondSessionToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessions.length()").value(2))
                .andReturn();
        String otherSessionId = om.readTree(sessionsRes.getResponse().getContentAsString()).path("sessions").get(1).path("id").asText();

        RegisteredTenant stranger = registerAndVerify("stranger", "Empresa Ajena");
        mvc.perform(delete("/auth/sessions/" + otherSessionId).header("Authorization", "Bearer " + stranger.token()))
                .andExpect(status().isForbidden());

        // Password recovery request is uniform & confirm revokes prior sessions (ACC-04)
        mvc.perform(post("/auth/recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", "noexiste@empresa.test"))))
                .andExpect(status().isOk());
        mvc.perform(post("/auth/recovery/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", t.email()))))
                .andExpect(status().isOk());

        String resetToken = authService.getDevIssuedToken("recovery:" + t.email()).orElseThrow();
        mvc.perform(post("/auth/recovery/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("token", resetToken, "password", "NuevaClaveSegura#2026"))))
                .andExpect(status().isOk());

        // Prior session token is now revoked (401)
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + secondSessionToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ten01_ten02_ten03_multiTenantIsolationRbacAndMembers() throws Exception {
        RegisteredTenant orgA = registerAndVerify("tenantA", "Empresa A");
        RegisteredTenant orgB = registerAndVerify("tenantB", "Empresa B");

        // Org A creates a lead
        MvcResult leadRes = mvc.perform(post("/organizations/" + orgA.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + orgA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "name", "Lead Confidencial A",
                                "email", "confidencial@clienteA.test",
                                "company", "Cliente A",
                                "source", "Web"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String leadIdA = om.readTree(leadRes.getResponse().getContentAsString()).path("lead").path("id").asText();

        // Org B CANNOT read Org A's leads, nor edit/delete Org A's lead by ID manipulation (TEN-01)
        mvc.perform(get("/organizations/" + orgA.orgId() + "/crm/leads").header("Authorization", "Bearer " + orgB.token()))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/organizations/" + orgB.orgId() + "/crm/leads/" + leadIdA)
                        .header("Authorization", "Bearer " + orgB.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Hacked"))))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/organizations/" + orgB.orgId() + "/crm/leads/" + leadIdA)
                        .header("Authorization", "Bearer " + orgB.token()))
                .andExpect(status().isNotFound());

        // Invite a 'reader' member to Org A (TEN-03 & TEN-02)
        String readerEmail = "lector_" + UUID.randomUUID().toString().substring(0, 6) + "@empresaA.test";
        MvcResult invRes = mvc.perform(post("/organizations/" + orgA.orgId() + "/invitations")
                        .header("Authorization", "Bearer " + orgA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", readerEmail, "role", "reader"))))
                .andExpect(status().isCreated())
                .andReturn();
        String invId = om.readTree(invRes.getResponse().getContentAsString()).path("id").asText();
        String invToken = membersController.getDevInvitationToken(invId).orElseThrow();

        // Accept invitation
        MvcResult accepted = mvc.perform(post("/invitations/accept")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "token", invToken,
                                "name", "Usuario Lector",
                                "password", "ClaveLector#2026",
                                "acceptTerms", true,
                                "acceptPrivacy", true
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String readerToken = om.readTree(accepted.getResponse().getContentAsString()).path("token").asText();
        String readerId = om.readTree(accepted.getResponse().getContentAsString()).path("user").path("id").asText();

        // Reader can GET CRM leads (200), but receives 403 when trying to POST (TEN-02-CA01)
        mvc.perform(get("/organizations/" + orgA.orgId() + "/crm/leads").header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk());
        mvc.perform(post("/organizations/" + orgA.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + readerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "No permitido", "email", "x@y.com", "company", "X", "source", "Web"))))
                .andExpect(status().isForbidden());

        // Cannot remove last owner (TEN-03-CA03)
        mvc.perform(delete("/organizations/" + orgA.orgId() + "/members/" + orgA.userId())
                        .header("Authorization", "Bearer " + orgA.token()))
                .andExpect(status().isConflict());

        // Removing reader immediately revokes access (TEN-03-CA02)
        mvc.perform(delete("/organizations/" + orgA.orgId() + "/members/" + readerId)
                        .header("Authorization", "Bearer " + orgA.token()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/organizations/" + orgA.orgId() + "/crm/leads").header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ten04_ten05_sec01_sec03_sec04_sec05_platformPrivacyAuditDeletionAndLegal() throws Exception {
        RegisteredTenant client = registerAndVerify("client", "Empresa Cliente");

        // Regular client cannot access /platform/clients (TEN-04-CA02)
        mvc.perform(get("/platform/clients").header("Authorization", "Bearer " + client.token()))
                .andExpect(status().isForbidden());

        // Promote a platform admin user for test
        RegisteredTenant plat = registerAndVerify("plat", "Veltrix Platform");
        User platUser = userRepository.findById(plat.userId()).orElseThrow();
        platUser.setPlatformAdmin(true);
        userRepository.save(platUser);

        // Platform admin disables 'finance' module for client (TEN-04-CA01)
        mvc.perform(put("/platform/clients/" + client.orgId() + "/modules")
                        .header("Authorization", "Bearer " + plat.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("modules", java.util.List.of("crm", "projects")))))
                .andExpect(status().isOk());

        // Client is blocked from /finance with 403 MODULE_NOT_ENABLED
        mvc.perform(get("/organizations/" + client.orgId() + "/finance").header("Authorization", "Bearer " + client.token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"));

        // Privacy data subject search & erase (SEC-03)
        mvc.perform(post("/organizations/" + client.orgId() + "/crm/leads")
                        .header("Authorization", "Bearer " + client.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("name", "Titular Privacidad", "email", "titular@correo.test", "company", "ACME", "source", "Web"))))
                .andExpect(status().isCreated());

        mvc.perform(post("/organizations/" + client.orgId() + "/privacy/subjects/search")
                        .header("Authorization", "Bearer " + client.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", "titular@correo.test"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.erasable.leads").value(1));

        mvc.perform(post("/organizations/" + client.orgId() + "/privacy/subjects/erase")
                        .header("Authorization", "Bearer " + client.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("email", "titular@correo.test", "confirm", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.erased.leads").value(1));

        // Organization deletion schedule & cancel (SEC-04)
        mvc.perform(post("/organizations/" + client.orgId() + "/deletion")
                        .header("Authorization", "Bearer " + client.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("password", "PasswordSeguro#2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduledFor").isNotEmpty());

        mvc.perform(delete("/organizations/" + client.orgId() + "/deletion")
                        .header("Authorization", "Bearer " + client.token()))
                .andExpect(status().isNoContent());

        // Audit log is paginated, tenant-scoped & never contains passwords (SEC-01)
        MvcResult auditRes = mvc.perform(get("/organizations/" + client.orgId() + "/security/audit?limit=20&offset=0")
                        .header("Authorization", "Bearer " + client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events").isArray())
                .andReturn();
        assertThat(auditRes.getResponse().getContentAsString()).doesNotContain("PasswordSeguro#2026");

        // Public versioned legal documents (SEC-05) & OpenAPI contract (OPS-01)
        mvc.perform(get("/legal/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents.length()").value(3));

        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk());

        // Suspend & reactivate client (TEN-05)
        mvc.perform(post("/platform/clients/" + client.orgId() + "/suspend")
                        .header("Authorization", "Bearer " + plat.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("reason", "Mora contractual"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("suspended"));

        mvc.perform(post("/platform/clients/" + client.orgId() + "/reactivate")
                        .header("Authorization", "Bearer " + plat.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("active"));

        mvc.perform(get("/platform/clients/" + client.orgId() + "/history")
                        .header("Authorization", "Bearer " + plat.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.history").isArray());
    }
}
