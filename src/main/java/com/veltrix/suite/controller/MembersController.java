package com.veltrix.suite.controller;

import com.veltrix.suite.dto.AuthDtos.AuthResponseDto;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.*;
import com.veltrix.suite.service.AuditService;
import com.veltrix.suite.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Team membership & invitation management (TEN-03).
 */
@RestController
public class MembersController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final MembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final InvitationRepository invitationRepository;
    private final TenantSecurityService tenantSecurity;
    private final CryptoService cryptoService;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final AuditService auditService;
    private final String environment;
    private final String termsVersion;
    private final String privacyVersion;

    private final Map<String, String> devInvitationTokens = new ConcurrentHashMap<>();

    public MembersController(
            MembershipRepository membershipRepository,
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            InvitationRepository invitationRepository,
            TenantSecurityService tenantSecurity,
            CryptoService cryptoService,
            PasswordEncoder passwordEncoder,
            AuthService authService,
            AuditService auditService,
            @Value("${veltrix.environment:dev}") String environment,
            @Value("${veltrix.legal.terms-version:2026-11-30-v2.0}") String termsVersion,
            @Value("${veltrix.legal.privacy-version:2026-11-30-v2.0}") String privacyVersion) {
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.invitationRepository = invitationRepository;
        this.tenantSecurity = tenantSecurity;
        this.cryptoService = cryptoService;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
        this.auditService = auditService;
        this.environment = environment;
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
    }

    public Optional<String> getDevInvitationToken(String invitationId) {
        if ("prod".equalsIgnoreCase(environment)) return Optional.empty();
        return Optional.ofNullable(devInvitationTokens.get(invitationId));
    }

    @GetMapping({"/organizations/{organizationId}/members", "/api/organizations/{organizationId}/members"})
    public ResponseEntity<Map<String, Object>> listMembers(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, null, "members:read");
        List<Membership> memberships = membershipRepository.findByOrganizationIdAndActivoTrue(organizationId);
        List<Map<String, Object>> members = new ArrayList<>();
        for (Membership m : memberships) {
            userRepository.findById(m.getUserId()).ifPresent(u -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", u.getId());
                item.put("email", u.getEmail());
                item.put("name", u.getNombre());
                item.put("role", m.getRol());
                item.put("createdAt", m.getCreadoEn().toString());
                members.add(item);
            });
        }
        return ResponseEntity.ok(Map.of("members", members));
    }

    @GetMapping({"/organizations/{organizationId}/invitations", "/api/organizations/{organizationId}/invitations"})
    public ResponseEntity<Map<String, Object>> listInvitations(@PathVariable String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, null, "members:write");
        List<Map<String, Object>> list = invitationRepository
                .findByOrganizationIdAndAceptadaEnIsNullAndRevocadaEnIsNull(organizationId).stream()
                .filter(Invitation::isPending)
                .map(i -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("id", i.getId());
                    map.put("email", i.getEmail());
                    map.put("role", i.getRol());
                    map.put("expiresAt", i.getExpiraEn().toString());
                    return map;
                })
                .toList();
        return ResponseEntity.ok(Map.of("invitations", list));
    }

    @PostMapping({"/organizations/{organizationId}/invitations", "/api/organizations/{organizationId}/invitations"})
    @Transactional
    public ResponseEntity<Map<String, Object>> inviteMember(
            @PathVariable String organizationId,
            @RequestBody Map<String, String> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "members:write");

        String email = body.get("email") == null ? "" : body.get("email").trim().toLowerCase();
        String role = body.get("role") == null ? "reader" : body.get("role").trim().toLowerCase();

        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EMAIL", "Correo electrónico inválido.");
        }
        if (!PermissionMatrix.isValidRole(role)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Rol no permitido.");
        }
        if ("owner".equals(role) && !"owner".equalsIgnoreCase(ctx.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OWNER_REQUIRED", "Solo un propietario puede invitar a otro propietario.");
        }

        // Check existing active member
        Optional<User> existingUser = userRepository.findByEmailIgnoreCase(email);
        if (existingUser.isPresent() && membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(existingUser.get().getId(), organizationId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_MEMBER", "Esta persona ya pertenece a la organización.");
        }

        // Prevent duplicate pending invitation in same tenant
        Optional<Invitation> existingInv = invitationRepository
                .findByOrganizationIdAndEmailIgnoreCaseAndAceptadaEnIsNullAndRevocadaEnIsNull(organizationId, email);
        if (existingInv.isPresent() && existingInv.get().isPending()) {
            throw new ApiException(HttpStatus.CONFLICT, "INVITATION_EXISTS", "Ya existe una invitación pendiente para este correo.");
        }

        String rawToken = cryptoService.generateSecureToken(32);
        String id = "inv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Invitation inv = new Invitation(id, organizationId, email, role, cryptoService.sha256Hex(rawToken), ctx.user().getId(), LocalDateTime.now().plusDays(7));
        invitationRepository.save(inv);

        if (!"prod".equalsIgnoreCase(environment)) {
            devInvitationTokens.put(id, rawToken);
        }

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "member.invite", "members", id, "Invitación creada para " + email + " con rol " + role);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", inv.getId());
        resp.put("email", inv.getEmail());
        resp.put("role", inv.getRol());
        resp.put("expiresAt", inv.getExpiraEn().toString());
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @DeleteMapping({"/organizations/{organizationId}/invitations/{id}", "/api/organizations/{organizationId}/invitations/{id}"})
    @Transactional
    public ResponseEntity<Void> revokeInvitation(@PathVariable String organizationId, @PathVariable String id) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "members:write");
        Invitation inv = invitationRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "Invitación no encontrada."));
        inv.setRevocadaEn(LocalDateTime.now());
        invitationRepository.save(inv);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "invitation.revoke", "members", id, "Invitación revocada para " + inv.getEmail());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping({"/organizations/{organizationId}/members/{memberId}", "/api/organizations/{organizationId}/members/{memberId}"})
    @Transactional
    public ResponseEntity<Map<String, Object>> changeRole(
            @PathVariable String organizationId,
            @PathVariable String memberId,
            @RequestBody Map<String, String> body) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "members:write");
        String newRole = body.get("role") == null ? "" : body.get("role").trim().toLowerCase();
        if (!PermissionMatrix.isValidRole(newRole)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Rol no válido.");
        }

        Membership target = membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(memberId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "Miembro no encontrado en esta organización."));

        if (("owner".equalsIgnoreCase(target.getRol()) || "owner".equals(newRole)) && !"owner".equalsIgnoreCase(ctx.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OWNER_REQUIRED", "Solo un propietario puede modificar roles de propietario.");
        }

        if ("owner".equalsIgnoreCase(target.getRol()) && !"owner".equals(newRole)) {
            long owners = membershipRepository.countByOrganizationIdAndRolIgnoreCaseAndActivoTrue(organizationId, "owner");
            if (owners <= 1) {
                throw new ApiException(HttpStatus.CONFLICT, "LAST_OWNER", "No puedes degradar al último propietario sin asignar otro propietario primero.");
            }
        }

        String previousRole = target.getRol();
        target.setRol(newRole);
        membershipRepository.save(target);

        User targetUser = userRepository.findById(memberId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Usuario no encontrado."));
        if (organizationId.equals(targetUser.getOrganizacionId())) {
            targetUser.setRol(newRole);
            userRepository.save(targetUser);
        }

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "member.role", "members", memberId, "Rol cambiado de " + previousRole + " a " + newRole);

        return ResponseEntity.ok(Map.of(
                "id", targetUser.getId(),
                "email", targetUser.getEmail(),
                "name", targetUser.getNombre(),
                "role", target.getRol(),
                "createdAt", target.getCreadoEn().toString()
        ));
    }

    @DeleteMapping({"/organizations/{organizationId}/members/{memberId}", "/api/organizations/{organizationId}/members/{memberId}"})
    @Transactional
    public ResponseEntity<Void> removeMember(@PathVariable String organizationId, @PathVariable String memberId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, null, "members:write");
        Membership target = membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(memberId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "Miembro no encontrado."));

        if ("owner".equalsIgnoreCase(target.getRol())) {
            if (!"owner".equalsIgnoreCase(ctx.role())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "OWNER_REQUIRED", "Solo un propietario puede retirar a otro propietario.");
            }
            long owners = membershipRepository.countByOrganizationIdAndRolIgnoreCaseAndActivoTrue(organizationId, "owner");
            if (owners <= 1) {
                throw new ApiException(HttpStatus.CONFLICT, "LAST_OWNER", "No se puede eliminar al último propietario sin transferir la propiedad.");
            }
        }

        target.setActivo(false);
        membershipRepository.save(target);

        // Immediately invalidate sessions of revoked member (TEN-03-CA02)
        authService.revokeAllSessionsForUser(memberId, null);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "member.remove", "members", memberId, "Miembro retirado y sesiones revocadas");
        return ResponseEntity.noContent().build();
    }

    // ── Public invitation lookup & acceptance ────────────────────────────
    @GetMapping({"/invitations/{token}", "/api/invitations/{token}"})
    public ResponseEntity<Map<String, Object>> getInvitation(@PathVariable String token) {
        Invitation inv = invitationRepository.findByTokenHash(cryptoService.sha256Hex(token.trim()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "La invitación no existe o ya venció."));
        if (!inv.isPending()) {
            throw new ApiException(HttpStatus.GONE, "INVITATION_EXPIRED", "La invitación ya fue utilizada, revocada o venció.");
        }
        Organization org = organizationRepository.findById(inv.getOrganizationId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORGANIZATION_NOT_FOUND", "Organización no encontrada."));
        return ResponseEntity.ok(Map.of(
                "email", inv.getEmail(),
                "role", inv.getRol(),
                "organization", Map.of("id", org.getId(), "name", org.getNombre())
        ));
    }

    @PostMapping({"/invitations/accept", "/api/invitations/accept"})
    @Transactional
    public ResponseEntity<AuthResponseDto> acceptInvitation(@RequestBody Map<String, Object> body, HttpServletRequest httpRequest) {
        String token = body.get("token") == null ? "" : body.get("token").toString().trim();
        String name = body.get("name") == null ? "" : body.get("name").toString().trim();
        String password = body.get("password") == null ? "" : body.get("password").toString();

        if (token.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Token de invitación obligatorio.");
        }
        Invitation inv = invitationRepository.findByTokenHash(cryptoService.sha256Hex(token))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "Invitación inválida."));
        if (!inv.isPending()) {
            throw new ApiException(HttpStatus.GONE, "INVITATION_EXPIRED", "La invitación ya fue utilizada, revocada o venció.");
        }

        Organization org = organizationRepository.findById(inv.getOrganizationId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORGANIZATION_NOT_FOUND", "Organización no encontrada."));

        User user = userRepository.findByEmailIgnoreCase(inv.getEmail()).orElse(null);
        if (user == null) {
            if (name.length() < 2) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_NAME", "Ingresa tu nombre completo.");
            }
            if (password.length() < 8) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", "La contraseña debe tener al menos 8 caracteres.");
            }
            String userId = "usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            user = new User(userId, name, inv.getEmail(), passwordEncoder.encode(password), inv.getRol(), org.getId(), org.getNombre());
            user.setEmailVerificado(true);
            user.setTermsAcceptedVersion(termsVersion);
            user.setPrivacyAcceptedVersion(privacyVersion);
            user.setLegalAcceptedAt(LocalDateTime.now());
            userRepository.save(user);
        }

        // Single unique membership per (user, org)
        final String finalUserId = user.getId();
        Membership membership = membershipRepository.findByUserIdAndOrganizationId(finalUserId, org.getId())
                .orElseGet(() -> new Membership("mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10), finalUserId, org.getId(), inv.getRol()));
        membership.setRol(inv.getRol());
        membership.setActivo(true);
        membershipRepository.save(membership);

        inv.setAceptadaEn(LocalDateTime.now());
        invitationRepository.save(inv);

        auditService.recordSuccess(org.getId(), user.getId(), user.getEmail(),
                "invitation.accept", "members", inv.getId(), "Invitación aceptada con rol " + inv.getRol());

        AuthResponseDto session = authService.createSessionAndBuildResponse(user, org, membership, httpRequest);
        return ResponseEntity.ok(session);
    }
}
