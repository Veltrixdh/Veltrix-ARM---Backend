package com.veltrix.suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.CryptoService;
import com.veltrix.suite.service.AutomationService;
import com.veltrix.suite.service.IntegrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class Block3UnitTest {

    @Mock private AutomationRuleRepository ruleRepository;
    @Mock private AutomationRunRepository runRepository;
    @Mock private ApprovalRequestRepository approvalRepository;
    @Mock private IntegrationConfigRepository integrationRepository;
    @Mock private WebhookEventRecordRepository webhookRepository;
    @Mock private LeadRepository leadRepository;

    private AutomationService automationService;
    private IntegrationService integrationService;

    @BeforeEach
    void setUp() {
        automationService = new AutomationService(
                ruleRepository, runRepository, approvalRepository, null, new ObjectMapper());
        CryptoService cryptoService = new CryptoService("unit-test-key-32-bytes-minimum-len", "");
        integrationService = new IntegrationService(
                integrationRepository, webhookRepository, leadRepository, cryptoService, null);
    }

    @Test
    void conditionEvaluatorMatchesNumericAndStringExpressions() {
        // Arrange
        String conditions = "score >= 80; source == referral; company contains veltrix";
        Map<String, Object> matchingPayload = Map.of("score", 85, "source", "referral", "company", "Veltrix Labs");
        Map<String, Object> failingPayload = Map.of("score", 60, "source", "referral", "company", "Veltrix Labs");

        // Act & Assert
        assertTrue(automationService.evaluateConditions(conditions, matchingPayload));
        assertFalse(automationService.evaluateConditions(conditions, failingPayload));
    }

    @Test
    void ssrfValidatorBlocksLoopbackPrivateAndMetadataTargets() {
        // Act & Assert
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://127.0.0.1:8080/admin"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://localhost/internal"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://169.254.169.254/latest/meta-data"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://10.0.0.12/hook"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://192.168.1.50/hook"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("http://172.16.0.5/hook"));
        assertThrows(ApiException.class, () -> integrationService.validateSafeExternalUrl("file:///etc/passwd"));
        assertDoesNotThrow(() -> integrationService.validateSafeExternalUrl("https://hooks.example.com/veltrix"));
    }

    @Test
    void webhookTimestampWindowRejectsExpiredAndFutureTimestamps() {
        // Arrange
        long now = 1_750_000_000L;

        // Act & Assert
        assertDoesNotThrow(() -> integrationService.verifyTimestampWindow(String.valueOf(now - 60), now));
        assertThrows(ApiException.class, () -> integrationService.verifyTimestampWindow(String.valueOf(now - 600), now));
        assertThrows(ApiException.class, () -> integrationService.verifyTimestampWindow(String.valueOf(now + 600), now));
        assertThrows(ApiException.class, () -> integrationService.verifyTimestampWindow("not-a-timestamp", now));
    }
}
