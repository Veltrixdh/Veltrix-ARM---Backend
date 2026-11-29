package com.veltrix.suite.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "finanzas")
public class FinanceRecord {

    @Id
    private String id;

    @Column(name = "organizacion_id")
    private String organizationId = "org_veltrix_corp";

    @Column(nullable = false)
    private String description;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String type; // "incomes", "expenses", "invoices", "budgets"

    @Column(nullable = false)
    private String source = "confirmed"; // "confirmed", "estimated", "projected"

    @Column(nullable = false)
    private String status = "confirmed"; // "confirmed", "paid", "issued", "draft", "overdue"

    @Column(name = "cliente_proveedor")
    private String clientOrVendor;

    private String category;

    private LocalDate date = LocalDate.now();

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public FinanceRecord() {}

    public FinanceRecord(String id, String organizationId, String description, BigDecimal amount, String type, String source, String status, String clientOrVendor, String category, LocalDate date) {
        this.id = id;
        this.organizationId = organizationId;
        this.description = description;
        this.amount = amount;
        this.type = type;
        this.source = source != null ? source : "confirmed";
        this.status = status != null ? status : "confirmed";
        this.clientOrVendor = clientOrVendor;
        this.category = category;
        this.date = date != null ? date : LocalDate.now();
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getClientOrVendor() { return clientOrVendor; }
    public void setClientOrVendor(String clientOrVendor) { this.clientOrVendor = clientOrVendor; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
