package com.veltrix.suite.controller;

import com.veltrix.suite.dto.KnowledgeMeetingDtos;
import com.veltrix.suite.model.KnowledgeDocument;
import com.veltrix.suite.model.Meeting;
import com.veltrix.suite.security.TenantSecurityService;
import com.veltrix.suite.service.KnowledgeMeetingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class KnowledgeMeetingController {

    private final KnowledgeMeetingService service;
    private final TenantSecurityService tenantSecurity;

    public KnowledgeMeetingController(KnowledgeMeetingService service, TenantSecurityService tenantSecurity) {
        this.service = service;
        this.tenantSecurity = tenantSecurity;
    }

    @GetMapping("/meetings")
    public ResponseEntity<Map<String, Object>> listMeetings(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");
        List<Meeting> meetings = service.listMeetings(organizationId, q);
        return ResponseEntity.ok(Map.of("meetings", meetings, "page", Map.of("total", meetings.size(), "hasMore", false)));
    }

    @PostMapping("/meetings")
    public ResponseEntity<Meeting> createMeeting(
            @PathVariable String organizationId,
            @Valid @RequestBody KnowledgeMeetingDtos.CreateMeetingRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createMeeting(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PatchMapping("/meetings/{meetingId}")
    public ResponseEntity<Meeting> updateMeeting(
            @PathVariable String organizationId,
            @PathVariable String meetingId,
            @Valid @RequestBody KnowledgeMeetingDtos.UpdateMeetingRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.ok(service.updateMeeting(
                organizationId, meetingId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/meetings/{meetingId}/recording/start")
    public ResponseEntity<Map<String, Object>> startRecording(
            @PathVariable String organizationId,
            @PathVariable String meetingId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.ok(service.startRecording(organizationId, meetingId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @GetMapping("/meetings/{meetingId}/commitments")
    public ResponseEntity<Map<String, Object>> listCommitments(
            @PathVariable String organizationId,
            @PathVariable String meetingId) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");
        return ResponseEntity.ok(Map.of("commitments", service.listCommitments(organizationId, meetingId)));
    }

    @PostMapping("/meetings/{meetingId}/commitments")
    public ResponseEntity<?> createCommitment(
            @PathVariable String organizationId,
            @PathVariable String meetingId,
            @Valid @RequestBody KnowledgeMeetingDtos.CreateCommitmentRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createCommitment(
                organizationId, meetingId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/meetings/{meetingId}/commitments/{commitmentId}/confirm")
    public ResponseEntity<Map<String, Object>> confirmCommitment(
            @PathVariable String organizationId,
            @PathVariable String meetingId,
            @PathVariable String commitmentId,
            @Valid @RequestBody KnowledgeMeetingDtos.ConfirmCommitmentRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        return ResponseEntity.ok(service.confirmCommitment(
                organizationId, meetingId, commitmentId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PostMapping("/meetings/{meetingId}/commitments/{commitmentId}/reject")
    public ResponseEntity<?> rejectCommitment(
            @PathVariable String organizationId,
            @PathVariable String meetingId,
            @PathVariable String commitmentId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.ok(service.rejectCommitment(
                organizationId, meetingId, commitmentId, ctx.user().getId(), ctx.user().getEmail()));
    }

    @GetMapping("/knowledge")
    public ResponseEntity<Map<String, Object>> listKnowledge(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String tag) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");
        List<KnowledgeDocument> documents = service.listDocuments(organizationId, q, category, tag);
        return ResponseEntity.ok(Map.of("documents", documents, "page", Map.of("total", documents.size(), "hasMore", false)));
    }

    @GetMapping("/knowledge/search")
    public ResponseEntity<Map<String, Object>> searchKnowledge(
            @PathVariable String organizationId,
            @RequestParam String q) {
        return listKnowledge(organizationId, 50, q, null, null);
    }

    @PostMapping("/knowledge")
    public ResponseEntity<KnowledgeDocument> createDocument(
            @PathVariable String organizationId,
            @Valid @RequestBody KnowledgeMeetingDtos.CreateDocumentRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createDocument(organizationId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @PatchMapping("/knowledge/{documentId}")
    public ResponseEntity<KnowledgeDocument> updateDocument(
            @PathVariable String organizationId,
            @PathVariable String documentId,
            @Valid @RequestBody KnowledgeMeetingDtos.UpdateDocumentRequest request) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:write");
        return ResponseEntity.ok(service.updateDocument(
                organizationId, documentId, ctx.user().getId(), ctx.user().getEmail(), request));
    }

    @GetMapping("/knowledge/{documentId}/versions")
    public ResponseEntity<Map<String, Object>> listDocumentVersions(
            @PathVariable String organizationId,
            @PathVariable String documentId) {
        tenantSecurity.requireOrgAccess(organizationId, "knowledge", "knowledge:read");
        return ResponseEntity.ok(Map.of("versions", service.listVersions(organizationId, documentId)));
    }
}
