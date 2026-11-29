package com.veltrix.suite.controller;

import com.veltrix.suite.model.Lead;
import com.veltrix.suite.model.Opportunity;
import com.veltrix.suite.repository.LeadRepository;
import com.veltrix.suite.repository.OpportunityRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping({"/organizations/{organizationId}/crm", "/api/organizations/{organizationId}/crm"})
public class CrmController {

    private final LeadRepository leadRepository;
    private final OpportunityRepository opportunityRepository;

    public CrmController(LeadRepository leadRepository, OpportunityRepository opportunityRepository) {
        this.leadRepository = leadRepository;
        this.opportunityRepository = opportunityRepository;
    }

    @GetMapping("/leads")
    public ResponseEntity<Map<String, Object>> listLeads(
            @PathVariable String organizationId,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "50") int limit) {

        List<Lead> leads = leadRepository.findByOrganizationId(organizationId);

        if (stage != null && !stage.isBlank()) {
            leads = leads.stream().filter(l -> l.getStage().equalsIgnoreCase(stage)).collect(Collectors.toList());
        }

        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            leads = leads.stream()
                    .filter(l -> l.getName().toLowerCase().contains(query) ||
                            l.getCompany().toLowerCase().contains(query) ||
                            l.getEmail().toLowerCase().contains(query))
                    .collect(Collectors.toList());
        }

        Set<String> sources = leads.stream().map(Lead::getSource).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> campaigns = leads.stream().map(Lead::getCampaign).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<String, Object> pageInfo = Map.of(
                "limit", limit,
                "offset", 0,
                "total", leads.size(),
                "hasMore", false
        );

        Map<String, Object> filters = Map.of(
                "sources", new ArrayList<>(sources),
                "campaigns", new ArrayList<>(campaigns)
        );

        return ResponseEntity.ok(Map.of(
                "leads", leads,
                "page", pageInfo,
                "filters", filters
        ));
    }

    @PostMapping("/leads")
    public ResponseEntity<?> createLead(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {

        String id = "lead_" + UUID.randomUUID().toString().substring(0, 8);
        String name = (String) body.getOrDefault("name", "Nuevo Lead");
        String email = (String) body.getOrDefault("email", "lead@ejemplo.com");
        String company = (String) body.getOrDefault("company", "Empresa Prospecto");
        String source = (String) body.getOrDefault("source", "Web");
        String campaign = (String) body.get("campaign");

        Lead lead = new Lead(id, organizationId, name, email, company, source, campaign);
        if (body.get("stage") != null) {
            lead.setStage((String) body.get("stage"));
        }
        if (body.get("nextAction") != null) {
            lead.setNextAction((String) body.get("nextAction"));
        }

        leadRepository.save(lead);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "lead", lead,
                "duplicates", Collections.emptyList()
        ));
    }

    @PostMapping("/leads/{leadId}/convert")
    public ResponseEntity<?> convertLead(
            @PathVariable String organizationId,
            @PathVariable String leadId) {

        return leadRepository.findById(leadId).map(lead -> {
            lead.setStage("won");
            leadRepository.save(lead);

            String oppId = "opp_" + UUID.randomUUID().toString().substring(0, 8);
            Opportunity opp = new Opportunity(
                    oppId,
                    organizationId,
                    "Oportunidad - " + lead.getCompany(),
                    lead.getCompany(),
                    new BigDecimal("15000000.00"),
                    "proposal",
                    80,
                    LocalDate.now().plusDays(15)
            );
            opportunityRepository.save(opp);

            return ResponseEntity.ok(Map.of(
                    "lead", lead,
                    "opportunity", opp,
                    "message", "Lead convertido en oportunidad exitosamente."
            ));
        }).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/opportunities")
    public ResponseEntity<List<Opportunity>> listOpportunities(@PathVariable String organizationId) {
        return ResponseEntity.ok(opportunityRepository.findByOrganizationId(organizationId));
    }

    @PostMapping("/opportunities")
    public ResponseEntity<?> createOpportunity(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {

        String id = "opp_" + UUID.randomUUID().toString().substring(0, 8);
        String name = (String) body.getOrDefault("name", "Nueva Oportunidad");
        String clientName = (String) body.getOrDefault("clientName", "Cliente");
        BigDecimal value = new BigDecimal(body.getOrDefault("value", 0).toString());
        String stage = (String) body.getOrDefault("stage", "discovery");
        int probability = Integer.parseInt(body.getOrDefault("probability", 50).toString());
        LocalDate expectedCloseDate = body.get("expectedCloseDate") != null
                ? LocalDate.parse((String) body.get("expectedCloseDate"))
                : LocalDate.now().plusDays(30);

        Opportunity opp = new Opportunity(id, organizationId, name, clientName, value, stage, probability, expectedCloseDate);
        opportunityRepository.save(opp);
        return ResponseEntity.status(HttpStatus.CREATED).body(opp);
    }

    @PutMapping("/opportunities/{id}")
    public ResponseEntity<?> updateOpportunity(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {

        return opportunityRepository.findById(id).map(opp -> {
            if (body.get("name") != null) opp.setName((String) body.get("name"));
            if (body.get("stage") != null) opp.setStage((String) body.get("stage"));
            if (body.get("value") != null) opp.setValue(new BigDecimal(body.get("value").toString()));
            if (body.get("probability") != null) opp.setProbability(Integer.parseInt(body.get("probability").toString()));
            opportunityRepository.save(opp);
            return ResponseEntity.ok(opp);
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/opportunities/{id}")
    public ResponseEntity<?> deleteOpportunity(@PathVariable String id) {
        opportunityRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
