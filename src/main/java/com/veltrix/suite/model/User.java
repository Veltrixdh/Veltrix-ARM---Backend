package com.veltrix.suite.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "usuarios")
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class User {

    @Id
    private String id;

    @Column(nullable = false, length = 100)
    private String nombre;

    @Column(nullable = false, unique = true, length = 150)
    private String email;

    @Column(name = "password_hash", nullable = false)
    @JsonIgnore
    private String password;

    @Column(nullable = false, length = 30)
    private String rol;

    @Column(name = "organizacion_id")
    private String organizacionId;

    @Column(name = "organizacion_nombre")
    private String organizacionNombre;

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "email_verificado")
    private boolean emailVerificado = false;

    @Column(name = "foto_perfil")
    private String fotoPerfil;

    @Column(length = 30)
    private String telefono;

    @Column(length = 20, nullable = false)
    private String proveedor = "LOCAL";

    @Column(name = "google_id", length = 100)
    private String googleId;

    @Column(name = "mfa_enabled")
    private boolean mfaEnabled = false;

    @Column(name = "creado_en")
    private LocalDateTime creadoEn = LocalDateTime.now();

    @Column(name = "ultimo_login")
    private LocalDateTime ultimoLogin;

    public User() {}

    public User(String id, String nombre, String email, String password, String rol, String organizacionId, String organizacionNombre) {
        this.id = id;
        this.nombre = nombre;
        this.email = email;
        this.password = password;
        this.rol = rol;
        this.organizacionId = organizacionId;
        this.organizacionNombre = organizacionNombre;
        this.activo = true;
        this.emailVerificado = false;
        this.proveedor = "LOCAL";
        this.creadoEn = LocalDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        if (creadoEn == null) creadoEn = LocalDateTime.now();
        if (proveedor == null) proveedor = "LOCAL";
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getRol() { return rol; }
    public void setRol(String rol) { this.rol = rol; }

    public String getOrganizacionId() { return organizacionId; }
    public void setOrganizacionId(String organizacionId) { this.organizacionId = organizacionId; }

    public String getOrganizacionNombre() { return organizacionNombre; }
    public void setOrganizacionNombre(String organizacionNombre) { this.organizacionNombre = organizacionNombre; }

    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; }

    public boolean isEmailVerificado() { return emailVerificado; }
    public void setEmailVerificado(boolean emailVerificado) { this.emailVerificado = emailVerificado; }

    public String getFotoPerfil() { return fotoPerfil; }
    public void setFotoPerfil(String fotoPerfil) { this.fotoPerfil = fotoPerfil; }

    public String getTelefono() { return telefono; }
    public void setTelefono(String telefono) { this.telefono = telefono; }

    public String getProveedor() { return proveedor; }
    public void setProveedor(String proveedor) { this.proveedor = proveedor; }

    public String getGoogleId() { return googleId; }
    public void setGoogleId(String googleId) { this.googleId = googleId; }

    public boolean isMfaEnabled() { return mfaEnabled; }
    public void setMfaEnabled(boolean mfaEnabled) { this.mfaEnabled = mfaEnabled; }

    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }

    public LocalDateTime getUltimoLogin() { return ultimoLogin; }
    public void setUltimoLogin(LocalDateTime ultimoLogin) { this.ultimoLogin = ultimoLogin; }
}
