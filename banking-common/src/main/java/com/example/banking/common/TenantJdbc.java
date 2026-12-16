package com.example.banking.common;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class TenantJdbc {
    @Inject
    DataSource dataSource;

    @Inject
    TenantContext tenantContext;

    public Connection openConnection() throws SQLException {
        return dataSource.getConnection();
    }

    public String table(String tableName) {
        if (!tableName.matches("[A-Z][A-Z0-9_]{0,29}")) {
            throw new IllegalArgumentException("Invalid table identifier");
        }
        return tenantContext.schema() + "." + tableName;
    }

    public String tenantId() {
        return tenantContext.tenantId();
    }
}
