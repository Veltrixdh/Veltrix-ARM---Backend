package com.veltrix.suite.service;

import com.veltrix.suite.dto.EcosystemDtos;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.model.AppConnection;
import com.veltrix.suite.model.EcosystemEvent;
import com.veltrix.suite.repository.AppConnectionRepository;
import com.veltrix.suite.repository.EcosystemEventRepository;
import com.veltrix.suite.security.CryptoService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class EcosystemService {

    private static final int MAX_RETRIES = 3;

    private final AppConnectionRepository connectionRepository;
    private final EcosystemEventRepository eventRepository;
    private final CryptoService cryptoService;
    private final AuditService auditService;

    public EcosystemService(
            AppConnectionRepository connectionRepository,
            EcosystemEventRepository eventRepository,
            CryptoService cryptoService,
            AuditService auditService) {
        this.connectionRepository = connectionRepository;
        this.eventRepository = eventRepository;
        this.cryptoService = cryptoService;
        this.auditService = auditService;
    }

    public Map<String, Object> contractInfo() {
        return Map.of(
                "apiVersion", "v1",
                "basePath", "/api/v1/integrations",
                "schemaVersion", "1.0",
                "authHeaders", List.of("X-Veltrix-Installation", "X-Veltrix-Service-Secret"),
                "supportedScopes", List.of("events:read", "events:write", "crm:read", "projects:read", "finance:read"),
                "eventEnvelope", List.of("eventId", "eventType", "schemaVersion", "organizationId", "source", "resourceId", "correlationId", "payloadJson")
        );
    }

    @Transactional(readOnly = true)
    public List<EcosystemDtos.AppConnectionView> listConnections(String organizationId) {
        return connectionRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId)
                .stream().map(this::toView).toList();
    }

    /**
     * ECO-01: Connect modular app without duplicating (organizationId, productKey).
     */
    @Transactional
    public Map<String, Object> connectApp(String organizationId, String actorId, String actorEmail,
                                          EcosystemDtos.ConnectAppRequest req) {
        String key = req.productKey().trim().toLowerCase();
        Optional<AppConnection> existing = connectionRepository.findByOrganizationIdAndProductKey(organizationId, key);
        if (existing.isPresent() && !"disconnected".equals(existing.get().getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "APP_ALREADY_CONNECTED",
                    "La aplicación '" + key + "' ya está conectada en esta organización.");
        }

        String rawSecret = "vtx_svc_" + cryptoService.generateSecureToken(24);
        AppConnection conn = existing.orElseGet(AppConnection::new);
        if (conn.getId() == null) {
            conn.setId("app_" + UUID.randomUUID().toString().substring(0, 8));
            conn.setOrganizationId(organizationId);
            conn.setProductKey(key);
            conn.setCreatedAt(LocalDateTime.now());
        }
        conn.setProductVersion(req.productVersion() != null && !req.productVersion().isBlank() ? req.productVersion().trim() : "1.0.0");
        conn.setScopes(req.scopes() != null && !req.scopes().isBlank() ? req.scopes().trim() : "events:read,events:write");
        conn.setStatus("active");
        conn.setSecretHash(cryptoService.sha256Hex(rawSecret));
        conn.setPreviousSecretHash(null);
        conn.setStandaloneMode(Boolean.TRUE.equals(req.standaloneMode()));
        conn.setLastSuccessAt(LocalDateTime.now());
        conn.setLastErrorRedacted(null);
        connectionRepository.save(conn);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.connect", "integrations", conn.getId(), "App conectada: " + key);
        return Map.of("connection", toView(conn), "serviceSecret", rawSecret);
    }

    /**
     * ECO-02: Rotate service secret with zero-downtime rollover (previous secret accepted until next rotation).
     */
    @Transactional
    public Map<String, Object> rotateSecret(String organizationId, String connectionId,
                                            String actorId, String actorEmail) {
        AppConnection conn = connectionRepository.findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "Conexión no encontrada."));
        if ("disconnected".equals(conn.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "CONNECTION_DISCONNECTED", "No se puede rotar una conexión desconectada.");
        }

        String newSecret = "vtx_svc_" + cryptoService.generateSecureToken(24);
        conn.setPreviousSecretHash(conn.getSecretHash());
        conn.setSecretHash(cryptoService.sha256Hex(newSecret));
        connectionRepository.save(conn);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.rotate_secret", "integrations", conn.getId(), "Secreto de servicio rotado");
        return Map.of("connectionId", conn.getId(), "serviceSecret", newSecret);
    }

    /**
     * ECO-01 & ECO-05: Disconnect revokes credentials immediately without impacting Suite core.
     */
    @Transactional
    public EcosystemDtos.AppConnectionView disconnect(String organizationId, String connectionId,
                                                      String actorId, String actorEmail) {
        AppConnection conn = connectionRepository.findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "Conexión no encontrada."));
        conn.setStatus("disconnected");
        conn.setSecretHash("REVOKED_" + UUID.randomUUID());
        conn.setPreviousSecretHash(null);
        connectionRepository.save(conn);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.disconnect", "integrations", conn.getId(), "App desconectada y credenciales revocadas");
        return toView(conn);
    }

    /**
     * ECO-06: Update health status (active | degraded | disconnected) with redacted error.
     */
    @Transactional
    public EcosystemDtos.AppConnectionView reportHealth(String organizationId, String connectionId,
                                                        String actorId, String actorEmail,
                                                        EcosystemDtos.ReportHealthRequest req) {
        AppConnection conn = connectionRepository.findByIdAndOrganizationId(connectionId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONNECTION_NOT_FOUND", "Conexión no encontrada."));
        String st = req.status().trim().toLowerCase();
        if (!Set.of("active", "degraded", "disconnected").contains(st)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_HEALTH_STATUS", "Estado inválido: " + st);
        }
        conn.setStatus(st);
        if ("active".equals(st)) {
            conn.setLastSuccessAt(LocalDateTime.now());
            conn.setLastErrorRedacted(null);
        } else {
            conn.setLastErrorRedacted(req.errorSummary());
        }
        connectionRepository.save(conn);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.health", "integrations", conn.getId(), "Estado actualizado a " + st);
        return toView(conn);
    }

    /**
     * ECO-02: Authenticate machine-to-machine caller via installationId + secret + requiredScope.
     */
    @Transactional(readOnly = true)
    public AppConnection authenticateService(String installationId, String rawSecret, String requiredScope) {
        if (installationId == null || installationId.isBlank() || rawSecret == null || rawSecret.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SERVICE_AUTH_REQUIRED",
                    "Se requieren cabeceras X-Veltrix-Installation y X-Veltrix-Service-Secret.");
        }
        AppConnection conn = connectionRepository.findById(installationId.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_INSTALLATION", "Instalación desconocida."));
        if ("disconnected".equals(conn.getStatus())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INSTALLATION_REVOKED", "Credenciales revocadas.");
        }

        String hash = cryptoService.sha256Hex(rawSecret.trim());
        boolean matchesCurrent = hash.equals(conn.getSecretHash());
        boolean matchesPrev = conn.getPreviousSecretHash() != null && hash.equals(conn.getPreviousSecretHash());
        if (!matchesCurrent && !matchesPrev) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_SERVICE_SECRET", "Secreto de servicio inválido.");
        }

        if (requiredScope != null && !requiredScope.isBlank()) {
            Set<String> granted = new HashSet<>();
            for (String s : conn.getScopes().split(",")) {
                granted.add(s.trim().toLowerCase());
            }
            if (!granted.contains(requiredScope.toLowerCase()) && !granted.contains("*")) {
                throw new ApiException(HttpStatus.FORBIDDEN, "INSUFFICIENT_SCOPE",
                        "Scope insuficiente. Requerido: " + requiredScope);
            }
        }
        return conn;
    }

    /**
     * ECO-04: Receive inbox event from connected product (idempotent by org + eventId, DLQ on failure).
     */
    @Transactional
    public Map<String, Object> receiveInboxEvent(String installationId, String serviceSecret,
                                                 EcosystemDtos.PublishEventRequest req) {
        AppConnection conn = authenticateService(installationId, serviceSecret, "events:write");
        String orgId = conn.getOrganizationId();

        Optional<EcosystemEvent> existing = eventRepository
                .findByOrganizationIdAndEventIdAndChannel(orgId, req.eventId().trim(), "inbox");
        if (existing.isPresent()) {
            return Map.of("event", existing.get(), "deduplicated", true);
        }

        EcosystemEvent ev = new EcosystemEvent();
        ev.setId("eco_" + UUID.randomUUID().toString().substring(0, 8));
        ev.setOrganizationId(orgId);
        ev.setEventId(req.eventId().trim());
        ev.setChannel("inbox");
        ev.setEventType(req.eventType().trim());
        ev.setSchemaVersion(req.schemaVersion() != null && !req.schemaVersion().isBlank() ? req.schemaVersion().trim() : "1.0");
        ev.setSource(conn.getProductKey());
        ev.setResourceId(req.resourceId());
        ev.setCorrelationId(req.correlationId() != null ? req.correlationId() : UUID.randomUUID().toString().substring(0, 12));
        ev.setPayloadJson(req.payloadJson() != null ? req.payloadJson() : "{}");
        ev.setCreatedAt(LocalDateTime.now());

        if (Boolean.TRUE.equals(req.simulatePermanentFailure())) {
            ev.setStatus("dlq");
            ev.setAttempts(MAX_RETRIES);
            ev.setLastError("Fallo permanente simulado tras " + MAX_RETRIES + " reintentos");
            conn.setStatus("degraded");
            conn.setLastErrorRedacted("Eventos en DLQ requieren reproceso");
            connectionRepository.save(conn);
        } else {
            ev.setStatus("processed");
            ev.setAttempts(1);
            ev.setProcessedAt(LocalDateTime.now());
            conn.setLastSuccessAt(LocalDateTime.now());
            connectionRepository.save(conn);
        }
        eventRepository.save(ev);
        return Map.of("event", ev, "deduplicated", false);
    }

    /**
     * ECO-04: Read outbox events for connected product (service-token scoped to org).
     */
    @Transactional(readOnly = true)
    public List<EcosystemEvent> readOutbox(String installationId, String serviceSecret) {
        AppConnection conn = authenticateService(installationId, serviceSecret, "events:read");
        return eventRepository.findTop100ByOrganizationIdOrderByCreatedAtDesc(conn.getOrganizationId())
                .stream().filter(e -> "outbox".equals(e.getChannel())).toList();
    }

    @Transactional
    public EcosystemEvent publishOutboxEvent(String organizationId, String actorId, String actorEmail,
                                             EcosystemDtos.PublishEventRequest req) {
        Optional<EcosystemEvent> existing = eventRepository
                .findByOrganizationIdAndEventIdAndChannel(organizationId, req.eventId().trim(), "outbox");
        if (existing.isPresent()) {
            return existing.get();
        }
        EcosystemEvent ev = new EcosystemEvent();
        ev.setId("eco_" + UUID.randomUUID().toString().substring(0, 8));
        ev.setOrganizationId(organizationId);
        ev.setEventId(req.eventId().trim());
        ev.setChannel("outbox");
        ev.setEventType(req.eventType().trim());
        ev.setSchemaVersion(req.schemaVersion() != null && !req.schemaVersion().isBlank() ? req.schemaVersion().trim() : "1.0");
        ev.setSource("veltrix-suite");
        ev.setResourceId(req.resourceId());
        ev.setCorrelationId(req.correlationId() != null ? req.correlationId() : UUID.randomUUID().toString().substring(0, 12));
        ev.setPayloadJson(req.payloadJson() != null ? req.payloadJson() : "{}");
        ev.setStatus("pending");
        ev.setAttempts(0);
        ev.setCreatedAt(LocalDateTime.now());
        eventRepository.save(ev);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.outbox_publish", "integrations", ev.getId(), "Evento publicado: " + ev.getEventType());
        return ev;
    }

    @Transactional(readOnly = true)
    public List<EcosystemEvent> listDlq(String organizationId) {
        return eventRepository.findByOrganizationIdAndStatusOrderByCreatedAtDesc(organizationId, "dlq");
    }

    @Transactional
    public EcosystemEvent replayDlqEvent(String organizationId, String eventRecordId, String actorId, String actorEmail) {
        EcosystemEvent ev = eventRepository.findByIdAndOrganizationId(eventRecordId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND", "Evento no encontrado."));
        if (!"dlq".equals(ev.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "EVENT_NOT_IN_DLQ", "El evento no está en DLQ.");
        }
        ev.setStatus("processed");
        ev.setAttempts(ev.getAttempts() + 1);
        ev.setLastError(null);
        ev.setProcessedAt(LocalDateTime.now());
        eventRepository.save(ev);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "ecosystem.dlq_replay", "integrations", ev.getId(), "Evento DLQ reprocesado");
        return ev;
    }

    private EcosystemDtos.AppConnectionView toView(AppConnection c) {
        return new EcosystemDtos.AppConnectionView(
                c.getId(),
                c.getOrganizationId(),
                c.getProductKey(),
                c.getProductVersion(),
                c.getScopes(),
                c.getStatus(),
                c.isStandaloneMode(),
                c.getLastSuccessAt(),
                c.getLastErrorRedacted(),
                c.getCreatedAt()
        );
    }
}
