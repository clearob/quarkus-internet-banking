package com.example.banking.common;

import jakarta.enterprise.context.RequestScoped;

@RequestScoped
public class TenantContext {
    private String tenantId;
    private String schema;

    public void initialize(String tenantId, String schema) {
        this.tenantId = tenantId;
        this.schema = schema;
    }

    public String tenantId() {
        if (tenantId == null) {
            throw new IllegalStateException("Tenant context has not been initialized");
        }
        return tenantId;
    }

    public String schema() {
        if (schema == null) {
            throw new IllegalStateException("Tenant context has not been initialized");
        }
        return schema;
    }
}
