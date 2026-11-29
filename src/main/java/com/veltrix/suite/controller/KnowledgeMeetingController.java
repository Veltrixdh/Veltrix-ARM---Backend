package com.veltrix.suite.controller;

import com.veltrix.suite.model.KnowledgeDocument;
import com.veltrix.suite.model.Meeting;
import com.veltrix.suite.repository.KnowledgeDocumentRepository;
import com.veltrix.suite.repository.MeetingRepository;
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

    public KnowledgeMeetingController(MeetingRepository meetingRepository, KnowledgeDocumentRepository knowledgeRepository) {
        this.meetingRepository = meetingRepository;
        this.knowledgeRepository = knowledgeRepository;
    }

    @GetMapping("/meetings")
    public ResponseEntity<Map<String, Object>> listMeetings(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {

        List<Meeting> meetings = meetingRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            meetings = meetings.stream()
                    .filter(m -> m.getTitle().toLowerCase().contains(query))
                    .toList();
        }

        Map<String, Object> page = Map.of(
                "total", meetings.size(),
                "hasMore", false
        );

        return ResponseEntity.ok(Map.of(
                "meetings", meetings,
                "page", page
        ));
    }

    @PostMapping("/meetings")
    public ResponseEntity<?> createMeeting(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {

        String id = "mtg_" + UUID.randomUUID().toString().substring(0, 8);
        String title = (String) body.getOrDefault("title", "Nueva Reunión");
        LocalDateTime startsAt = body.get("startsAt") != null
                ? LocalDateTime.parse((String) body.get("startsAt"))
                : LocalDateTime.now();
        String participants = body.get("participants") != null ? body.get("participants").toString() : "";
        String notes = (String) body.get("notes");
        String decisions = body.get("decisions") != null ? body.get("decisions").toString() : "";

        Meeting meeting = new Meeting(id, organizationId, title, startsAt, participants, notes, decisions);
        meetingRepository.save(meeting);
        return ResponseEntity.status(HttpStatus.CREATED).body(meeting);
    }

    @GetMapping("/knowledge")
    public ResponseEntity<Map<String, Object>> listKnowledge(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {

        List<KnowledgeDocument> documents = knowledgeRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            documents = documents.stream()
                    .filter(d -> d.getTitle().toLowerCase().contains(query) || (d.getContent() != null && d.getContent().toLowerCase().contains(query)))
                    .toList();
        }

        Map<String, Object> page = Map.of(
                "total", documents.size(),
                "hasMore", false
        );

        return ResponseEntity.ok(Map.of(
                "documents", documents,
                "page", page
        ));
    }

    @GetMapping("/knowledge/search")
    public ResponseEntity<Map<String, Object>> searchKnowledge(
            @PathVariable String organizationId,
            @RequestParam String q) {
        return listKnowledge(organizationId, 50, q);
    }

    @PostMapping("/knowledge")
    public ResponseEntity<?> createDocument(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {

        String id = "doc_" + UUID.randomUUID().toString().substring(0, 8);
        String title = (String) body.getOrDefault("title", "Nuevo Documento");
        String category = (String) body.getOrDefault("category", "General");
        String content = (String) body.getOrDefault("content", "");
        String tags = body.get("tags") != null ? body.get("tags").toString() : "";

        KnowledgeDocument doc = new KnowledgeDocument(id, organizationId, title, category, content, tags);
        knowledgeRepository.save(doc);
        return ResponseEntity.status(HttpStatus.CREATED).body(doc);
    }

    @GetMapping("/automations")
    public ResponseEntity<?> listAutomations(@PathVariable String organizationId) {
        List<Map<String, Object>> automations = List.of(
                Map.of(
                        "id", "aut_1",
                        "name", "Cualificación Inbound",
                        "trigger", "Nuevo lead registrado en web o formulario",
                        "status", "active",
                        "action", "Evalúa perfil del lead y asigna score automáticamente",
                        "executionsCount", 840
                ),
                Map.of(
                        "id", "aut_2",
                        "name", "Alerta de Flujo de Caja",
                        "trigger", "Factura pendiente próxima a vencer en 3 días",
                        "status", "active",
                        "action", "Envía notificación al equipo de finanzas",
                        "executionsCount", 320
                )
        );

        List<Map<String, Object>> approvals = Collections.emptyList();
        List<Map<String, Object>> runs = Collections.emptyList();

        return ResponseEntity.ok(Map.of(
                "automations", automations,
                "approvals", approvals,
                "runs", runs
        ));
    }

    @GetMapping("/integrations")
    public ResponseEntity<?> listIntegrations(@PathVariable String organizationId) {
        List<Map<String, Object>> integrations = List.of(
                Map.of(
                        "id", "int_1",
                        "organizationId", organizationId,
                        "kind", "api",
                        "name", "Conector REST API Principal",
                        "status", "connected",
                        "config", Map.of("endpoint", "http://127.0.0.1:4000/api", "secretConfigured", true)
                ),
                Map.of(
                        "id", "int_2",
                        "organizationId", organizationId,
                        "kind", "email",
                        "name", "Servidor de Notificaciones SMTP",
                        "status", "connected",
                        "config", Map.of("accountLabel", "alertas@empresa.com", "secretConfigured", true)
                )
        );

        return ResponseEntity.ok(Map.of(
                "integrations", integrations,
                "chatbot", Map.of("version", "v2.4")
        ));
    }
}
