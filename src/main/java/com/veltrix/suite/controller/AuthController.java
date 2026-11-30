package com.veltrix.suite.controller;

import com.veltrix.suite.dto.AuthDtos.*;
import com.veltrix.suite.model.User;
import com.veltrix.suite.repository.UserRepository;
import com.veltrix.suite.security.JwtUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping({"/auth", "/api/auth"})
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;

    // ── Brute-force protection (Inspirado en arquitectura Mercatto) ───
    private static final int MAX_INTENTOS = 5;
    private static final long BLOQUEO_MS = 15 * 60 * 1000L;
    private final Map<String, java.util.concurrent.atomic.AtomicInteger> intentos = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> bloqueadoHasta = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean estaBloqueado(String email) {
        Long hasta = bloqueadoHasta.get(email);
        if (hasta == null) return false;
        if (System.currentTimeMillis() < hasta) return true;
        bloqueadoHasta.remove(email);
        intentos.remove(email);
        return false;
    }

    private void registrarIntento(String email, boolean exitoso) {
        if (exitoso) {
            intentos.remove(email);
            bloqueadoHasta.remove(email);
            return;
        }
        java.util.concurrent.atomic.AtomicInteger n = intentos.computeIfAbsent(email, k -> new java.util.concurrent.atomic.AtomicInteger(0));
        if (n.incrementAndGet() >= MAX_INTENTOS) {
            bloqueadoHasta.put(email, System.currentTimeMillis() + BLOQUEO_MS);
        }
    }

    private static final List<String> DEFAULT_MODULES = Arrays.asList(
            "agents", "crm", "finance", "projects", "automation",
            "knowledge", "reports", "integrations", "security"
    );

    public AuthController(
            AuthenticationManager authenticationManager,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtUtils jwtUtils) {
        this.authenticationManager = authenticationManager;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtils = jwtUtils;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        if (request.email() == null || request.email().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "field", "email",
                    "code", "EMPTY_EMAIL",
                    "message", "El correo electrónico es obligatorio.",
                    "details", Map.of("fields", List.of(Map.of("field", "email", "message", "El correo es obligatorio.")))
            ));
        }

        if (request.password() == null || request.password().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "field", "password",
                    "code", "EMPTY_PASSWORD",
                    "message", "La contraseña es obligatoria.",
                    "details", Map.of("fields", List.of(Map.of("field", "password", "message", "La contraseña es obligatoria.")))
            ));
        }

        String email = request.email().trim().toLowerCase();

        // 0. Protección contra fuerza bruta (Mercatto logic)
        if (estaBloqueado(email)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                    "field", "password",
                    "code", "TOO_MANY_ATTEMPTS",
                    "message", "Demasiados intentos fallidos. Tu cuenta ha sido bloqueada temporalmente por 15 minutos por seguridad.",
                    "details", Map.of("fields", List.of(Map.of("field", "password", "message", "Cuenta bloqueada temporalmente por seguridad.")))
            ));
        }

        // 1. Validar si la cuenta existe
        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(email);
        if (userOpt.isEmpty()) {
            registrarIntento(email, false);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "field", "email",
                    "code", "ACCOUNT_NOT_FOUND",
                    "message", "No existe una cuenta registrada con este correo electrónico.",
                    "details", Map.of("fields", List.of(Map.of("field", "email", "message", "No existe una cuenta registrada con este correo.")))
            ));
        }

        User user = userOpt.get();

        // 2. Validar si la cuenta está activa (estilo Mercatto)
        if (!user.isActivo()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "field", "email",
                    "code", "ACCOUNT_DISABLED",
                    "message", "Tu cuenta se encuentra inactiva o suspendida. Por favor contacta al administrador.",
                    "details", Map.of("fields", List.of(Map.of("field", "email", "message", "Cuenta inactiva.")))
            ));
        }

        // 3. Validar contraseña
        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            registrarIntento(email, false);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "field", "password",
                    "code", "INVALID_PASSWORD",
                    "message", "La contraseña ingresada es incorrecta. Verifica tus datos o restablece tu clave.",
                    "details", Map.of("fields", List.of(Map.of("field", "password", "message", "La contraseña ingresada es incorrecta.")))
            ));
        }

        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password())
            );

            SecurityContextHolder.getContext().setAuthentication(authentication);
            UserDetails userDetails = (UserDetails) authentication.getPrincipal();
            String token = jwtUtils.generateToken(userDetails, user.getId(), user.getOrganizacionId());

            // Registro exitoso: reset de intentos y actualización de último login
            registrarIntento(email, true);
            user.setUltimoLogin(LocalDateTime.now());
            userRepository.save(user);

            return ResponseEntity.ok(buildAuthResponse(user, token));
        } catch (Exception e) {
            registrarIntento(email, false);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "field", "password",
                    "code", "INVALID_CREDENTIALS",
                    "message", "Error al validar credenciales en el sistema de seguridad.",
                    "details", Map.of("fields", List.of(Map.of("field", "password", "message", "Error de autenticación.")))
            ));
        }
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody RegisterRequest request) {
        if (request.name() == null || request.name().trim().length() < 2) {
            return ResponseEntity.badRequest().body(Map.of(
                    "field", "name",
                    "code", "INVALID_NAME",
                    "message", "Ingresa tu nombre completo (mínimo 2 caracteres).",
                    "details", Map.of("fields", List.of(Map.of("field", "name", "message", "Nombre obligatorio.")))
            ));
        }

        if (request.email() == null || !request.email().contains("@") || !request.email().contains(".")) {
            return ResponseEntity.badRequest().body(Map.of(
                    "field", "email",
                    "code", "INVALID_EMAIL",
                    "message", "Ingresa un correo electrónico corporativo válido.",
                    "details", Map.of("fields", List.of(Map.of("field", "email", "message", "Correo inválido.")))
            ));
        }

        String email = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "field", "email",
                    "code", "ACCOUNT_ALREADY_EXISTS",
                    "message", "Esta cuenta de correo ya se encuentra registrada. Inicia sesión o recupera tu contraseña.",
                    "details", Map.of("fields", List.of(Map.of("field", "email", "message", "Esta cuenta ya se encuentra registrada.")))
            ));
        }

        if (request.password() == null || request.password().length() < 8) {
            return ResponseEntity.badRequest().body(Map.of(
                    "field", "password",
                    "code", "WEAK_PASSWORD",
                    "message", "La contraseña debe tener al menos 8 caracteres.",
                    "details", Map.of("fields", List.of(Map.of("field", "password", "message", "Mínimo 8 caracteres requeridos.")))
            ));
        }

        String orgId = "org_" + UUID.randomUUID().toString().substring(0, 8);
        String orgName = request.organizationName() != null && !request.organizationName().isBlank()
                ? request.organizationName().trim()
                : request.name().trim() + " Workspace";

        User newUser = new User(
                "usr_" + UUID.randomUUID().toString().substring(0, 8),
                request.name().trim(),
                email,
                passwordEncoder.encode(request.password()),
                "admin",
                orgId,
                orgName
        );
        userRepository.save(newUser);

        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                newUser.getEmail(),
                newUser.getPassword(),
                Collections.singletonList(() -> "ROLE_ADMIN")
        );

        String token = jwtUtils.generateToken(userDetails, newUser.getId(), newUser.getOrganizacionId());

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "message", "Usuario registrado exitosamente",
                "session", buildAuthResponse(newUser, token)
        ));
    }

    @GetMapping("/me")
    public ResponseEntity<?> getCurrentUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        String email = authentication.getName();
        return userRepository.findByEmailIgnoreCase(email)
                .map(user -> {
                    String token = jwtUtils.generateToken(
                            (UserDetails) authentication.getPrincipal(),
                            user.getId(),
                            user.getOrganizacionId()
                    );
                    return ResponseEntity.ok(buildAuthResponse(user, token));
                })
                .orElse(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout() {
        SecurityContextHolder.clearContext();
        return ResponseEntity.ok(Map.of("message", "Sesión finalizada exitosamente"));
    }

    @GetMapping("/mfa")
    public ResponseEntity<?> getMfaStatus() {
        return ResponseEntity.ok(new MfaStatusDto(false, null));
    }

    @PostMapping("/mfa/verify")
    public ResponseEntity<?> verifyMfa(@RequestBody Map<String, String> body) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return getCurrentUser(authentication);
    }

    @PostMapping("/google")
    public ResponseEntity<?> googleLogin(@RequestBody Map<String, Object> body) {
        // OAuth google login estructurado como en Mercatto
        String email = body.get("email") != null ? body.get("email").toString().toLowerCase().trim() : "usuario.google@empresa.com";
        String name = body.get("name") != null ? body.get("name").toString() : "Usuario Google";
        String picture = body.get("picture") != null ? body.get("picture").toString() : (body.get("avatar") != null ? body.get("avatar").toString() : null);
        String googleId = body.get("googleId") != null ? body.get("googleId").toString() : (body.get("sub") != null ? body.get("sub").toString() : null);

        User user = userRepository.findByEmailIgnoreCase(email).orElseGet(() -> {
            User newUser = new User(
                    "usr_google_" + UUID.randomUUID().toString().substring(0, 8),
                    name,
                    email,
                    passwordEncoder.encode(UUID.randomUUID().toString()),
                    "admin",
                    "org_google_" + UUID.randomUUID().toString().substring(0, 8),
                    name + " Workspace"
            );
            newUser.setProveedor("GOOGLE");
            newUser.setEmailVerificado(true);
            newUser.setActivo(true);
            return userRepository.save(newUser);
        });

        if (picture != null) user.setFotoPerfil(picture);
        if (googleId != null) user.setGoogleId(googleId);
        user.setUltimoLogin(LocalDateTime.now());
        final User finalUser = userRepository.save(user);

        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                finalUser.getEmail(),
                finalUser.getPassword(),
                Collections.singletonList(() -> "ROLE_" + finalUser.getRol().toUpperCase())
        );

        String token = jwtUtils.generateToken(userDetails, finalUser.getId(), finalUser.getOrganizacionId());
        return ResponseEntity.ok(buildAuthResponse(finalUser, token));
    }

    private AuthResponseDto buildAuthResponse(User user, String token) {
        OrgDto org = new OrgDto(
                user.getOrganizacionId() != null ? user.getOrganizacionId() : "org_veltrix_corp",
                user.getOrganizacionNombre() != null ? user.getOrganizacionNombre() : "Veltrix Technologies",
                DEFAULT_MODULES,
                "enterprise"
        );

        UserDto userDto = new UserDto(
                user.getId(),
                user.getNombre(),
                user.getEmail(),
                user.getRol(),
                "admin".equalsIgnoreCase(user.getRol()),
                org,
                user.isMfaEnabled(),
                user.isActivo(),
                user.isEmailVerificado(),
                user.getFotoPerfil(),
                user.getTelefono(),
                user.getProveedor(),
                user.getUltimoLogin()
        );

        return new AuthResponseDto(
                userDto,
                Collections.singletonList("all"),
                false,
                token
        );
    }
}
