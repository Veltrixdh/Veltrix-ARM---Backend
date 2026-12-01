package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "membresias", uniqueConstraints = @UniqueConstraint(name = "uk_membresia_usuario_org", columnNames = {"usuario_id", "organizacion_id"}))
public class Membership {

    @Id
    private String id;

    @Column(name = "usuario_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "organizacion_id", nullable = false, length = 64)
    private String organizationId;

    @Column(nullable = false, length = 32)
    private String rol; // owner, admin, director, finance, sales, operations, reader

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "creado_en", nullable = false)
    private LocalDateTime creadoEn = LocalDateTime.now();

    @Column(name = "actualizado_en", nullable = false)
    private LocalDateTime actualizadoEn = LocalDateTime.now();

    public Membership() {}

    public Membership(String id, String userId, String organizationId, String rol) {
        this.id = id;
        this.userId = userId;
        this.organizationId = organizationId;
        this.rol = rol;
        this.activo = true;
        this.creadoEn = LocalDateTime.now();
        this.actualizadoEn = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public String getRol() { return rol; }
    public void setRol(String rol) { this.rol = rol; this.actualizadoEn = LocalDateTime.now(); }
    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; this.actualizadoEn = LocalDateTime.now(); }
    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }
    public LocalDateTime getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(LocalDateTime actualizadoEn) { this.actualizadoEn = actualizadoEn; }
}
