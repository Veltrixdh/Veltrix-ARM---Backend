package com.veltrix.suite.controller;

import com.veltrix.suite.dto.CrmDtos.*;
import com.veltrix.suite.service.CrmService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}/crm", "/api/organizations/{organizationId}/crm"})
public class CrmController {

    private final CrmService crmService;

    public CrmController(CrmService crmService) {
        this.crmService = crmService;
    }

    @GetMapping("/leads")
    public ResponseEntity<Map<String, Object>> listLeads(
            @PathVariable String organizationId,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return ResponseEntity.ok(crmService.listLeads(organizationId, stage, q, limit, offset));
    }

    @PostMapping("/leads")
    public ResponseEntity<Map<String, Object>> createLead(
            @PathVariable String organizationId,
            @Valid @RequestBody LeadCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(crmService.createLead(organizationId, request));
    }

    @RequestMapping(value = "/leads/{leadId}", method = {RequestMethod.PATCH, RequestMethod.PUT})
    public ResponseEntity<LeadResponse> updateLead(
            @PathVariable String organizationId,
            @PathVariable String leadId,
            @Valid @RequestBody LeadUpdateRequest request) {
        return ResponseEntity.ok(crmService.updateLead(organizationId, leadId, request));
    }

    @DeleteMapping("/leads/{leadId}")
    public ResponseEntity<Void> deleteLead(@PathVariable String organizationId, @PathVariable String leadId) {
        crmService.deleteLead(organizationId, leadId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/leads/{leadId}/convert")
    public ResponseEntity<Map<String, Object>> convertLead(@PathVariable String organizationId, @PathVariable String leadId) {
        return ResponseEntity.ok(crmService.convertLead(organizationId, leadId));
    }

    @GetMapping("/opportunities")
    public ResponseEntity<Map<String, Object>> listOpportunities(
            @PathVariable String organizationId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return ResponseEntity.ok(crmService.listOpportunities(organizationId, q, limit, offset));
    }

    @PostMapping("/opportunities")
    public ResponseEntity<OpportunityResponse> createOpportunity(
            @PathVariable String organizationId,
            @Valid @RequestBody OpportunityCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(crmService.createOpportunity(organizationId, request));
    }

    @RequestMapping(value = "/opportunities/{id}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<OpportunityResponse> updateOpportunity(
            @PathVariable String organizationId,
            @PathVariable String id,
            @Valid @RequestBody OpportunityUpdateRequest request) {
        return ResponseEntity.ok(crmService.updateOpportunity(organizationId, id, request));
    }

    @DeleteMapping("/opportunities/{id}")
    public ResponseEntity<Void> deleteOpportunity(@PathVariable String organizationId, @PathVariable String id) {
        crmService.deleteOrArchiveOpportunity(organizationId, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/contacts")
    public ResponseEntity<Map<String, List<ContactResponse>>> listContacts(@PathVariable String organizationId) {
        return ResponseEntity.ok(Map.of("contacts", crmService.listContacts(organizationId)));
    }

    @PostMapping("/contacts")
    public ResponseEntity<ContactResponse> createContact(
            @PathVariable String organizationId,
            @Valid @RequestBody ContactCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(crmService.createContact(organizationId, request));
    }

    @PostMapping("/contacts/merge")
    public ResponseEntity<ContactResponse> mergeContacts(
            @PathVariable String organizationId,
            @Valid @RequestBody MergeContactsRequest request) {
        return ResponseEntity.ok(crmService.mergeContacts(organizationId, request));
    }

    @GetMapping("/activities")
    public ResponseEntity<Map<String, List<ActivityResponse>>> listActivities(
            @PathVariable String organizationId,
            @RequestParam(required = false) String leadId,
            @RequestParam(required = false) String contactId,
            @RequestParam(required = false) String opportunityId) {
        return ResponseEntity.ok(Map.of("activities", crmService.listActivities(organizationId, leadId, contactId, opportunityId)));
    }

    @PostMapping("/activities")
    public ResponseEntity<ActivityResponse> createActivity(
            @PathVariable String organizationId,
            @Valid @RequestBody ActivityCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(crmService.createActivity(organizationId, request));
    }
}
