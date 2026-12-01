package com.veltrix.suite.service;

import com.veltrix.suite.dto.CrmDtos.*;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.security.TenantSecurityService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CrmService {

    private static final Set<String> VALID_LEAD_STAGES = Set.of("new", "qualified", "contacted", "proposal", "won", "lost");
    private static final Set<String> VALID_OPP_STAGES = Set.of("discovery", "proposal", "negotiation", "won", "lost");

    private final LeadRepository leadRepository;
    private final OpportunityRepository opportunityRepository;
    private final ContactRepository contactRepository;
    private final CrmActivityRepository activityRepository;
    private final ProjectRepository projectRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public CrmService(
            LeadRepository leadRepository,
            OpportunityRepository opportunityRepository,
            ContactRepository contactRepository,
            CrmActivityRepository activityRepository,
            ProjectRepository projectRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.leadRepository = leadRepository;
        this.opportunityRepository = opportunityRepository;
        this.contactRepository = contactRepository;
        this.activityRepository = activityRepository;
        this.projectRepository = projectRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listLeads(String organizationId, String stage, String q, int limit, int offset) {
        tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:read");
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        List<Lead> all = leadRepository.findByOrganizationId(organizationId);
        List<Lead> filtered = all.stream()
                .filter(l -> stage == null || stage.isBlank() || l.getStage().equalsIgnoreCase(stage))
                .filter(l -> {
                    if (q == null || q.isBlank()) return true;
                    String query = q.toLowerCase();
                    return l.getName().toLowerCase().contains(query)
                            || l.getCompany().toLowerCase().contains(query)
                            || l.getEmail().toLowerCase().contains(query);
                })
                .toList();

        List<LeadResponse> pageItems = filtered.stream()
                .skip(safeOffset)
                .limit(safeLimit)
                .map(this::toLeadResponse)
                .toList();

        Set<String> sources = all.stream().map(Lead::getSource).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> campaigns = all.stream().map(Lead::getCampaign).filter(Objects::nonNull).collect(Collectors.toSet());

        return Map.of(
                "leads", pageItems,
                "page", Map.of("limit", safeLimit, "offset", safeOffset, "total", filtered.size(), "hasMore", safeOffset + safeLimit < filtered.size()),
                "filters", Map.of("sources", new ArrayList<>(sources), "campaigns", new ArrayList<>(campaigns))
        );
    }

    @Transactional
    public Map<String, Object> createLead(String organizationId, LeadCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        String stage = req.stage() != null && !req.stage().isBlank() ? req.stage().trim().toLowerCase() : "new";
        if (!VALID_LEAD_STAGES.contains(stage)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STAGE", "Etapa de lead inválida: " + stage);
        }

        String normalizedEmail = req.email().trim().toLowerCase();
        String normalizedCompany = req.company().trim();

        // Duplicate detection rule: same email or same name+company in tenant (CRM-01-CA03)
        List<String> duplicates = leadRepository.findByOrganizationId(organizationId).stream()
                .filter(l -> l.getEmail().equalsIgnoreCase(normalizedEmail)
                        || (l.getCompany().equalsIgnoreCase(normalizedCompany) && l.getName().equalsIgnoreCase(req.name().trim())))
                .map(Lead::getId)
                .toList();

        String id = "lead_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Lead lead = new Lead(id, organizationId, req.name().trim(), normalizedEmail, normalizedCompany, req.source().trim(),
                req.campaign() != null ? req.campaign().trim() : null);
        lead.setStage(stage);
        lead.setScore(req.score() != null ? req.score() : 75);
        lead.setNextAction(req.nextAction() != null ? req.nextAction().trim() : "Primer contacto");
        leadRepository.save(lead);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "lead.create", "crm", id, "Lead creado");
        return Map.of("lead", toLeadResponse(lead), "duplicates", duplicates);
    }

    @Transactional
    public LeadResponse updateLead(String organizationId, String leadId, LeadUpdateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        Lead lead = leadRepository.findById(leadId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LEAD_NOT_FOUND", "Lead no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, lead.getOrganizationId(), ctx, "crm", leadId);

        // Optimistic concurrency check (CRM-02-CA03)
        if (req.version() != null && req.version() != lead.getVersion()) {
            throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
                    "Este lead fue modificado por otra persona. Recarga los datos antes de guardar.");
        }

        String previousStage = lead.getStage();
        if (req.stage() != null && !req.stage().isBlank()) {
            String nextStage = req.stage().trim().toLowerCase();
            if (!VALID_LEAD_STAGES.contains(nextStage)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STAGE", "Etapa inválida: " + nextStage);
            }
            if ("lost".equals(nextStage) && (req.lossReason() == null || req.lossReason().isBlank())
                    && (lead.getLossReason() == null || lead.getLossReason().isBlank())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LOSS_REASON_REQUIRED", "Debes indicar el motivo de pérdida al marcar un lead como perdido.");
            }
            lead.setStage(nextStage);
        }

        if (req.name() != null && !req.name().isBlank()) lead.setName(req.name().trim());
        if (req.email() != null && !req.email().isBlank()) lead.setEmail(req.email().trim().toLowerCase());
        if (req.company() != null && !req.company().isBlank()) lead.setCompany(req.company().trim());
        if (req.source() != null && !req.source().isBlank()) lead.setSource(req.source().trim());
        if (req.campaign() != null) lead.setCampaign(req.campaign().trim());
        if (req.score() != null) lead.setScore(req.score());
        if (req.nextAction() != null) lead.setNextAction(req.nextAction().trim());
        if (req.lossReason() != null) lead.setLossReason(req.lossReason().trim());

        lead.setVersion(lead.getVersion() + 1);
        lead.setUpdatedAt(LocalDateTime.now());
        leadRepository.save(lead);

        if (!previousStage.equals(lead.getStage())) {
            activityRepository.save(new CrmActivity(
                    "act_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                    organizationId, lead.getId(), null, lead.getConvertedOpportunityId(),
                    "stage_change", "Etapa actualizada de " + previousStage + " a " + lead.getStage(),
                    ctx.user().getId(), ctx.user().getEmail()
            ));
        }

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "lead.update", "crm", leadId, "Lead actualizado; etapa=" + previousStage + "->" + lead.getStage());
        return toLeadResponse(lead);
    }

    @Transactional
    public void deleteLead(String organizationId, String leadId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        Lead lead = leadRepository.findById(leadId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LEAD_NOT_FOUND", "Lead no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, lead.getOrganizationId(), ctx, "crm", leadId);
        leadRepository.delete(lead);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "lead.delete", "crm", leadId, "Lead eliminado");
    }

    /**
     * Atomic & idempotent conversion of a lead into a linked Opportunity (CRM-03).
     */
    @Transactional
    public Map<String, Object> convertLead(String organizationId, String leadId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        Lead lead = leadRepository.findById(leadId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LEAD_NOT_FOUND", "Lead no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, lead.getOrganizationId(), ctx, "crm", leadId);

        // Idempotent retry: if already converted, return existing opportunity without duplicating (CRM-03-CA02)
        if (lead.getConvertedOpportunityId() != null) {
            Optional<Opportunity> existing = opportunityRepository.findById(lead.getConvertedOpportunityId());
            if (existing.isPresent()) {
                return Map.of(
                        "lead", toLeadResponse(lead),
                        "opportunity", toOpportunityResponse(existing.get()),
                        "idempotentReplay", true,
                        "message", "El lead ya fue convertido previamente; se devuelve la oportunidad existente."
                );
            }
        }

        String oppId = "opp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Opportunity opp = new Opportunity(oppId, organizationId, "Oportunidad - " + lead.getCompany(),
                lead.getCompany(), BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), "discovery", 50, LocalDate.now().plusDays(30));
        opp.setLeadId(lead.getId());
        opportunityRepository.save(opp);

        lead.setStage("qualified");
        lead.setConvertedOpportunityId(oppId);
        lead.setVersion(lead.getVersion() + 1);
        lead.setUpdatedAt(LocalDateTime.now());
        leadRepository.save(lead);

        activityRepository.save(new CrmActivity(
                "act_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                organizationId, lead.getId(), null, oppId,
                "conversion", "Lead convertido en oportunidad " + oppId + " (origen: " + lead.getSource() + ")",
                ctx.user().getId(), ctx.user().getEmail()
        ));

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "lead.convert", "crm", leadId, "Lead convertido atómicamente en oportunidad " + oppId);

        return Map.of(
                "lead", toLeadResponse(lead),
                "opportunity", toOpportunityResponse(opp),
                "idempotentReplay", false,
                "message", "Lead convertido en oportunidad exitosamente."
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listOpportunities(String organizationId, String q, int limit, int offset) {
        tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:read");
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        List<Opportunity> active = opportunityRepository.findByOrganizationId(organizationId).stream()
                .filter(o -> !o.isArchived())
                .toList();

        List<Opportunity> filtered = active.stream()
                .filter(o -> {
                    if (q == null || q.isBlank()) return true;
                    String query = q.toLowerCase();
                    return o.getName().toLowerCase().contains(query)
                            || (o.getClientName() != null && o.getClientName().toLowerCase().contains(query));
                })
                .toList();

        // Weighted pipeline = sum(value * probability / 100) for open opportunities (CRM-04-CA02)
        BigDecimal weightedPipeline = calculateWeightedPipeline(active);
        BigDecimal openGrossPipeline = active.stream()
                .filter(o -> !"won".equalsIgnoreCase(o.getStage()) && !"lost".equalsIgnoreCase(o.getStage()))
                .map(o -> o.getValue() != null ? o.getValue() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<OpportunityResponse> pageItems = filtered.stream()
                .skip(safeOffset)
                .limit(safeLimit)
                .map(this::toOpportunityResponse)
                .toList();

        return Map.of(
                "opportunities", pageItems,
                "weightedPipeline", weightedPipeline,
                "openGrossPipeline", openGrossPipeline,
                "page", Map.of("limit", safeLimit, "offset", safeOffset, "total", filtered.size(), "hasMore", safeOffset + safeLimit < filtered.size())
        );
    }

    public static BigDecimal calculateWeightedPipeline(List<Opportunity> opportunities) {
        return opportunities.stream()
                .filter(o -> !o.isArchived())
                .filter(o -> !"won".equalsIgnoreCase(o.getStage()) && !"lost".equalsIgnoreCase(o.getStage()))
                .map(o -> {
                    BigDecimal val = o.getValue() != null ? o.getValue() : BigDecimal.ZERO;
                    return val.multiply(BigDecimal.valueOf(o.getProbability()))
                            .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                })
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
    }

    @Transactional
    public OpportunityResponse createOpportunity(String organizationId, OpportunityCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        String stage = req.stage() != null && !req.stage().isBlank() ? req.stage().trim().toLowerCase() : "discovery";
        if (!VALID_OPP_STAGES.contains(stage)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STAGE", "Etapa de oportunidad inválida: " + stage);
        }
        int prob = req.probability() != null ? req.probability() : ("won".equals(stage) ? 100 : "lost".equals(stage) ? 0 : 50);
        if ("lost".equals(stage) && (req.lossReason() == null || req.lossReason().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "LOSS_REASON_REQUIRED", "El motivo de pérdida es obligatorio.");
        }

        String id = "opp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Opportunity opp = new Opportunity(id, organizationId, req.name().trim(), req.clientName().trim(),
                req.value().setScale(2, RoundingMode.HALF_UP), stage, prob,
                req.expectedCloseDate() != null ? req.expectedCloseDate() : LocalDate.now().plusDays(30));
        opp.setLossReason(req.lossReason());
        if ("won".equals(stage) || "lost".equals(stage)) opp.setClosedAt(LocalDateTime.now());
        opportunityRepository.save(opp);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "opportunity.create", "crm", id, "Oportunidad creada");
        return toOpportunityResponse(opp);
    }

    @Transactional
    public OpportunityResponse updateOpportunity(String organizationId, String id, OpportunityUpdateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        Opportunity opp = opportunityRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPPORTUNITY_NOT_FOUND", "Oportunidad no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, opp.getOrganizationId(), ctx, "crm", id);

        if (req.version() != null && req.version() != opp.getVersion()) {
            throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION", "La oportunidad fue modificada por otro usuario. Recarga antes de guardar.");
        }

        if (req.stage() != null && !req.stage().isBlank()) {
            String nextStage = req.stage().trim().toLowerCase();
            if (!VALID_OPP_STAGES.contains(nextStage)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STAGE", "Etapa inválida: " + nextStage);
            }
            if ("lost".equals(nextStage) && (req.lossReason() == null || req.lossReason().isBlank())
                    && (opp.getLossReason() == null || opp.getLossReason().isBlank())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LOSS_REASON_REQUIRED", "El motivo de pérdida es obligatorio al cerrar como perdida.");
            }
            opp.setStage(nextStage);
            if ("won".equals(nextStage) || "lost".equals(nextStage)) {
                opp.setClosedAt(LocalDateTime.now());
            }
        }
        if (req.name() != null && !req.name().isBlank()) opp.setName(req.name().trim());
        if (req.clientName() != null && !req.clientName().isBlank()) opp.setClientName(req.clientName().trim());
        if (req.value() != null) opp.setValue(req.value().setScale(2, RoundingMode.HALF_UP));
        if (req.probability() != null) opp.setProbability(req.probability());
        if (req.expectedCloseDate() != null) opp.setExpectedCloseDate(req.expectedCloseDate());
        if (req.lossReason() != null) opp.setLossReason(req.lossReason().trim());

        opp.setVersion(opp.getVersion() + 1);
        opportunityRepository.save(opp);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "opportunity.update", "crm", id, "Oportunidad actualizada");
        return toOpportunityResponse(opp);
    }

    @Transactional
    public void deleteOrArchiveOpportunity(String organizationId, String id) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        Opportunity opp = opportunityRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPPORTUNITY_NOT_FOUND", "Oportunidad no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, opp.getOrganizationId(), ctx, "crm", id);

        // Preserve referential integrity if linked to a project (CRM-04-CA03): archive instead of hard delete
        boolean hasLinkedProject = projectRepository.findByOrganizationId(organizationId).stream()
                .anyMatch(p -> id.equals(p.getOpportunityId()));
        if (hasLinkedProject) {
            opp.setArchived(true);
            opportunityRepository.save(opp);
            auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "opportunity.archive", "crm", id, "Oportunidad archivada por tener proyecto vinculado");
        } else {
            opportunityRepository.delete(opp);
            auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "opportunity.delete", "crm", id, "Oportunidad eliminada");
        }
    }

    // ── CRM-05: Contacts, Opt-out & Activities ───────────────────────────
    @Transactional(readOnly = true)
    public List<ContactResponse> listContacts(String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:read");
        return contactRepository.findByOrganizationIdAndMergedIntoIdIsNull(organizationId).stream()
                .map(this::toContactResponse)
                .toList();
    }

    @Transactional
    public ContactResponse createContact(String organizationId, ContactCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        String id = "cnt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Contact c = new Contact(id, organizationId, req.name().trim(), req.email().trim().toLowerCase(),
                req.phone(), req.company(), req.ownerUserId() != null ? req.ownerUserId() : ctx.user().getId());
        c.setDoNotContact(Boolean.TRUE.equals(req.doNotContact()));
        contactRepository.save(c);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "contact.create", "crm", id, "Contacto creado");
        return toContactResponse(c);
    }

    @Transactional
    public ContactResponse mergeContacts(String organizationId, MergeContactsRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        if (req.sourceContactId().equals(req.targetContactId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SAME_CONTACT", "El contacto origen y destino no pueden ser el mismo.");
        }
        Contact source = contactRepository.findById(req.sourceContactId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONTACT_NOT_FOUND", "Contacto origen no encontrado."));
        Contact target = contactRepository.findById(req.targetContactId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONTACT_NOT_FOUND", "Contacto destino no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, source.getOrganizationId(), ctx, "crm", source.getId());
        tenantSecurity.verifyResourceTenant(organizationId, target.getOrganizationId(), ctx, "crm", target.getId());

        // Preserve opt-out preference conservatively & transfer activity history (CRM-05-CA03)
        if (source.isDoNotContact()) target.setDoNotContact(true);
        if ((target.getPhone() == null || target.getPhone().isBlank()) && source.getPhone() != null) {
            target.setPhone(source.getPhone());
        }
        contactRepository.save(target);

        List<CrmActivity> sourceActivities = activityRepository.findByOrganizationIdAndContactIdOrderByOccurredAtDesc(organizationId, source.getId());
        for (CrmActivity act : sourceActivities) {
            act.setContactId(target.getId());
            activityRepository.save(act);
        }

        source.setMergedIntoId(target.getId());
        contactRepository.save(source);

        activityRepository.save(new CrmActivity(
                "act_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                organizationId, null, target.getId(), null, "merge",
                "Fusión de contacto duplicado " + source.getId() + " (" + source.getEmail() + "). Motivo: " + (req.reason() != null ? req.reason() : "Duplicado"),
                ctx.user().getId(), ctx.user().getEmail()
        ));
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "contact.merge", "crm", target.getId(), "Contacto " + source.getId() + " fusionado en " + target.getId());
        return toContactResponse(target);
    }

    @Transactional(readOnly = true)
    public List<ActivityResponse> listActivities(String organizationId, String leadId, String contactId, String opportunityId) {
        tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:read");
        List<CrmActivity> list;
        if (leadId != null && !leadId.isBlank()) {
            list = activityRepository.findByOrganizationIdAndLeadIdOrderByOccurredAtDesc(organizationId, leadId);
        } else if (contactId != null && !contactId.isBlank()) {
            list = activityRepository.findByOrganizationIdAndContactIdOrderByOccurredAtDesc(organizationId, contactId);
        } else if (opportunityId != null && !opportunityId.isBlank()) {
            list = activityRepository.findByOrganizationIdAndOpportunityIdOrderByOccurredAtDesc(organizationId, opportunityId);
        } else {
            list = activityRepository.findByOrganizationIdOrderByOccurredAtDesc(organizationId);
        }
        return list.stream().map(this::toActivityResponse).toList();
    }

    @Transactional
    public ActivityResponse createActivity(String organizationId, ActivityCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "crm", "crm:write");
        String channel = req.channel() != null ? req.channel().trim().toLowerCase() : "note";

        // Respect doNotContact preference on outbound channels (CRM-05-CA02)
        if (req.contactId() != null && !req.contactId().isBlank()) {
            Contact contact = contactRepository.findById(req.contactId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONTACT_NOT_FOUND", "Contacto no encontrado."));
            tenantSecurity.verifyResourceTenant(organizationId, contact.getOrganizationId(), ctx, "crm", contact.getId());
            if (contact.isDoNotContact() && Set.of("email_auto", "sms_auto", "whatsapp_auto", "outbound_auto").contains(channel)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "CONTACT_OPTED_OUT", "El contacto tiene preferencia 'no contactar'; envío automático bloqueado.");
            }
        }

        String id = "act_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        CrmActivity act = new CrmActivity(id, organizationId, req.leadId(), req.contactId(), req.opportunityId(),
                channel, req.summary().trim(), ctx.user().getId(), ctx.user().getEmail());
        activityRepository.save(act);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "lead.activity", "crm", id, "Actividad registrada (" + channel + ")");
        return toActivityResponse(act);
    }

    private LeadResponse toLeadResponse(Lead l) {
        return new LeadResponse(
                l.getId(), l.getOrganizationId(), l.getName(), l.getEmail(), l.getCompany(),
                l.getSource(), l.getCampaign(), l.getStage(), l.getScore(),
                Collections.emptyList(), l.getNextAction() != null ? l.getNextAction() : "",
                l.getLossReason(), l.getConvertedOpportunityId(), l.getVersion(),
                Collections.emptyList(), Collections.emptyMap(), l.getCreatedAt().toString()
        );
    }

    private OpportunityResponse toOpportunityResponse(Opportunity o) {
        BigDecimal val = o.getValue() != null ? o.getValue() : BigDecimal.ZERO;
        BigDecimal weighted = val.multiply(BigDecimal.valueOf(o.getProbability()))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new OpportunityResponse(
                o.getId(), o.getOrganizationId(), o.getName(), o.getClientName(), val, weighted,
                o.getStage(), o.getProbability(), o.getExpectedCloseDate(), o.getLeadId(),
                o.getLossReason(), o.getClosedAt() != null ? o.getClosedAt().toString() : null,
                o.isArchived(), o.getVersion(), o.getCreatedAt().toString()
        );
    }

    private ContactResponse toContactResponse(Contact c) {
        return new ContactResponse(
                c.getId(), c.getOrganizationId(), c.getName(), c.getEmail(), c.getPhone(),
                c.getCompany(), c.getOwnerUserId(), c.isDoNotContact(), c.getCreatedAt().toString()
        );
    }

    private ActivityResponse toActivityResponse(CrmActivity a) {
        return new ActivityResponse(
                a.getId(), a.getLeadId(), a.getContactId(), a.getOpportunityId(),
                a.getChannel(), a.getSummary(), a.getActorId(), a.getActorEmail(), a.getOccurredAt().toString()
        );
    }
}
