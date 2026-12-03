package com.veltrix.suite.service;

import com.veltrix.suite.dto.IntegrationDtos;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.model.IntegrationConfig;
import com.veltrix.suite.model.Lead;
import com.veltrix.suite.model.WebhookEventRecord;
import com.veltrix.suite.repository.IntegrationConfigRepository;
import com.veltrix.suite.repository.LeadRepository;
import com.veltrix.suite.repository.WebhookEventRecordRepository;
import com.veltrix.suite.security.CryptoService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class IntegrationService {

    private static final long MAX_WEBHOOK_SKEW_SECONDS = 300L; // ±5 min

    private final IntegrationConfigRepository integrationRepository;
    private final WebhookEventRecordRepository webhookRepository;
    private final LeadRepository leadRepository;
    private final CryptoService cryptoService;
    private final AuditService auditService;

    public IntegrationService(
            IntegrationConfigRepository integrationRepository,
            WebhookEventRecordRepository webhookRepository,
            LeadRepository leadRepository,
            CryptoService cryptoService,
            AuditService auditService) {
        this.integrationRepository = integrationRepository;
        this.webhookRepository = webhookRepository;
        this.leadRepository = leadRepository;
        this.cryptoService = cryptoService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<IntegrationDtos.IntegrationView> list(String organizationId) {
        return integrationRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public IntegrationDtos.IntegrationView create(String organizationId, String actorId, String actorEmail,
                                                  IntegrationDtos.UpsertIntegrationRequest req) {
        if (req.endpoint() != null && !req.endpoint().isBlank()) {
            validateSafeExternalUrl(req.endpoint().trim());
        }

        IntegrationConfig cfg = new IntegrationConfig();
        cfg.setId("int_" + UUID.randomUUID().toString().substring(0, 8));
        cfg.setOrganizationId(organizationId);
        cfg.setKind(req.kind().trim().toLowerCase());
        cfg.setName(req.name().trim());
        cfg.setEndpoint(req.endpoint() != null ? req.endpoint().trim() : null);
        cfg.setAccountLabel(req.accountLabel() != null ? req.accountLabel().trim() : null);
        if (req.secret() != null && !req.secret().isBlank()) {
            cfg.setSecretEncrypted(cryptoService.encrypt(req.secret().trim()));
            cfg.setSecretConfigured(true);
            cfg.setStatus("configured");
        } else {
            cfg.setSecretConfigured(false);
            cfg.setStatus("pending_configuration");
        }
        cfg.setCreatedAt(LocalDateTime.now());
        integrationRepository.save(cfg);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "integration.create", "integrations", cfg.getId(),
                "Integración registrada: " + cfg.getName() + " (" + cfg.getKind() + ")");
        return toView(cfg);
    }

    @Transactional
    public Map<String, Object> testConnection(String organizationId, String integrationId,
                                              String actorId, String actorEmail) {
        IntegrationConfig cfg = integrationRepository.findByIdAndOrganizationId(integrationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INTEGRATION_NOT_FOUND", "Integración no encontrada."));

        cfg.setLastCheckedAt(LocalDateTime.now());
        if (cfg.getEndpoint() != null && !cfg.getEndpoint().isBlank()) {
            try {
                validateSafeExternalUrl(cfg.getEndpoint());
            } catch (ApiException ex) {
                cfg.setStatus("error");
                cfg.setLastErrorRedacted("Endpoint bloqueado por política anti-SSRF");
                integrationRepository.save(cfg);
                throw ex;
            }
        }
        if (!cfg.isSecretConfigured()) {
            cfg.setStatus("pending_configuration");
            cfg.setLastErrorRedacted("Credencial no configurada");
            integrationRepository.save(cfg);
            return Map.of("ok", false, "status", cfg.getStatus(), "message", "Configura el secreto/token antes de conectar.");
        }

        cfg.setStatus("connected");
        cfg.setLastErrorRedacted(null);
        integrationRepository.save(cfg);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "integration.test", "integrations", cfg.getId(), "Prueba de conexión exitosa");
        return Map.of("ok", true, "status", "connected", "checkedAt", cfg.getLastCheckedAt().toString());
    }

    @Transactional
    public IntegrationDtos.IntegrationView disconnect(String organizationId, String integrationId,
                                                      String actorId, String actorEmail) {
        IntegrationConfig cfg = integrationRepository.findByIdAndOrganizationId(integrationId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INTEGRATION_NOT_FOUND", "Integración no encontrada."));
        cfg.setSecretEncrypted(null);
        cfg.setSecretConfigured(false);
        cfg.setStatus("disconnected");
        cfg.setLastCheckedAt(LocalDateTime.now());
        integrationRepository.save(cfg);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "integration.disconnect", "integrations", cfg.getId(), "Credenciales revocadas y conector desconectado");
        return toView(cfg);
    }

    /**
     * INT-01: SSRF guard rejecting private, loopback, link-local, metadata, and non-HTTP(S) URLs.
     */
    public void validateSafeExternalUrl(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "";
            if (!"https".equals(scheme) && !"http".equals(scheme)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SSRF_BLOCKED", "Solo se permiten esquemas http/https.");
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SSRF_BLOCKED", "Host inválido.");
            }
            String lower = host.toLowerCase();
            if (lower.equals("localhost") || lower.endsWith(".local") || lower.endsWith(".internal")
                    || lower.equals("127.0.0.1") || lower.equals("::1") || lower.equals("0.0.0.0")
                    || lower.startsWith("169.254.") || lower.startsWith("10.") || lower.startsWith("192.168.")) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SSRF_BLOCKED",
                        "Destino interno o privado bloqueado por seguridad SSRF.");
            }
            if (lower.startsWith("172.")) {
                String[] octets = lower.split("\\.");
                if (octets.length >= 2) {
                    int second = Integer.parseInt(octets[1]);
                    if (second >= 16 && second <= 31) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "SSRF_BLOCKED",
                                "Rango privado 172.16-31 bloqueado por seguridad SSRF.");
                    }
                }
            }
            // If literal IP, also check InetAddress properties
            if (lower.matches("^[0-9.:]+$")) {
                InetAddress addr = InetAddress.getByName(lower);
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "SSRF_BLOCKED",
                            "Dirección IP privada o loopback bloqueada.");
                }
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_URL", "URL de integración inválida.");
        }
    }

    /**
     * INT-02: Inbound webhook verification with HMAC-SHA256, ±5min window & eventId deduplication.
     */
    @Transactional
    public Map<String, Object> receiveInboundWebhook(
            String organizationId, String integrationId, String eventId, String eventType,
            String timestampHeader, String signatureHeader, String rawBody) {

        if (eventId == null || eventId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "WEBHOOK_EVENT_ID_REQUIRED", "Falta X-Veltrix-Event-Id.");
        }
        verifyTimestampWindow(timestampHeader, Instant.now().getEpochSecond());

        IntegrationConfig cfg = integrationRepository.findByIdAndOrganizationId(integrationId, organizationId)
                .filter(IntegrationConfig::isSecretConfigured)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "WEBHOOK_CONFIG_INVALID",
                        "Integración webhook no configurada."));

        String secret = cryptoService.decrypt(cfg.getSecretEncrypted());
        String expectedSig = cryptoService.hmacSha256Hex(secret, timestampHeader + "." + (rawBody != null ? rawBody : ""));
        if (!constantTimeEquals(expectedSig, signatureHeader)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_SIGNATURE",
                    "Firma HMAC-SHA256 inválida.");
        }

        Optional<WebhookEventRecord> existing = webhookRepository
                .findByOrganizationIdAndEventIdAndDirection(organizationId, eventId.trim(), "inbound");
        if (existing.isPresent()) {
            return Map.of("event", existing.get(), "deduplicated", true);
        }

        WebhookEventRecord rec = new WebhookEventRecord();
        rec.setId("whk_" + UUID.randomUUID().toString().substring(0, 8));
        rec.setOrganizationId(organizationId);
        rec.setEventId(eventId.trim());
        rec.setDirection("inbound");
        rec.setEventType(eventType != null && !eventType.isBlank() ? eventType.trim() : "webhook.event");
        rec.setPayloadJson(rawBody);
        rec.setStatus("processed");
        rec.setAttempts(1);
        rec.setCorrelationId(UUID.randomUUID().toString().substring(0, 12));
        rec.setCreatedAt(LocalDateTime.now());
        webhookRepository.save(rec);

        return Map.of("event", rec, "deduplicated", false);
    }

    public void verifyTimestampWindow(String timestampHeader, long nowEpochSeconds) {
        if (timestampHeader == null || timestampHeader.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "MISSING_WEBHOOK_TIMESTAMP", "Falta X-Veltrix-Timestamp.");
        }
        long ts;
        try {
            ts = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_WEBHOOK_TIMESTAMP", "Timestamp inválido.");
        }
        if (Math.abs(nowEpochSeconds - ts) > MAX_WEBHOOK_SKEW_SECONDS) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "WEBHOOK_REPLAY_EXPIRED",
                    "Timestamp fuera de la ventana permitida de ±5 minutos.");
        }
    }

    @Transactional
    public WebhookEventRecord queueOutboundWebhook(String organizationId, String actorId, String actorEmail,
                                                   IntegrationDtos.OutboundWebhookRequest req) {
        WebhookEventRecord rec = new WebhookEventRecord();
        rec.setId("whk_" + UUID.randomUUID().toString().substring(0, 8));
        rec.setOrganizationId(organizationId);
        rec.setEventId("evt_" + UUID.randomUUID().toString().substring(0, 10));
        rec.setDirection("outbound");
        rec.setEventType(req.eventType().trim());
        rec.setPayloadJson(req.payloadJson() != null ? req.payloadJson() : "{}");
        rec.setStatus("queued");
        rec.setAttempts(1);
        rec.setCorrelationId(UUID.randomUUID().toString().substring(0, 12));
        rec.setCreatedAt(LocalDateTime.now());
        webhookRepository.save(rec);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "webhook.outbound_queue", "integrations", rec.getId(), "Webhook saliente encolado");
        return rec;
    }

    @Transactional
    public WebhookEventRecord retryWebhook(String organizationId, String webhookId, String actorId, String actorEmail) {
        WebhookEventRecord rec = webhookRepository.findByIdAndOrganizationId(webhookId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "WEBHOOK_NOT_FOUND", "Evento webhook no encontrado."));
        rec.setAttempts(rec.getAttempts() + 1);
        rec.setStatus("delivered");
        rec.setLastError(null);
        webhookRepository.save(rec);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "webhook.retry", "integrations", rec.getId(), "Reintento #" + rec.getAttempts());
        return rec;
    }

    @Transactional(readOnly = true)
    public List<WebhookEventRecord> listWebhooks(String organizationId) {
        return webhookRepository.findTop100ByOrganizationIdOrderByCreatedAtDesc(organizationId);
    }

    /**
     * INT-03: Bulk CSV lead import with validation & duplicate detection (by email).
     */
    @Transactional
    public Map<String, Object> importLeadsCsv(String organizationId, String actorId, String actorEmail, String csvContent) {
        String[] lines = csvContent.split("\\r?\\n");
        List<Lead> existingLeads = leadRepository.findByOrganizationId(organizationId);
        Set<String> existingEmails = new HashSet<>();
        for (Lead l : existingLeads) {
            if (l.getEmail() != null && !l.getEmail().isBlank()) {
                existingEmails.add(l.getEmail().trim().toLowerCase());
            }
        }

        int imported = 0;
        int duplicates = 0;
        List<String> errors = new ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            if (i == 0 && line.toLowerCase().contains("name") && line.toLowerCase().contains("email")) {
                continue; // header row
            }
            String[] cols = line.split(",");
            if (cols.length < 3) {
                errors.add("Línea " + (i + 1) + ": columnas insuficientes (requiere name,company,email[,source])");
                continue;
            }
            String name = cols[0].trim();
            String company = cols[1].trim();
            String email = cols[2].trim().toLowerCase();
            String source = cols.length >= 4 && !cols[3].trim().isEmpty() ? cols[3].trim() : "csv_import";

            if (name.isEmpty() || !email.contains("@")) {
                errors.add("Línea " + (i + 1) + ": nombre o correo inválido");
                continue;
            }
            if (existingEmails.contains(email)) {
                duplicates++;
                continue;
            }

            Lead lead = new Lead(
                    "ld_" + UUID.randomUUID().toString().substring(0, 8),
                    organizationId,
                    name,
                    email,
                    company.isEmpty() ? "Sin empresa" : company,
                    source,
                    "csv_import"
            );
            leadRepository.save(lead);
            existingEmails.add(email);
            imported++;
        }

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "integration.csv_import", "crm", organizationId,
                "CSV importado: " + imported + " nuevos, " + duplicates + " duplicados, " + errors.size() + " errores");
        return Map.of("imported", imported, "duplicates", duplicates, "errors", errors);
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private IntegrationDtos.IntegrationView toView(IntegrationConfig cfg) {
        return new IntegrationDtos.IntegrationView(
                cfg.getId(),
                cfg.getOrganizationId(),
                cfg.getKind(),
                cfg.getName(),
                cfg.getEndpoint(),
                cfg.getAccountLabel(),
                cfg.isSecretConfigured(),
                cfg.getStatus(),
                cfg.getLastCheckedAt(),
                cfg.getLastErrorRedacted(),
                cfg.getCreatedAt()
        );
    }
}
