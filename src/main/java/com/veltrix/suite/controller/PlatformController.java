package com.veltrix.suite.controller;

import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.*;
import com.veltrix.suite.service.AuditService;
import com.veltrix.suite.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Veltrix platform administration: client module entitlements, onboarding & suspension (TEN-04, TEN-05).
 * Strictly isolated to platformAdmin users; never exposes client operational business records.
 */
@RestController
@RequestMapping({"/platform", "/api/platform"})
public class PlatformController {

    private static final List<Map<String, String>> MODULE_CATALOG = List.of(
            Map.of("id", "crm", "label", "CRM y ventas"),
            Map.of("id", "finance", "label", "Finanzas"),
            Map.of("id", "projects", "label", "Proyectos"),
            Map.of("id", "automation", "label", "Automatizaciones"),
            Map.of("id", "knowledge", "label", "Reuniones y conocimiento"),
            Map.of("id", "reports", "label", "Reportes"),
            Map.of("id", "integrations", "label", "Integraciones")
    );

    private static final Set<String> ALLOWED_MODULE_IDS = Set.of(
            "crm", "finance", "projects", "automation", "knowledge", "reports", "integrations", "security", "agents"
    );

    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final OrgPlanHistoryRepository historyRepository;
    private final TenantSecurityService tenantSecurity;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final AuditService auditService;

    public PlatformController(
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            UserRepository userRepository,
            OrgPlanHistoryRepository historyRepository,
            TenantSecurityService tenantSecurity,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            AuditService auditService) {
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.historyRepository = historyRepository;
        this.tenantSecurity = tenantSecurity;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
        this.auditService = auditService;
    }

    @GetMapping("/clients")
    public ResponseEntity<Map<String, Object>> listClients() {
        tenantSecurity.requirePlatformAdmin();
        List<Map<String, Object>> clients = organizationRepository.findAll().stream()
                .map(this::toClientDto)
                .toList();
        return ResponseEntity.ok(Map.of(
                "modules", MODULE_CATALOG,
                "clients", clients
        ));
    }

    @PutMapping("/clients/{id}/modules")
    @Transactional
    public ResponseEntity<Map<String, Object>> saveClientModules(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        User admin = tenantSecurity.requirePlatformAdmin();
        Organization org = organizationRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CLIENT_NOT_FOUND", "Cliente no encontrado."));

        Object rawModules = body.get("modules");
        if (!(rawModules instanceof List<?> list)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MODULES", "Se esperaba una lista de módulos.");
        }
        List<String> nextModules = new ArrayList<>();
        for (Object item : list) {
            String m = String.valueOf(item).trim().toLowerCase();
            if (!ALLOWED_MODULE_IDS.contains(m)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_MODULE", "Módulo desconocido: " + m);
            }
            if (!nextModules.contains(m)) nextModules.add(m);
        }

        List<String> previous = org.getModuleList();
        org.setModuleList(nextModules);
        organizationRepository.save(org);

        historyRepository.save(new OrgPlanHistory(
                "hpl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                org.getId(), admin.getEmail(), "modules.updated",
                String.join(",", previous), String.join(",", nextModules)
        ));

        auditService.recordSuccess(org.getId(), admin.getId(), admin.getEmail(),
                "platform.modules.update", "organization", org.getId(),
                "Módulos actualizados: antes=[" + String.join(",", previous) + "] después=[" + String.join(",", nextModules) + "]");

        return ResponseEntity.ok(Map.of(
                "id", org.getId(),
                "name", org.getNombre(),
                "modules", org.getModuleList()
        ));
    }

