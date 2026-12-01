package com.veltrix.suite.dto;

import java.time.LocalDateTime;
import java.util.List;

public class AuthDtos {

    public record LoginRequest(String email, String password, boolean rememberMe) {}

    public record RegisterRequest(
            String name,
            String email,
            String password,
            String organizationName,
            Boolean acceptTerms,
            Boolean acceptPrivacy
    ) {}

    public record UserDto(
            String id,
            String name,
            String email,
            String role,
            boolean platformAdmin,
            OrgDto organization,
            boolean mfaEnabled,
            boolean active,
            boolean emailVerified,
            String avatarUrl,
            String phone,
            String provider,
            LocalDateTime lastLogin
    ) {
        public UserDto(String id, String name, String email, String role, boolean platformAdmin, OrgDto organization, boolean mfaEnabled) {
            this(id, name, email, role, platformAdmin, organization, mfaEnabled, true, false, null, null, "LOCAL", null);
        }
    }

    public record OrgDto(
            String id,
            String name,
            List<String> modules,
            String plan
    ) {}

    public record AuthResponseDto(
            UserDto user,
            List<String> permissions,
            boolean mfaSetupRequired,
            String token
    ) {}

    public record MfaStatusDto(boolean enabled, boolean required, int backupCodesLeft) {}

    public record AccountSessionDto(
            String id,
            String ip,
            String userAgent,
            String createdAt,
            String expiresAt,
            boolean current
    ) {}
}
