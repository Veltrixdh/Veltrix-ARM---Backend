package com.veltrix.suite.service;

import com.veltrix.suite.dto.AuthDtos.*;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final int MAX_MFA_ATTEMPTS = 5;

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final UserSessionRepository sessionRepository;
    private final VerificationTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;
    private final CryptoService cryptoService;
    private final TotpService totpService;
    private final GoogleTokenVerifier googleTokenVerifier;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    private final boolean requireEmailVerification;
    private final boolean mfaRequiredForAdmins;
    private final String termsVersion;
    private final String privacyVersion;
    private final int loginMaxAttempts;
    private final long loginLockMs;

    private final Map<String, AtomicInteger> loginAttempts = new ConcurrentHashMap<>();
    private final Map<String, Long> lockedUntil = new ConcurrentHashMap<>();

    // Holds last generated raw token only in non-prod test/dev environments for automated testing without logging secrets
    private final Map<String, String> lastIssuedDevTokens = new ConcurrentHashMap<>();
    private final String environment;

    public AuthService(
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            UserSessionRepository sessionRepository,
            VerificationTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            JwtUtils jwtUtils,
            CryptoService cryptoService,
            TotpService totpService,
            GoogleTokenVerifier googleTokenVerifier,
            TenantSecurityService tenantSecurity,
            AuditService auditService,
            @Value("${veltrix.require-email-verification:false}") boolean requireEmailVerification,
            @Value("${veltrix.mfa-required-for-admins:false}") boolean mfaRequiredForAdmins,
            @Value("${veltrix.legal.terms-version:2026-11-30-v2.0}") String termsVersion,
            @Value("${veltrix.legal.privacy-version:2026-11-30-v2.0}") String privacyVersion,
            @Value("${veltrix.rate-limit.login-max-attempts:5}") int loginMaxAttempts,
            @Value("${veltrix.rate-limit.login-lock-minutes:15}") int loginLockMinutes,
            @Value("${veltrix.environment:dev}") String environment) {
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.sessionRepository = sessionRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtils = jwtUtils;
        this.cryptoService = cryptoService;
        this.totpService = totpService;
        this.googleTokenVerifier = googleTokenVerifier;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
        this.requireEmailVerification = requireEmailVerification;
        this.mfaRequiredForAdmins = mfaRequiredForAdmins;
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
        this.loginMaxAttempts = loginMaxAttempts;
        this.loginLockMs = loginLockMinutes * 60_000L;
        this.environment = environment;
    }

    public Optional<String> getDevIssuedToken(String key) {
        if ("prod".equalsIgnoreCase(environment)) return Optional.empty();
        return Optional.ofNullable(lastIssuedDevTokens.get(key));
    }

    @Transactional
    public Map<String, Object> register(RegisterRequest req, HttpServletRequest httpRequest) {
        if (req.name() == null || req.name().trim().length() < 2) {
            throw fieldError(HttpStatus.BAD_REQUEST, "INVALID_NAME", "name", "Ingresa tu nombre completo (mínimo 2 caracteres).");
        }
        String email = req.email() == null ? "" : req.email().trim().toLowerCase();
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw fieldError(HttpStatus.BAD_REQUEST, "INVALID_EMAIL", "email", "Ingresa un correo electrónico válido.");
        }
        validatePasswordPolicy(req.password(), 8, "password");

        if (Boolean.FALSE.equals(req.acceptTerms()) || Boolean.FALSE.equals(req.acceptPrivacy())) {
            throw fieldError(HttpStatus.BAD_REQUEST, "LEGAL_CONSENT_REQUIRED", "acceptTerms", "Debes aceptar los términos y la política de privacidad.");
        }

        if (userRepository.existsByEmailIgnoreCase(email)) {
            auditService.recordFailed("system", null, email, "account.register.duplicate", "account", null, "Intento de registro con correo ya existente");
            throw fieldError(HttpStatus.CONFLICT, "REGISTRATION_UNAVAILABLE", "email", "No fue posible completar el registro con este correo. Inicia sesión o recupera tu acceso.");
        }

        String orgId = "org_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String userId = "usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String orgName = (req.organizationName() != null && !req.organizationName().isBlank())
                ? req.organizationName().trim()
                : req.name().trim() + " Workspace";

        Organization org = new Organization(orgId, orgName, "starter", PermissionMatrix.ALL_MODULES);
        organizationRepository.save(org);

        User user = new User(userId, req.name().trim(), email, passwordEncoder.encode(req.password()), "owner", orgId, orgName);
        user.setEmailVerificado(!requireEmailVerification);
        user.setTermsAcceptedVersion(termsVersion);
        user.setPrivacyAcceptedVersion(privacyVersion);
        user.setLegalAcceptedAt(LocalDateTime.now());
        user.setPlatformAdmin(tenantSecurity.isPlatformAdmin(user));
        userRepository.save(user);

        Membership membership = new Membership("mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10), userId, orgId, "owner");
        membershipRepository.save(membership);

        auditService.recordSuccess(orgId, userId, email, "account.register", "account", userId,
                "Empresa y propietario creados; términos=" + termsVersion + ", privacidad=" + privacyVersion);

        if (requireEmailVerification) {
            String rawToken = issueVerificationToken(userId, orgId, "EMAIL_VERIFY", 24 * 60);
            if (!"prod".equalsIgnoreCase(environment)) {
                lastIssuedDevTokens.put("verify:" + email, rawToken);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "Cuenta creada. Revisa tu correo para verificar tu dirección antes de iniciar sesión.");
            result.put("verificationRequired", true);
            result.put("organizationId", orgId);
            return result;
        }

        AuthResponseDto session = createSessionAndBuildResponse(user, org, membership, httpRequest);
        return Map.of(
                "message", "Usuario registrado exitosamente",
                "session", session
        );
    }

    @Transactional
    public Map<String, Object> verifyEmail(String rawToken, HttpServletRequest httpRequest) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "El enlace de verificación es inválido.");
        }
        String hash = cryptoService.sha256Hex(rawToken.trim());
        VerificationToken vt = tokenRepository.findByTokenHashAndTipo(hash, "EMAIL_VERIFY")
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "El enlace de verificación es inválido o ya fue utilizado."));

        if (!vt.isValidNow()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_EXPIRED_OR_USED", "El enlace de verificación venció o ya fue utilizado.");
        }

        User user = userRepository.findById(vt.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Cuenta no encontrada."));

        vt.setUsadoEn(LocalDateTime.now());
        tokenRepository.save(vt);

        user.setEmailVerificado(true);
        userRepository.save(user);

        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(),
                "account.email_verified", "account", user.getId(), "Correo verificado mediante token de un solo uso");

        Organization org = organizationRepository.findById(user.getOrganizacionId()).orElse(null);
        Membership membership = membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(user.getId(), user.getOrganizacionId()).orElse(null);
        if (org != null && membership != null) {
            AuthResponseDto session = createSessionAndBuildResponse(user, org, membership, httpRequest);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("verified", true);
            resp.put("user", session.user());
            resp.put("permissions", session.permissions());
            resp.put("mfaSetupRequired", session.mfaSetupRequired());
            resp.put("token", session.token());
            return resp;
        }
        return Map.of("verified", true);
    }

    @Transactional
    public Map<String, String> resendVerification(String rawEmail) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase();
        userRepository.findByEmailIgnoreCase(email).ifPresent(user -> {
            if (!user.isEmailVerificado() && user.isActivo()) {
                invalidatePreviousTokens(user.getId(), "EMAIL_VERIFY");
                String rawToken = issueVerificationToken(user.getId(), user.getOrganizacionId(), "EMAIL_VERIFY", 24 * 60);
                if (!"prod".equalsIgnoreCase(environment)) {
                    lastIssuedDevTokens.put("verify:" + email, rawToken);
                }
                auditService.recordSuccess(user.getOrganizacionId(), user.getId(), email,
                        "account.verify_resend", "account", user.getId(), "Reenvío de token de verificación");
            }
        });
        return Map.of("message", "Si la cuenta existe y está pendiente de verificación, enviamos un nuevo enlace.");
    }

    @Transactional
    public Object login(LoginRequest req, HttpServletRequest httpRequest) {
        String email = req.email() == null ? "" : req.email().trim().toLowerCase();
        if (email.isBlank()) {
            throw fieldError(HttpStatus.BAD_REQUEST, "EMPTY_EMAIL", "email", "El correo electrónico es obligatorio.");
        }
        if (req.password() == null || req.password().isBlank()) {
            throw fieldError(HttpStatus.BAD_REQUEST, "EMPTY_PASSWORD", "password", "La contraseña es obligatoria.");
        }

        if (isLocked(email)) {
            auditService.recordDenied("system", null, email, "session.login.locked", "session", null, "Intento de login sobre cuenta temporalmente bloqueada");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Demasiados intentos fallidos. Intenta nuevamente en unos minutos.");
        }

        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(email);
        if (userOpt.isEmpty() || !passwordEncoder.matches(req.password(), userOpt.get().getPassword())) {
            recordAttempt(email, false);
            auditService.recordFailed(
                    userOpt.map(User::getOrganizacionId).orElse("system"),
                    userOpt.map(User::getId).orElse(null),
                    email, "session.login.failed", "session", null, "Credenciales inválidas"
            );
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Correo o contraseña incorrectos.");
        }

        User user = userOpt.get();
        if (!user.isActivo()) {
            auditService.recordDenied(user.getOrganizacionId(), user.getId(), email, "session.login.inactive", "session", user.getId(), "Cuenta inactiva");
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Tu cuenta se encuentra inactiva o suspendida.");
        }

        if (requireEmailVerification && !user.isEmailVerificado()) {
            auditService.recordDenied(user.getOrganizacionId(), user.getId(), email, "session.login.unverified", "session", user.getId(), "Correo no verificado");
            throw new ApiException(HttpStatus.FORBIDDEN, "email_not_verified", "Debes verificar tu correo electrónico antes de iniciar sesión.");
        }

        Membership membership = resolveActiveMembership(user);
        Organization org = organizationRepository.findById(membership.getOrganizationId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "ORGANIZATION_NOT_FOUND", "Organización no disponible."));

        recordAttempt(email, true);

        // If MFA is enabled, issue challenge and do NOT grant full session yet (ACC-05-CA02)
        if (user.isMfaEnabled()) {
            invalidatePreviousTokens(user.getId(), "MFA_CHALLENGE");
            String rawChallenge = issueVerificationToken(user.getId(), org.getId(), "MFA_CHALLENGE", 10);
            auditService.recordSuccess(org.getId(), user.getId(), email, "session.mfa.challenge", "session", user.getId(), "Desafío MFA emitido");
            return Map.of("mfaRequired", true, "challenge", rawChallenge);
        }

        user.setUltimoLogin(LocalDateTime.now());
        userRepository.save(user);
        AuthResponseDto resp = createSessionAndBuildResponse(user, org, membership, httpRequest);
        auditService.recordSuccess(org.getId(), user.getId(), email, "session.login", "session", user.getId(), "Inicio de sesión exitoso");
        return resp;
    }

    @Transactional
    public AuthResponseDto googleLogin(Map<String, Object> body, HttpServletRequest httpRequest) {
        String idToken = body != null && body.get("idToken") != null ? body.get("idToken").toString() : null;
        String nonce = body != null && body.get("nonce") != null ? body.get("nonce").toString() : null;

        // Strictly reject bodies with forged email/sub or missing/invalid cryptographic token (ACC-03-CA02)
        GoogleTokenVerifier.VerifiedGoogleIdentity identity = googleTokenVerifier.verifyIdToken(idToken, nonce)
                .orElseThrow(() -> {
                    auditService.recordDenied("system", null, "oauth-google", "session.google.rejected", "session", null, "Token de identidad Google inválido o ausente");
                    return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Token de identidad de Google inválido, expirado o no verificado.");
                });

        User user = userRepository.findByEmailIgnoreCase(identity.email()).orElse(null);
        Organization org;
        Membership membership;

        if (user == null) {
            String orgId = "org_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            String userId = "usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
            org = new Organization(orgId, identity.name() + " Workspace", "starter", PermissionMatrix.ALL_MODULES);
            organizationRepository.save(org);

            user = new User(userId, identity.name(), identity.email(), passwordEncoder.encode(cryptoService.generateSecureToken(32)), "owner", orgId, org.getNombre());
            user.setProveedor("GOOGLE");
            user.setGoogleId(identity.sub());
            user.setFotoPerfil(identity.picture());
            user.setEmailVerificado(true);
            user.setActivo(true);
            user.setTermsAcceptedVersion(termsVersion);
            user.setPrivacyAcceptedVersion(privacyVersion);
            user.setLegalAcceptedAt(LocalDateTime.now());
            user.setPlatformAdmin(tenantSecurity.isPlatformAdmin(user));
            userRepository.save(user);

            membership = new Membership("mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10), userId, orgId, "owner");
            membershipRepository.save(membership);
        } else {
            if (!user.isActivo()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Tu cuenta se encuentra inactiva.");
            }
            // Account linking: verified Google sub check & NEVER elevates role (ACC-03-CA03)
            if (user.getGoogleId() != null && !user.getGoogleId().equals(identity.sub())) {
                auditService.recordDenied(user.getOrganizacionId(), user.getId(), user.getEmail(),
                        "session.google.sub_mismatch", "session", user.getId(), "Sub de Google no coincide con cuenta vinculada");
                throw new ApiException(HttpStatus.UNAUTHORIZED, "GOOGLE_IDENTITY_MISMATCH", "No se pudo verificar la vinculación con Google.");
            }
            user.setGoogleId(identity.sub());
            if (identity.picture() != null) user.setFotoPerfil(identity.picture());
            user.setEmailVerificado(true);
            user.setUltimoLogin(LocalDateTime.now());
            userRepository.save(user);

            membership = resolveActiveMembership(user);
            org = organizationRepository.findById(membership.getOrganizationId())
                    .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "ORGANIZATION_NOT_FOUND", "Organización no disponible."));
        }

        AuthResponseDto resp = createSessionAndBuildResponse(user, org, membership, httpRequest);
        auditService.recordSuccess(org.getId(), user.getId(), user.getEmail(), "session.google.login", "session", user.getId(), "Inicio de sesión Google verificado");
        return resp;
    }

    @Transactional
    public void logout(HttpServletRequest httpRequest) {
        String tokenId = (String) httpRequest.getAttribute(JwtAuthenticationFilter.ATTR_TOKEN_ID);
        if (tokenId != null) {
            sessionRepository.findByTokenId(tokenId).ifPresent(session -> {
                session.setRevocadoEn(LocalDateTime.now());
                sessionRepository.save(session);
                userRepository.findById(session.getUserId()).ifPresent(u ->
                        auditService.recordSuccess(session.getOrganizationId(), u.getId(), u.getEmail(), "session.logout", "session", session.getId(), "Sesión cerrada y revocada"));
            });
        }
    }

    public AuthResponseDto getCurrentSession() {
        User user = tenantSecurity.requireAuthenticatedUser();
        Membership membership = resolveActiveMembership(user);
        Organization org = organizationRepository.findById(membership.getOrganizationId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "ORGANIZATION_NOT_FOUND", "Organización no encontrada."));
        return buildAuthResponse(user, org, membership, null);
    }

    // ── Password Recovery (ACC-04) ───────────────────────────────────────
    @Transactional
    public Map<String, String> requestPasswordRecovery(String rawEmail) {
        String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase();
        userRepository.findByEmailIgnoreCase(email).ifPresent(user -> {
            if (user.isActivo()) {
                invalidatePreviousTokens(user.getId(), "PASSWORD_RESET");
                String rawToken = issueVerificationToken(user.getId(), user.getOrganizacionId(), "PASSWORD_RESET", 60);
                if (!"prod".equalsIgnoreCase(environment)) {
                    lastIssuedDevTokens.put("recovery:" + email, rawToken);
                }
                auditService.recordSuccess(user.getOrganizacionId(), user.getId(), email,
                        "password.recovery.requested", "account", user.getId(), "Solicitud de restablecimiento procesada");
            }
        });
        return Map.of("message", "Si el correo está registrado, enviaremos instrucciones para restablecer tu contraseña.");
    }

    @Transactional
    public Map<String, String> confirmPasswordRecovery(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "El token de recuperación es inválido.");
        }
        validatePasswordPolicy(newPassword, 8, "password");

        String hash = cryptoService.sha256Hex(rawToken.trim());
        VerificationToken vt = tokenRepository.findByTokenHashAndTipo(hash, "PASSWORD_RESET")
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "El enlace de recuperación es inválido o ya fue utilizado."));

        if (!vt.isValidNow()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOKEN_EXPIRED_OR_USED", "El enlace de recuperación venció o ya fue utilizado.");
        }

        User user = userRepository.findById(vt.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Usuario no encontrado."));

        vt.setUsadoEn(LocalDateTime.now());
        tokenRepository.save(vt);

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        // Revoke ALL prior sessions (ACC-04-CA03)
        int closed = revokeAllSessionsForUser(user.getId(), null);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(),
                "password.reset", "account", user.getId(), "Contraseña restablecida; sesiones revocadas=" + closed);

        return Map.of("message", "Contraseña actualizada exitosamente. Inicia sesión con tu nueva clave.");
    }

    // ── 2FA TOTP & Backup Codes (ACC-05) ─────────────────────────────────
    public MfaStatusDto getMfaStatus() {
        User user = tenantSecurity.requireAuthenticatedUser();
        int left = parseBackupHashes(user.getMfaBackupCodes()).size();
        boolean required = mfaRequiredForAdmins && isAdminOrOwner(user);
        return new MfaStatusDto(user.isMfaEnabled(), required, left);
    }

    @Transactional
    public Map<String, String> startMfaSetup() {
        User user = tenantSecurity.requireAuthenticatedUser();
        String secret = totpService.generateBase32Secret();
        user.setMfaPendingSecretEncrypted(cryptoService.encrypt(secret));
        userRepository.save(user);
        String otpauthUrl = totpService.buildOtpAuthUrl("Veltrix Suite", user.getEmail(), secret);
        return Map.of("secret", secret, "otpauthUrl", otpauthUrl);
    }

    @Transactional
    public Map<String, Object> enableMfa(String code) {
        User user = tenantSecurity.requireAuthenticatedUser();
        if (user.getMfaPendingSecretEncrypted() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MFA_NOT_INITIALIZED", "Primero inicia la configuración de 2FA.");
        }
        String secret = cryptoService.decrypt(user.getMfaPendingSecretEncrypted());
        if (!totpService.verifyCode(secret, code)) {
            auditService.recordFailed(user.getOrganizacionId(), user.getId(), user.getEmail(), "mfa.enable.failed", "security", user.getId(), "Código TOTP inválido al activar 2FA");
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOTP", "El código de verificación no es válido.");
        }

        List<String> backupCodes = totpService.generateBackupCodes(8);
        List<String> hashed = backupCodes.stream().map(c -> cryptoService.sha256Hex(normalizeBackupCode(c))).toList();

        user.setMfaSecretEncrypted(user.getMfaPendingSecretEncrypted());
        user.setMfaPendingSecretEncrypted(null);
        user.setMfaBackupCodes(String.join(",", hashed));
        user.setMfaEnabled(true);
        userRepository.save(user);

        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "mfa.enabled", "security", user.getId(), "2FA TOTP activado con 8 códigos de respaldo");
        return Map.of("backupCodes", backupCodes);
    }

    @Transactional
    public AuthResponseDto verifyMfaChallenge(String challenge, String code, HttpServletRequest httpRequest) {
        if (challenge == null || challenge.isBlank() || code == null || code.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MFA_REQUEST", "Desafío y código son obligatorios.");
        }
        String hash = cryptoService.sha256Hex(challenge.trim());
        VerificationToken vt = tokenRepository.findByTokenHashAndTipo(hash, "MFA_CHALLENGE")
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CHALLENGE", "Desafío MFA inválido o expirado."));

        if (!vt.isValidNow()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "CHALLENGE_EXPIRED", "El desafío MFA venció. Vuelve a iniciar sesión.");
        }
        if (vt.getIntentos() >= MAX_MFA_ATTEMPTS) {
            vt.setUsadoEn(LocalDateTime.now());
            tokenRepository.save(vt);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MFA_LOCKED", "Demasiados códigos MFA incorrectos. Vuelve a iniciar sesión.");
        }

        User user = userRepository.findById(vt.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "Cuenta no encontrada."));

        boolean valid = verifyTotpOrConsumeBackupCode(user, code);
        if (!valid) {
            vt.setIntentos(vt.getIntentos() + 1);
            tokenRepository.save(vt);
            auditService.recordFailed(user.getOrganizacionId(), user.getId(), user.getEmail(), "mfa.verify.failed", "session", user.getId(), "Código MFA incorrecto");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_MFA_CODE", "El código ingresado no es válido.");
        }

        vt.setUsadoEn(LocalDateTime.now());
        tokenRepository.save(vt);

        user.setUltimoLogin(LocalDateTime.now());
        userRepository.save(user);

        Membership membership = resolveActiveMembership(user);
        Organization org = organizationRepository.findById(membership.getOrganizationId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "ORGANIZATION_NOT_FOUND", "Organización no disponible."));

        AuthResponseDto resp = createSessionAndBuildResponse(user, org, membership, httpRequest);
        auditService.recordSuccess(org.getId(), user.getId(), user.getEmail(), "session.login.mfa", "session", user.getId(), "Inicio de sesión verificado con 2FA");
        return resp;
    }

    @Transactional
    public Map<String, Object> regenerateBackupCodes(String code) {
        User user = tenantSecurity.requireAuthenticatedUser();
        if (!user.isMfaEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MFA_NOT_ENABLED", "El doble factor no está activo.");
        }
        String secret = cryptoService.decrypt(user.getMfaSecretEncrypted());
        if (!totpService.verifyCode(secret, code)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOTP", "Código de verificación inválido.");
        }
        List<String> backupCodes = totpService.generateBackupCodes(8);
        List<String> hashed = backupCodes.stream().map(c -> cryptoService.sha256Hex(normalizeBackupCode(c))).toList();
        user.setMfaBackupCodes(String.join(",", hashed));
        userRepository.save(user);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "mfa.backup_codes.regenerated", "security", user.getId(), "Códigos de respaldo regenerados");
        return Map.of("backupCodes", backupCodes);
    }

    @Transactional
    public void disableMfa(String password, String code) {
        User user = tenantSecurity.requireAuthenticatedUser();
        if (!user.isMfaEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MFA_NOT_ENABLED", "El doble factor no está activo.");
        }
        if (mfaRequiredForAdmins && isAdminOrOwner(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "MFA_REQUIRED", "El doble factor es obligatorio para tu rol.");
        }
        if (password == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Contraseña incorrecta.");
        }
        if (!verifyTotpOrConsumeBackupCode(user, code)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_MFA_CODE", "Código MFA inválido.");
        }
        user.setMfaEnabled(false);
        user.setMfaSecretEncrypted(null);
        user.setMfaBackupCodes(null);
        userRepository.save(user);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "mfa.disabled", "security", user.getId(), "2FA desactivado tras reautenticación");
    }

    // ── Sessions & Password Change (ACC-06) & Account Deletion (SEC-04) ──
    public List<AccountSessionDto> listOwnSessions(HttpServletRequest httpRequest) {
        User user = tenantSecurity.requireAuthenticatedUser();
        String currentSessionId = (String) httpRequest.getAttribute(JwtAuthenticationFilter.ATTR_SESSION_ID);
        return sessionRepository.findByUserIdOrderByCreadoEnDesc(user.getId()).stream()
                .filter(UserSession::isActive)
                .map(s -> new AccountSessionDto(
                        s.getId(),
                        s.getIp(),
                        s.getUserAgent(),
                        s.getCreadoEn().toString(),
                        s.getExpiraEn().toString(),
                        s.getId().equals(currentSessionId)
                ))
                .toList();
    }

    @Transactional
    public void revokeOwnSession(String sessionId) {
        User user = tenantSecurity.requireAuthenticatedUser();
        UserSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Sesión no encontrada."));
        if (!session.getUserId().equals(user.getId())) {
            auditService.recordDenied(user.getOrganizacionId(), user.getId(), user.getEmail(),
                    "session.revoke.denied", "session", sessionId, "Intento de revocar sesión de otro usuario");
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "No puedes revocar sesiones de otra cuenta.");
        }
        session.setRevocadoEn(LocalDateTime.now());
        sessionRepository.save(session);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "session.revoked", "session", sessionId, "Sesión revocada por el usuario");
    }

    @Transactional
    public Map<String, Integer> revokeOtherSessions(HttpServletRequest httpRequest) {
        User user = tenantSecurity.requireAuthenticatedUser();
        String currentSessionId = (String) httpRequest.getAttribute(JwtAuthenticationFilter.ATTR_SESSION_ID);
        int closed = revokeAllSessionsForUser(user.getId(), currentSessionId);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "session.revoke_others", "session", user.getId(), "Sesiones cerradas=" + closed);
        return Map.of("closedSessions", closed);
    }

    @Transactional
    public Map<String, Integer> changePassword(String currentPassword, String newPassword, HttpServletRequest httpRequest) {
        User user = tenantSecurity.requireAuthenticatedUser();
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw fieldError(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "currentPassword", "La contraseña actual es incorrecta.");
        }
        validatePasswordPolicy(newPassword, 8, "newPassword");
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        String currentSessionId = (String) httpRequest.getAttribute(JwtAuthenticationFilter.ATTR_SESSION_ID);
        int closed = revokeAllSessionsForUser(user.getId(), currentSessionId);
        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), user.getEmail(), "password.change", "account", user.getId(), "Contraseña actualizada; otras sesiones cerradas=" + closed);
        return Map.of("closedSessions", closed);
    }

    @Transactional
    public void deleteOwnAccount(String password) {
        User user = tenantSecurity.requireAuthenticatedUser();
        if (password == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Contraseña incorrecta.");
        }
        // Prevent last owner from deleting account without transferring ownership (SEC-04-CA01, TEN-03-CA03)
        List<Membership> memberships = membershipRepository.findByUserIdAndActivoTrue(user.getId());
        for (Membership m : memberships) {
            if ("owner".equalsIgnoreCase(m.getRol())) {
                long owners = membershipRepository.countByOrganizationIdAndRolIgnoreCaseAndActivoTrue(m.getOrganizationId(), "owner");
                if (owners <= 1) {
                    throw new ApiException(HttpStatus.CONFLICT, "LAST_OWNER", "Eres el único propietario de tu organización. Transfiere la propiedad o programa la eliminación de la organización primero.");
                }
            }
        }
        for (Membership m : memberships) {
            m.setActivo(false);
            membershipRepository.save(m);
        }
        revokeAllSessionsForUser(user.getId(), null);
        user.setActivo(false);
        user.setEmail("deleted+" + user.getId() + "@anon.veltrix.local");
        user.setNombre("Cuenta eliminada");
        user.setMfaEnabled(false);
        user.setMfaSecretEncrypted(null);
        user.setMfaBackupCodes(null);
        userRepository.save(user);

        auditService.recordSuccess(user.getOrganizacionId(), user.getId(), "deleted", "account.delete", "account", user.getId(), "Cuenta desactivada y anonimizada por solicitud del titular");
    }

    // ── Helpers ──────────────────────────────────────────────────────────
    public AuthResponseDto createSessionAndBuildResponse(User user, Organization org, Membership membership, HttpServletRequest httpRequest) {
        String tokenId = UUID.randomUUID().toString();
        String sessionId = "sess_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        LocalDateTime expiresAt = LocalDateTime.now().plusSeconds(jwtUtils.getExpirationMs() / 1000L);
        String ip = httpRequest != null ? httpRequest.getRemoteAddr() : null;
        String ua = httpRequest != null ? httpRequest.getHeader("User-Agent") : null;
        if (ua != null && ua.length() > 490) ua = ua.substring(0, 490);

        UserSession session = new UserSession(sessionId, user.getId(), org.getId(), tokenId, ip, ua, expiresAt);
        sessionRepository.save(session);

        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                user.getEmail(),
                user.getPassword(),
                Collections.singletonList(() -> "ROLE_" + membership.getRol().toUpperCase())
        );
        String jwt = jwtUtils.generateToken(userDetails, user.getId(), org.getId(), tokenId);
        return buildAuthResponse(user, org, membership, jwt);
    }

    public AuthResponseDto buildAuthResponse(User user, Organization org, Membership membership, String token) {
        OrgDto orgDto = new OrgDto(org.getId(), org.getNombre(), org.getModuleList(), org.getPlan());
        boolean platformAdmin = tenantSecurity.isPlatformAdmin(user);
        UserDto userDto = new UserDto(
                user.getId(),
                user.getNombre(),
                user.getEmail(),
                membership.getRol(),
                platformAdmin,
                orgDto,
                user.isMfaEnabled(),
                user.isActivo(),
                user.isEmailVerificado(),
                user.getFotoPerfil(),
                user.getTelefono(),
                user.getProveedor(),
                user.getUltimoLogin()
        );
        boolean mfaSetupRequired = mfaRequiredForAdmins && !user.isMfaEnabled() && isAdminOrOwnerRole(membership.getRol());
        return new AuthResponseDto(
                userDto,
                PermissionMatrix.permissionsForRole(membership.getRol()),
                mfaSetupRequired,
                token
        );
    }

    public int revokeAllSessionsForUser(String userId, String keepSessionId) {
        List<UserSession> active = sessionRepository.findByUserIdAndRevocadoEnIsNull(userId);
        int closed = 0;
        LocalDateTime now = LocalDateTime.now();
        for (UserSession s : active) {
            if (keepSessionId != null && keepSessionId.equals(s.getId())) continue;
            s.setRevocadoEn(now);
            sessionRepository.save(s);
            closed++;
        }
        return closed;
    }

    public int revokeAllSessionsForOrganization(String organizationId) {
        List<UserSession> active = sessionRepository.findByOrganizationIdAndRevocadoEnIsNull(organizationId);
        int closed = 0;
        LocalDateTime now = LocalDateTime.now();
        for (UserSession s : active) {
            s.setRevocadoEn(now);
            sessionRepository.save(s);
            closed++;
        }
        return closed;
    }

    private Membership resolveActiveMembership(User user) {
        if (user.getOrganizacionId() != null) {
            Optional<Membership> primary = membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(user.getId(), user.getOrganizacionId());
            if (primary.isPresent()) return primary.get();
        }
        return membershipRepository.findByUserIdAndActivoTrue(user.getId()).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "NO_ACTIVE_MEMBERSHIP", "Tu cuenta no tiene una membresía activa en ninguna organización."));
    }

    private boolean verifyTotpOrConsumeBackupCode(User user, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) return false;
        if (user.getMfaSecretEncrypted() != null) {
            String secret = cryptoService.decrypt(user.getMfaSecretEncrypted());
            if (totpService.verifyCode(secret, rawCode)) {
                return true;
            }
        }
        String candidateHash = cryptoService.sha256Hex(normalizeBackupCode(rawCode));
        List<String> hashes = new ArrayList<>(parseBackupHashes(user.getMfaBackupCodes()));
        if (hashes.remove(candidateHash)) {
            user.setMfaBackupCodes(String.join(",", hashes));
            userRepository.save(user);
            return true;
        }
        return false;
    }

    private List<String> parseBackupHashes(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private String normalizeBackupCode(String code) {
        return code.trim().toUpperCase().replaceAll("[^A-Z0-9]", "");
    }

    private String issueVerificationToken(String userId, String orgId, String tipo, int ttlMinutes) {
        String raw = cryptoService.generateSecureToken(32);
        String hash = cryptoService.sha256Hex(raw);
        VerificationToken vt = new VerificationToken(
                "tok_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                userId, orgId, tipo, hash, LocalDateTime.now().plusMinutes(ttlMinutes)
        );
        tokenRepository.save(vt);
        return raw;
    }

    private void invalidatePreviousTokens(String userId, String tipo) {
        LocalDateTime now = LocalDateTime.now();
        for (VerificationToken t : tokenRepository.findByUserIdAndTipoAndUsadoEnIsNull(userId, tipo)) {
            t.setUsadoEn(now);
            tokenRepository.save(t);
        }
    }

    private void validatePasswordPolicy(String password, int minLen, String field) {
        if (password == null || password.length() < minLen) {
            throw fieldError(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", field, "La contraseña debe tener al menos " + minLen + " caracteres.");
        }
    }

    private ApiException fieldError(HttpStatus status, String code, String field, String message) {
        return new ApiException(status, code, message, List.of(Map.of("field", field, "message", message)));
    }

    private boolean isLocked(String email) {
        Long until = lockedUntil.get(email);
        if (until == null) return false;
        if (System.currentTimeMillis() < until) return true;
        lockedUntil.remove(email);
        loginAttempts.remove(email);
        return false;
    }

    private void recordAttempt(String email, boolean success) {
        if (success) {
            loginAttempts.remove(email);
            lockedUntil.remove(email);
            return;
        }
        AtomicInteger n = loginAttempts.computeIfAbsent(email, k -> new AtomicInteger(0));
        if (n.incrementAndGet() >= loginMaxAttempts) {
            lockedUntil.put(email, System.currentTimeMillis() + loginLockMs);
        }
    }

    private boolean isAdminOrOwner(User user) {
        return isAdminOrOwnerRole(user.getRol());
    }

    private boolean isAdminOrOwnerRole(String role) {
        return "owner".equalsIgnoreCase(role) || "admin".equalsIgnoreCase(role);
    }
}
