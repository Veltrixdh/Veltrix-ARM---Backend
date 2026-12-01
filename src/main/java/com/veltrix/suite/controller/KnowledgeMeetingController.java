package com.veltrix.suite.controller;

import com.veltrix.suite.model.KnowledgeDocument;
import com.veltrix.suite.model.Meeting;
import com.veltrix.suite.repository.KnowledgeDocumentRepository;
import com.veltrix.suite.repository.MeetingRepository;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class KnowledgeMeetingController {

    private final MeetingRepository meetingRepository;
    private final KnowledgeDocumentRepository knowledgeRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public KnowledgeMeetingController(
            MeetingRepository meetingRepository,
            KnowledgeDocumentRepository knowledgeRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.meetingRepository = meetingRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @GetMapping("/meetings")
    public ResponseEntity<Map<String, Object>> listMeetings(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");

        List<Meeting> meetings = meetingRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            meetings = meetings.stream().filter(m -> m.getTitle().toLowerCase().contains(query)).toList();
        }
        return ResponseEntity.ok(Map.of("meetings", meetings, "page", Map.of("total", meetings.size(), "hasMore", false)));
    }

    @PostMapping("/meetings")
    public ResponseEntity<?> createMeeting(@PathVariable String organizationId, @RequestBody Map<String, Object> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");

        String id = "mtg_" + UUID.randomUUID().toString().substring(0, 8);
        String title = (String) body.getOrDefault("title", "Nueva Reunión");
        LocalDateTime startsAt = body.get("startsAt") != null ? LocalDateTime.parse((String) body.get("startsAt")) : LocalDateTime.now();
        String participants = body.get("participants") != null ? body.get("participants").toString() : "";
        String notes = (String) body.get("notes");
        String decisions = body.get("decisions") != null ? body.get("decisions").toString() : "";

        Meeting meeting = new Meeting(id, organizationId, title, startsAt, participants, notes, decisions);
        meetingRepository.save(meeting);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "meeting.create", "meetings", id, "Reunión creada");
        return ResponseEntity.status(HttpStatus.CREATED).body(meeting);
    }

    @GetMapping("/knowledge")
    public ResponseEntity<Map<String, Object>> listKnowledge(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");

        List<KnowledgeDocument> documents = knowledgeRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            documents = documents.stream()
                    .filter(d -> d.getTitle().toLowerCase().contains(query) || (d.getContent() != null && d.getContent().toLowerCase().contains(query)))
                    .toList();
        }
        return ResponseEntity.ok(Map.of("documents", documents, "page", Map.of("total", documents.size(), "hasMore", false)));
    }

    @GetMapping("/knowledge/search")
    public ResponseEntity<Map<String, Object>> searchKnowledge(@PathVariable String organizationId, @RequestParam String q) {
        return listKnowledge(organizationId, 50, q);
    }

    @PostMapping("/knowledge")
    public ResponseEntity<?> createDocument(@PathVariable String organizationId, @RequestBody Map<String, Object> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");

        String id = "doc_" + UUID.randomUUID().toString().substring(0, 8);
        String title = (String) body.getOrDefault("title", "Nuevo Documento");
        String category = (String) body.getOrDefault("category", "General");
        String content = (String) body.getOrDefault("content", "");
        String tags = body.get("tags") != null ? body.get("tags").toString() : "";

        KnowledgeDocument doc = new KnowledgeDocument(id, organizationId, title, category, content, tags);
        knowledgeRepository.save(doc);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "knowledge.create", "knowledge", id, "Documento creado");
        return ResponseEntity.status(HttpStatus.CREATED).body(doc);
    }

    @GetMapping("/automations")
    public ResponseEntity<?> listAutomations(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "automation", "automation:read");
        Map<String, Object> catalog = Map.of(
                "events", List.of(
                        Map.of("event", "lead.created", "label", "Nuevo lead creado", "fields", List.of("score", "source", "company")),
                        Map.of("event", "opportunity.won", "label", "Oportunidad ganada", "fields", List.of("value", "clientName")),
                        Map.of("event", "invoice.overdue", "label", "Factura vencida", "fields", List.of("amount", "clientName")),
                        Map.of("event", "task.overdue", "label", "Tarea vencida", "fields", List.of("priority", "projectId")),
                        Map.of("event", "schedule", "label", "Programación periódica", "fields", List.of())
                ),
                "actions", List.of(
                        Map.of("pattern", "crear actividad de seguimiento", "label", "Registrar actividad comercial"),
                        Map.of("pattern", "crear tarea de proyecto", "label", "Crear tarea en proyecto activo"),
                        Map.of("pattern", "notificar responsable", "label", "Enviar alerta interna al responsable")
                )
        );
        return ResponseEntity.ok(Map.of(
                "automations", Collections.emptyList(),
                "approvals", Collections.emptyList(),
                "runs", Collections.emptyList(),
                "catalog", catalog
        ));
    }

    @GetMapping("/integrations")
    public ResponseEntity<?> listIntegrations(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "integrations", "integrations:read");
        return ResponseEntity.ok(Map.of("integrations", Collections.emptyList()));
    }
}
