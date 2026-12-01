package com.veltrix.suite.controller;

import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Audit logs (SEC-01), data-subject privacy rights (SEC-03), organization deletion (SEC-04).
 */
@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class SecurityAuditController {

    private final AuditLogRepository auditLogRepository;
    private final LeadRepository leadRepository;
    private final MeetingRepository meetingRepository;
    private final KnowledgeDocumentRepository knowledgeRepository;
    private final FinanceRecordRepository financeRepository;
    private final ProjectRepository projectRepository;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final TenantSecurityService tenantSecurity;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public SecurityAuditController(
            AuditLogRepository auditLogRepository,
            LeadRepository leadRepository,
            MeetingRepository meetingRepository,
            KnowledgeDocumentRepository knowledgeRepository,
            FinanceRecordRepository financeRepository,
            ProjectRepository projectRepository,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            TenantSecurityService tenantSecurity,
            PasswordEncoder passwordEncoder,
            AuditService auditService) {
        this.auditLogRepository = auditLogRepository;
        this.leadRepository = leadRepository;
        this.meetingRepository = meetingRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.financeRepository = financeRepository;
        this.projectRepository = projectRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.tenantSecurity = tenantSecurity;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @GetMapping("/security/audit")
    public ResponseEntity<Map<String, Object>> getAuditEvents(
            @PathVariable String organizationId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resource,
            @RequestParam(required = false) String outcome,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        tenantSecurity.requireOrgAccess(organizationId, null, "security:read");

        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        List<AuditLog> filtered = auditLogRepository.findByOrganizationIdOrderByTimestampDesc(organizationId).stream()
                .filter(e -> action == null || action.isBlank() || e.getAction().toLowerCase().contains(action.toLowerCase()))
                .filter(e -> resource == null || resource.isBlank() || e.getResource().equalsIgnoreCase(resource))
                .filter(e -> outcome == null || outcome.isBlank() || e.getOutcome().equalsIgnoreCase(outcome))
                .toList();

        int total = filtered.size();
        List<Map<String, Object>> pageItems = filtered.stream()
                .skip(safeOffset)
                .limit(safeLimit)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.getId());
                    m.put("organizationId", e.getOrganizationId());
                    m.put("actorId", e.getActorId() != null ? e.getActorId() : e.getActorEmail());
                    m.put("actorEmail", e.getActorEmail());
                    m.put("action", e.getAction());
                    m.put("resource", e.getResource());
                    m.put("targetId", e.getTargetId());
                    m.put("outcome", e.getOutcome());
                    m.put("correlationId", e.getCorrelationId());
                    m.put("details", e.getDetails());
                    m.put("createdAt", e.getTimestamp().toString());
                    m.put("timestamp", e.getTimestamp().toString());
                    return m;
                }).toList();

        return ResponseEntity.ok(Map.of(
                "events", pageItems,
                "page", Map.of("limit", safeLimit, "offset", safeOffset, "total", total, "hasMore", safeOffset + safeLimit < total)
        ));
    }

    @GetMapping("/security/usage")
    public ResponseEntity<Map<String, Object>> getSecurityUsage(@PathVariable String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "security:read");
        long members = membershipRepository.countByOrganizationIdAndActivoTrue(organizationId);
        long auditEvents = auditLogRepository.findByOrganizationIdOrderByTimestampDesc(organizationId).size();
        return ResponseEntity.ok(Map.of(
                "organizationId", organizationId,
                "plan", ctx.organization().getPlan(),
                "status", ctx.organization().getStatus(),
                "members", members,
                "maxMembers", ctx.organization().getMaxMembers(),
                "auditEvents", auditEvents
        ));
    }

    @GetMapping("/security/export")
    public ResponseEntity<Map<String, Object>> exportOrganizationData(@PathVariable String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "security:write");
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "organization.export", "organization", organizationId, "Exportación de datos del tenant solicitada");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("exportedAt", LocalDateTime.now().toString());
        payload.put("organization", Map.of(
                "id", ctx.organization().getId(),
                "name", ctx.organization().getNombre(),
                "plan", ctx.organization().getPlan(),
                "modules", ctx.organization().getModuleList()
        ));
        payload.put("leads", leadRepository.findByOrganizationId(organizationId));
        payload.put("finance", financeRepository.findByOrganizationId(organizationId));
        payload.put("projects", projectRepository.findByOrganizationId(organizationId));
        payload.put("meetings", meetingRepository.findByOrganizationId(organizationId));
        payload.put("documents", knowledgeRepository.findByOrganizationId(organizationId));
        return ResponseEntity.ok(payload);
    }

    // ── Data Subject Rights (SEC-03) ─────────────────────────────────────
    @PostMapping("/privacy/subjects/search")
    public ResponseEntity<Map<String, Object>> searchSubject(
            @PathVariable String organizationId,
            @RequestBody Map<String, String> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "privacy:read");
        String email = requireSubjectEmail(body.get("email"));
        String name = body.get("name") == null ? "" : body.get("name").trim().toLowerCase();

        SubjectMatches matches = findSubjectMatches(organizationId, email, name);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "privacy.subject.search", "privacy", null, "Búsqueda de titular ejecutada");

        return ResponseEntity.ok(Map.of(
                "erasable", matches.erasableCounts(),
                "review", matches.reviewSummary()
        ));
    }

    @PostMapping("/privacy/subjects/export")
    public ResponseEntity<Map<String, Object>> exportSubject(
            @PathVariable String organizationId,
            @RequestBody Map<String, String> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "privacy:read");
        String email = requireSubjectEmail(body.get("email"));
        String name = body.get("name") == null ? "" : body.get("name").trim().toLowerCase();

        SubjectMatches matches = findSubjectMatches(organizationId, email, name);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "privacy.subject.export", "privacy", null, "Exportación de datos de titular generada");

        Map<String, Object> export = new LinkedHashMap<>();
        export.put("exportedAt", LocalDateTime.now().toString());
        export.put("organizationId", organizationId);
        export.put("subjectEmail", email);
        export.put("leads", matches.leads());
        export.put("meetings", matches.meetings().stream().map(m -> Map.of("id", m.getId(), "title", m.getTitle(), "startsAt", m.getStartsAt().toString())).toList());
        export.put("review", matches.reviewSummary());
        return ResponseEntity.ok(export);
    }

    @PostMapping("/privacy/subjects/erase")
    @Transactional
    public ResponseEntity<Map<String, Object>> eraseSubject(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "privacy:write");
        if (!Boolean.TRUE.equals(body.get("confirm"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_REQUIRED", "Debes confirmar explícitamente la eliminación de datos.");
        }
        String email = requireSubjectEmail(body.get("email") == null ? null : body.get("email").toString());
        String name = body.get("name") == null ? "" : body.get("name").toString().trim().toLowerCase();

        SubjectMatches matches = findSubjectMatches(organizationId, email, name);

        int erasedLeads = matches.leads().size();
        if (!matches.leads().isEmpty()) {
            leadRepository.deleteAll(matches.leads());
        }

        int scrubbedMeetings = 0;
        for (Meeting m : matches.meetings()) {
            if (m.getParticipants() != null && m.getParticipants().toLowerCase().contains(email)) {
                String updated = Arrays.stream(m.getParticipants().split(","))
                        .map(String::trim)
                        .filter(p -> !p.toLowerCase().contains(email))
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("");
                m.setParticipants(updated);
                meetingRepository.save(m);
                scrubbedMeetings++;
            }
        }

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "privacy.subject.erase", "privacy", null,
                "Eliminación/anonimización ejecutada: leads=" + erasedLeads + ", reuniones=" + scrubbedMeetings + ", registrosContablesRetenidos=" + matches.financialRecordsCount());

        return ResponseEntity.ok(Map.of(
                "erased", Map.of(
                        "leads", erasedLeads,
                        "activities", 0,
                        "contacts", 0,
                        "meetingParticipations", scrubbedMeetings
                ),
                "review", matches.reviewSummary()
        ));
    }

    // ── Organization Deletion Scheduling & Cancellation (SEC-04) ─────────
    @GetMapping("/deletion")
    public ResponseEntity<Map<String, Object>> getOrganizationDeletion(@PathVariable String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "organization:read", true);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("scheduledFor", ctx.organization().getDeletionScheduledFor() != null ? ctx.organization().getDeletionScheduledFor().toString() : null);
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/deletion")
    @Transactional
    public ResponseEntity<Map<String, Object>> scheduleOrganizationDeletion(
            @PathVariable String organizationId,
            @RequestBody Map<String, String> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "organization:delete", true);
        String password = body.get("password");
        if (password == null || !passwordEncoder.matches(password, ctx.user().getPassword())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Contraseña incorrecta para confirmar la eliminación.");
        }
        LocalDateTime scheduledFor = LocalDateTime.now().plusDays(30);
        Organization org = ctx.organization();
        org.setDeletionScheduledFor(scheduledFor);
        org.setDeletionRequestedBy(ctx.user().getId());
        organizationRepository.save(org);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "organization.deletion.scheduled", "organization", organizationId,
                "Eliminación programada para " + scheduledFor + " (ventana de cancelación de 30 días)");

        return ResponseEntity.ok(Map.of("scheduledFor", scheduledFor.toString()));
    }

    @DeleteMapping("/deletion")
    @Transactional
    public ResponseEntity<Void> cancelOrganizationDeletion(@PathVariable String organizationId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "organization:delete", true);
        Organization org = ctx.organization();
        org.setDeletionScheduledFor(null);
        org.setDeletionRequestedBy(null);
        organizationRepository.save(org);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "organization.deletion.cancelled", "organization", organizationId,
                "Eliminación programada de organización cancelada");
        return ResponseEntity.noContent().build();
    }

    // ── Helpers ──────────────────────────────────────────────────────────
    private String requireSubjectEmail(String raw) {
        if (raw == null || !raw.trim().contains("@")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EMAIL", "Ingresa un correo electrónico válido para consultar al titular.");
        }
        return raw.trim().toLowerCase();
    }

    private record SubjectMatches(
            List<Lead> leads,
            List<Meeting> meetings,
            List<Map<String, String>> docs,
            List<Map<String, String>> meetingNotes,
            List<Map<String, String>> projects,
            int financialRecordsCount
    ) {
        Map<String, Integer> erasableCounts() {
            return Map.of(
                    "leads", leads.size(),
                    "activities", 0,
                    "contacts", 0,
                    "meetingParticipations", meetings.size()
            );
        }
        Map<String, Object> reviewSummary() {
            return Map.of(
                    "documents", docs,
                    "meetingNotes", meetingNotes,
                    "financialRecords", financialRecordsCount,
                    "projects", projects
            );
        }
    }

    private SubjectMatches findSubjectMatches(String organizationId, String email, String name) {
        List<Lead> leads = leadRepository.findByOrganizationId(organizationId).stream()
                .filter(l -> l.getEmail() != null && l.getEmail().equalsIgnoreCase(email))
                .toList();

        List<Meeting> allMeetings = meetingRepository.findByOrganizationId(organizationId);
        List<Meeting> participantMeetings = allMeetings.stream()
                .filter(m -> m.getParticipants() != null && m.getParticipants().toLowerCase().contains(email))
                .toList();

        List<Map<String, String>> meetingNotes = allMeetings.stream()
                .filter(m -> (m.getNotes() != null && matchesTerm(m.getNotes(), email, name))
                        || (m.getDecisions() != null && matchesTerm(m.getDecisions(), email, name)))
                .map(m -> Map.of("id", m.getId(), "title", m.getTitle()))
                .toList();

        List<Map<String, String>> docs = knowledgeRepository.findByOrganizationId(organizationId).stream()
                .filter(d -> matchesTerm(d.getTitle(), email, name) || matchesTerm(d.getContent(), email, name))
                .map(d -> Map.of("id", d.getId(), "title", d.getTitle()))
                .toList();

        List<Map<String, String>> projects = projectRepository.findByOrganizationId(organizationId).stream()
                .filter(p -> matchesTerm(p.getClientName(), email, name) || matchesTerm(p.getResponsible(), email, name))
                .map(p -> Map.of("id", p.getId(), "name", p.getName()))
                .toList();

        int financeCount = (int) financeRepository.findByOrganizationId(organizationId).stream()
                .filter(f -> matchesTerm(f.getClientOrVendor(), email, name) || matchesTerm(f.getDescription(), email, name))
                .count();

        return new SubjectMatches(leads, participantMeetings, docs, meetingNotes, projects, financeCount);
    }

    private boolean matchesTerm(String text, String email, String name) {
        if (text == null) return false;
        String lower = text.toLowerCase();
        if (lower.contains(email)) return true;
        return name != null && !name.isBlank() && lower.contains(name);
    }
}
