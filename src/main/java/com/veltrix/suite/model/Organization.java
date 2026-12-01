package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.*;

@Entity
@Table(name = "organizaciones")
public class Organization {

    @Id
    private String id;

    @Column(nullable = false, length = 150)
    private String nombre;

    @Column(nullable = false, length = 32)
    private String plan = "starter";

    @Column(nullable = false, length = 1000)
    private String modules = "crm,finance,projects,automation,knowledge,reports,integrations,security";

    @Column(nullable = false, length = 32)
    private String status = "active"; // active | suspended

    @Column(name = "deletion_scheduled_for")
    private LocalDateTime deletionScheduledFor;

    @Column(name = "deletion_requested_by", length = 64)
    private String deletionRequestedBy;

    @Column(name = "max_members", nullable = false)
    private int maxMembers = 50;

    @Column(name = "creado_en", nullable = false)
    private LocalDateTime creadoEn = LocalDateTime.now();

    @Column(name = "actualizado_en", nullable = false)
    private LocalDateTime actualizadoEn = LocalDateTime.now();

    public Organization() {}

    public Organization(String id, String nombre, String plan, List<String> modules) {
        this.id = id;
        this.nombre = nombre;
        this.plan = plan != null ? plan : "starter";
        setModuleList(modules);
        this.status = "active";
        this.creadoEn = LocalDateTime.now();
        this.actualizadoEn = LocalDateTime.now();
    }

    public List<String> getModuleList() {
        if (modules == null || modules.isBlank()) return Collections.emptyList();
        return Arrays.stream(modules.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
    }

    public void setModuleList(List<String> list) {
        if (list == null || list.isEmpty()) {
            this.modules = "";
        } else {
            this.modules = list.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .reduce((a, b) -> a + "," + b)
                    .orElse("");
        }
        this.actualizadoEn = LocalDateTime.now();
    }

    public boolean hasModule(String module) {
        if (module == null || module.isBlank()) return true;
        return getModuleList().contains(module);
    }

    public boolean isSuspended() {
        return "suspended".equalsIgnoreCase(status);
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; this.actualizadoEn = LocalDateTime.now(); }
    public String getPlan() { return plan; }
    public void setPlan(String plan) { this.plan = plan; this.actualizadoEn = LocalDateTime.now(); }
    public String getModules() { return modules; }
    public void setModules(String modules) { this.modules = modules; this.actualizadoEn = LocalDateTime.now(); }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; this.actualizadoEn = LocalDateTime.now(); }
    public LocalDateTime getDeletionScheduledFor() { return deletionScheduledFor; }
    public void setDeletionScheduledFor(LocalDateTime deletionScheduledFor) { this.deletionScheduledFor = deletionScheduledFor; this.actualizadoEn = LocalDateTime.now(); }
    public String getDeletionRequestedBy() { return deletionRequestedBy; }
    public void setDeletionRequestedBy(String deletionRequestedBy) { this.deletionRequestedBy = deletionRequestedBy; }
    public int getMaxMembers() { return maxMembers; }
    public void setMaxMembers(int maxMembers) { this.maxMembers = maxMembers; }
    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }
    public LocalDateTime getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(LocalDateTime actualizadoEn) { this.actualizadoEn = actualizadoEn; }
}
