package com.veltrix.suite.security;

import java.util.*;

/**
 * Authoritative server-side RBAC matrix per module & action (TEN-02).
 */
public final class PermissionMatrix {

    public static final Set<String> VALID_ROLES = Set.of(
            "owner", "admin", "director", "finance", "sales", "operations", "reader"
    );

    public static final List<String> ALL_MODULES = List.of(
            "crm", "finance", "projects", "automation", "knowledge", "reports", "integrations", "security"
    );

    private static final Map<String, Set<String>> ROLE_PERMISSIONS = Map.of(
            "owner", Set.of(
                    "dashboard:read",
                    "members:read", "members:write",
                    "organization:read", "organization:write", "organization:delete",
                    "crm:read", "crm:write",
                    "finance:read", "finance:write",
                    "projects:read", "projects:write",
                    "automation:read", "automation:write", "automation:approve",
                    "knowledge:read", "knowledge:write",
                    "reports:read", "reports:export",
                    "integrations:read", "integrations:write",
                    "security:read", "security:write",
                    "privacy:read", "privacy:write",
                    "agents:read", "agents:write"
            ),
            "admin", Set.of(
                    "dashboard:read",
                    "members:read", "members:write",
                    "organization:read", "organization:write",
                    "crm:read", "crm:write",
                    "finance:read", "finance:write",
                    "projects:read", "projects:write",
                    "automation:read", "automation:write", "automation:approve",
                    "knowledge:read", "knowledge:write",
                    "reports:read", "reports:export",
                    "integrations:read", "integrations:write",
                    "security:read", "security:write",
                    "privacy:read", "privacy:write",
                    "agents:read", "agents:write"
            ),
            "director", Set.of(
                    "dashboard:read",
                    "members:read",
                    "organization:read",
                    "crm:read", "crm:write",
                    "finance:read",
                    "projects:read", "projects:write",
                    "automation:read", "automation:approve",
                    "knowledge:read", "knowledge:write",
                    "reports:read", "reports:export",
                    "integrations:read",
                    "security:read",
                    "agents:read"
            ),
            "finance", Set.of(
                    "dashboard:read",
                    "members:read",
                    "finance:read", "finance:write",
                    "reports:read", "reports:export"
            ),
            "sales", Set.of(
                    "dashboard:read",
                    "members:read",
                    "crm:read", "crm:write",
                    "knowledge:read",
                    "reports:read"
            ),
            "operations", Set.of(
                    "dashboard:read",
                    "members:read",
                    "projects:read", "projects:write",
                    "knowledge:read", "knowledge:write",
                    "automation:read",
                    "reports:read"
            ),
            "reader", Set.of(
                    "dashboard:read",
                    "members:read",
                    "crm:read",
                    "finance:read",
                    "projects:read",
                    "knowledge:read",
                    "reports:read",
                    "automation:read",
                    "integrations:read",
                    "security:read"
            )
    );

    private PermissionMatrix() {}

    public static List<String> permissionsForRole(String role) {
        if (role == null) return Collections.emptyList();
        return new ArrayList<>(ROLE_PERMISSIONS.getOrDefault(role.toLowerCase(), Collections.emptySet()));
    }

    public static boolean hasPermission(String role, String permission) {
        if (role == null || permission == null) return false;
        return ROLE_PERMISSIONS.getOrDefault(role.toLowerCase(), Collections.emptySet()).contains(permission);
    }

    public static boolean isValidRole(String role) {
        return role != null && VALID_ROLES.contains(role.toLowerCase());
    }
}
