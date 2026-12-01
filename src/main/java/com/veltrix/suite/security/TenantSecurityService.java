package com.veltrix.suite.security;

import com.veltrix.suite.model.Membership;
import com.veltrix.suite.model.Organization;
import com.veltrix.suite.model.User;
import com.veltrix.suite.repository.MembershipRepository;
import com.veltrix.suite.repository.OrganizationRepository;
import com.veltrix.suite.repository.UserRepository;
import com.veltrix.suite.service.AuditService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Central enforcement of multi-tenant isolation (TEN-01), RBAC (TEN-02),
 * module entitlements (TEN-04), org suspension (TEN-05), and platform admin separation.
 */
@Service
public class TenantSecurityService {

    public record AccessContext(User user, Organization organization, Membership membership, String role) {}

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final AuditService auditService;
    private final Set<String> platformAdminEmails;

    public TenantSecurityService(
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            AuditService auditService,
            @Value("${veltrix.platform-admin-emails:}") String platformAdminEmailsRaw) {
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.auditService = auditService;
        this.platformAdminEmails = Arrays.stream(platformAdminEmailsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(String::toLowerCase)
                .collect(Collectors.toSet());
    }

    public User requireAuthenticatedUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Debes iniciar sesión para continuar.");
        }
        User user = userRepository.findByEmailIgnoreCase(auth.getName())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Sesión inválida."));
        if (!user.isActivo()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Tu cuenta se encuentra inactiva.");
        }
        return user;
    }

    public boolean isPlatformAdmin(User user) {
        if (user == null) return false;
        return user.isPlatformAdmin() || platformAdminEmails.contains(user.getEmail().toLowerCase());
    }

    public User requirePlatformAdmin() {
        User user = requireAuthenticatedUser();
        if (!isPlatformAdmin(user)) {
            auditService.recordDenied(
                    user.getOrganizacionId() != null ? user.getOrganizacionId() : "platform",
                    user.getId(), user.getEmail(),
                    "platform.access.denied", "platform", null,
                    "Usuario sin rol de administrador Veltrix intentó acceder a gestión de plataforma"
            );
            throw new ApiException(HttpStatus.FORBIDDEN, "PLATFORM_ADMIN_REQUIRED", "Solo el equipo de plataforma Veltrix puede realizar esta acción.");
        }
        return user;
    }

    /**
     * Enforces: authenticated user -> active membership in organizationId -> org exists & not suspended ->
     * optional module entitlement -> optional RBAC permission.
     */
    public AccessContext requireOrgAccess(String organizationId, String requiredModule, String requiredPermission) {
        return requireOrgAccess(organizationId, requiredModule, requiredPermission, false);
    }

    public AccessContext requireOrgAccess(String organizationId, String requiredModule, String requiredPermission, boolean allowWhenSuspended) {
        User user = requireAuthenticatedUser();

        Optional<Membership> membershipOpt = membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(user.getId(), organizationId);
        if (membershipOpt.isEmpty()) {
            auditService.recordDenied(
                    organizationId, user.getId(), user.getEmail(),
                    "tenant.access.denied", requiredModule != null ? requiredModule : "organization", organizationId,
                    "Intento de acceso cruzado a organización no autorizada"
            );
            throw new ApiException(HttpStatus.FORBIDDEN, "TENANT_ACCESS_DENIED", "No tienes acceso a esta organización.");
        }

        Organization org = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORGANIZATION_NOT_FOUND", "Organización no encontrada."));

        if (org.isSuspended() && !allowWhenSuspended) {
            auditService.recordDenied(
                    organizationId, user.getId(), user.getEmail(),
                    "organization.suspended.blocked", requiredModule != null ? requiredModule : "organization", organizationId,
                    "Operación bloqueada por organización suspendida"
            );
            throw new ApiException(HttpStatus.FORBIDDEN, "ORGANIZATION_SUSPENDED", "La organización se encuentra suspendida.");
        }

        if (requiredModule != null && !requiredModule.isBlank() && !org.hasModule(requiredModule)) {
            auditService.recordDenied(
                    organizationId, user.getId(), user.getEmail(),
                    "module.entitlement.denied", requiredModule, organizationId,
                    "Módulo no habilitado en el plan: " + requiredModule
            );
            throw new ApiException(HttpStatus.FORBIDDEN, "MODULE_NOT_ENABLED", "El módulo '" + requiredModule + "' no está habilitado en el plan de tu organización.");
        }

        Membership membership = membershipOpt.get();
        String role = membership.getRol();

        if (requiredPermission != null && !requiredPermission.isBlank() && !PermissionMatrix.hasPermission(role, requiredPermission)) {
            auditService.recordDenied(
                    organizationId, user.getId(), user.getEmail(),
                    "permission.denied", requiredModule != null ? requiredModule : "security", organizationId,
                    "Permiso requerido faltante: " + requiredPermission + " (rol=" + role + ")"
            );
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tu rol no tiene permiso para realizar esta acción.");
        }

        return new AccessContext(user, org, membership, role);
    }

    /**
     * Verifies that a fetched entity belongs to the requested tenant (prevents IDOR / ID manipulation).
     */
    public void verifyResourceTenant(String expectedOrgId, String actualOrgId, AccessContext ctx, String resource, String targetId) {
        if (actualOrgId == null || !actualOrgId.equals(expectedOrgId)) {
            auditService.recordDenied(
                    expectedOrgId, ctx.user().getId(), ctx.user().getEmail(),
                    "tenant.resource.mismatch", resource, targetId,
                    "Intento de manipulación de ID de recurso perteneciente a otra organización"
            );
            throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Recurso no encontrado.");
        }
    }
}