    /**
     * Idempotent client onboarding (TEN-05-CA01). Retrying with same ownerEmail/orgName does not duplicate.
     */
    @PostMapping("/clients")
    @Transactional
    public ResponseEntity<Map<String, Object>> onboardClient(@RequestBody Map<String, Object> body) {
        User admin = tenantSecurity.requirePlatformAdmin();
        String name = body.get("name") == null ? "" : body.get("name").toString().trim();
        String ownerEmail = body.get("ownerEmail") == null ? "" : body.get("ownerEmail").toString().trim().toLowerCase();
        String ownerName = body.get("ownerName") == null ? "Propietario" : body.get("ownerName").toString().trim();
        String plan = body.get("plan") == null ? "starter" : body.get("plan").toString().trim().toLowerCase();
        String tempPassword = body.get("ownerPassword") == null ? "Temporal#2026!" : body.get("ownerPassword").toString();

        if (name.length() < 2 || !ownerEmail.contains("@")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CLIENT_DATA", "Nombre de empresa y correo del propietario son obligatorios.");
        }

        // Idempotency check by owner email / organization name
        Optional<User> existingOwner = userRepository.findByEmailIgnoreCase(ownerEmail);
        if (existingOwner.isPresent() && existingOwner.get().getOrganizacionId() != null) {
            Organization existingOrg = organizationRepository.findById(existingOwner.get().getOrganizacionId()).orElse(null);
            if (existingOrg != null && existingOrg.getNombre().equalsIgnoreCase(name)) {
                return ResponseEntity.ok(Map.of("client", toClientDto(existingOrg), "idempotentReplay", true));
            }
        }

        List<String> modules = PermissionMatrix.ALL_MODULES;
        if (body.get("modules") instanceof List<?> rawList) {
            modules = rawList.stream().map(Object::toString).map(String::trim).filter(ALLOWED_MODULE_IDS::contains).distinct().toList();
        }

        String orgId = "org_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Organization org = new Organization(orgId, name, plan, modules);
        if (body.get("maxMembers") instanceof Number num && num.intValue() > 0) {
            org.setMaxMembers(num.intValue());
        }
        organizationRepository.save(org);

        User owner = existingOwner.orElseGet(() -> {
            User u = new User("usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                    ownerName, ownerEmail, passwordEncoder.encode(tempPassword), "owner", orgId, name);
            u.setEmailVerificado(true);
            return userRepository.save(u);
        });

        Membership m = new Membership("mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10), owner.getId(), orgId, "owner");
        membershipRepository.save(m);

        historyRepository.save(new OrgPlanHistory(
                "hpl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                orgId, admin.getEmail(), "client.onboarded", null,
                "plan=" + plan + ";modules=" + String.join(",", modules) + ";status=active"
        ));

        auditService.recordSuccess(orgId, admin.getId(), admin.getEmail(),
                "platform.client.create", "organization", orgId,
                "Alta de cliente plan=" + plan + " módulos=" + String.join(",", modules));

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("client", toClientDto(org), "idempotentReplay", false));
    }

    @PostMapping("/clients/{id}/suspend")
    @Transactional
    public ResponseEntity<Map<String, Object>> suspendClient(@PathVariable String id, @RequestBody(required = false) Map<String, String> body) {
        User admin = tenantSecurity.requirePlatformAdmin();
        Organization org = organizationRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CLIENT_NOT_FOUND", "Cliente no encontrado."));
        String prev = org.getStatus();
        org.setStatus("suspended");
        organizationRepository.save(org);

        authService.revokeAllSessionsForOrganization(org.getId());

        String reason = body != null ? body.getOrDefault("reason", "Suspensión administrativa") : "Suspensión administrativa";
        historyRepository.save(new OrgPlanHistory(
                "hpl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                org.getId(), admin.getEmail(), "client.suspended", prev, "suspended (" + reason + ")"
        ));
        auditService.recordSuccess(org.getId(), admin.getId(), admin.getEmail(),
                "platform.client.suspend", "organization", org.getId(), "Organización suspendida; motivo=" + reason);

        return ResponseEntity.ok(toClientDto(org));
    }

    @PostMapping("/clients/{id}/reactivate")
    @Transactional
    public ResponseEntity<Map<String, Object>> reactivateClient(@PathVariable String id) {
        User admin = tenantSecurity.requirePlatformAdmin();
        Organization org = organizationRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CLIENT_NOT_FOUND", "Cliente no encontrado."));
        String prev = org.getStatus();
        org.setStatus("active");
        organizationRepository.save(org);

        historyRepository.save(new OrgPlanHistory(
                "hpl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                org.getId(), admin.getEmail(), "client.reactivated", prev, "active"
        ));
        auditService.recordSuccess(org.getId(), admin.getId(), admin.getEmail(),
                "platform.client.reactivate", "organization", org.getId(), "Organización reactivada");

        return ResponseEntity.ok(toClientDto(org));
    }

    @GetMapping("/clients/{id}/history")
    public ResponseEntity<Map<String, Object>> getClientHistory(@PathVariable String id) {
        tenantSecurity.requirePlatformAdmin();
        Organization org = organizationRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CLIENT_NOT_FOUND", "Cliente no encontrado."));
        List<Map<String, Object>> history = historyRepository.findByOrganizationIdOrderByCreadoEnDesc(org.getId()).stream()
                .map(h -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", h.getId());
                    m.put("actorEmail", h.getActorEmail());
                    m.put("event", h.getEvento());
                    m.put("before", h.getEstadoAnterior());
                    m.put("after", h.getEstadoNuevo());
                    m.put("createdAt", h.getCreadoEn().toString());
                    return m;
                }).toList();
        return ResponseEntity.ok(Map.of("organizationId", org.getId(), "history", history));
    }

    private Map<String, Object> toClientDto(Organization org) {
        List<Membership> activeMembers = membershipRepository.findByOrganizationIdAndActivoTrue(org.getId());
        User owner = activeMembers.stream()
                .filter(m -> "owner".equalsIgnoreCase(m.getRol()))
                .findFirst()
                .flatMap(m -> userRepository.findById(m.getUserId()))
                .orElse(null);

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", org.getId());
        map.put("name", org.getNombre());
        map.put("plan", org.getPlan());
        map.put("status", org.getStatus());
        map.put("modules", org.getModuleList());
        map.put("createdAt", org.getCreadoEn().toString());
        map.put("deletionScheduledFor", org.getDeletionScheduledFor() != null ? org.getDeletionScheduledFor().toString() : null);
        map.put("members", activeMembers.size());
        map.put("ownerName", owner != null ? owner.getNombre() : null);
        map.put("ownerEmail", owner != null ? owner.getEmail() : null);
        return map;
    }
}
