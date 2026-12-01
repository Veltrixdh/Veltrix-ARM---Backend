package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "invitaciones")
public class Invitation {

    @Id
    private String id;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(nullable = false, length = 150)
    private String email;

    @Column(nullable = false, length = 32)
    private String rol;

    @Column(name = "token_hash", nullable = false, unique = true, length = 128)
    private String tokenHash;

    @Column(name = "invitado_por", nullable = false, length = 64)
    private String invitedByUserId;

    @Column(name = "expira_en", nullable = false)
    private LocalDateTime expiraEn;

    @Column(name = "aceptada_en")
    private LocalDateTime aceptadaEn;

    @Column(name = "revocada_en")
    private LocalDateTime revocadaEn;

    @Column(name = "creado_en", nullable = false)
    private LocalDateTime creadoEn = LocalDateTime.now();

    public Invitation() {}

    public Invitation(String id, String organizationId, String email, String rol, String tokenHash, String invitedByUserId, LocalDateTime expiraEn) {
        this.id = id;
        this.organizationId = organizationId;
        this.email = email;
        this.rol = rol;
        this.tokenHash = tokenHash;
        this.invitedByUserId = invitedByUserId;
        this.expiraEn = expiraEn;
        this.creadoEn = LocalDateTime.now();
    }

    public boolean isPending() {
        return aceptadaEn == null && revocadaEn == null && expiraEn != null && expiraEn.isAfter(LocalDateTime.now());
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getRol() { return rol; }
    public void setRol(String rol) { this.rol = rol; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public String getInvitedByUserId() { return invitedByUserId; }
    public void setInvitedByUserId(String invitedByUserId) { this.invitedByUserId = invitedByUserId; }
    public LocalDateTime getExpiraEn() { return expiraEn; }
    public void setExpiraEn(LocalDateTime expiraEn) { this.expiraEn = expiraEn; }
    public LocalDateTime getAceptadaEn() { return aceptadaEn; }
    public void setAceptadaEn(LocalDateTime aceptadaEn) { this.aceptadaEn = aceptadaEn; }
    public LocalDateTime getRevocadaEn() { return revocadaEn; }
    public void setRevocadaEn(LocalDateTime revocadaEn) { this.revocadaEn = revocadaEn; }
    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }
}
