package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "tokens_verificacion")
public class VerificationToken {

    @Id
    private String id;

    @Column(name = "usuario_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "organizacion_id", length = 64)
    private String organizationId;

    @Column(nullable = false, length = 32)
    private String tipo; // EMAIL_VERIFY, PASSWORD_RESET, MFA_CHALLENGE

    @Column(name = "token_hash", nullable = false, unique = true, length = 128)
    private String tokenHash;

    @Column(length = 500)
    private String metadata;

    @Column(nullable = false)
    private int intentos = 0;

    @Column(name = "expira_en", nullable = false)
    private LocalDateTime expiraEn;

    @Column(name = "usado_en")
    private LocalDateTime usadoEn;

    @Column(name = "creado_en", nullable = false)
    private LocalDateTime creadoEn = LocalDateTime.now();

    public VerificationToken() {}

    public VerificationToken(String id, String userId, String organizationId, String tipo, String tokenHash, LocalDateTime expiraEn) {
        this.id = id;
        this.userId = userId;
        this.organizationId = organizationId;
        this.tipo = tipo;
        this.tokenHash = tokenHash;
        this.expiraEn = expiraEn;
        this.creadoEn = LocalDateTime.now();
    }

    public boolean isValidNow() {
        return usadoEn == null && expiraEn != null && expiraEn.isAfter(LocalDateTime.now());
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getTipo() { return tipo; }
    public void setTipo(String tipo) { this.tipo = tipo; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public String getMetadata() { return metadata; }
    public void setMetadata(String metadata) { this.metadata = metadata; }
    public int getIntentos() { return intentos; }
    public void setIntentos(int intentos) { this.intentos = intentos; }
    public LocalDateTime getExpiraEn() { return expiraEn; }
    public void setExpiraEn(LocalDateTime expiraEn) { this.expiraEn = expiraEn; }
    public LocalDateTime getUsadoEn() { return usadoEn; }
    public void setUsadoEn(LocalDateTime usadoEn) { this.usadoEn = usadoEn; }
    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }
}
