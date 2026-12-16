package com.example.banking.common;

import java.util.Map;
import java.util.regex.Pattern;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;

@Provider
@Priority(Priorities.AUTHENTICATION + 1)
public class TenantContextFilter implements ContainerRequestFilter {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Z][A-Z0-9_]{0,29}");

    @Inject
    JsonWebToken token;

    @Inject
    TenantContext tenantContext;

    @ConfigProperty(name = "banking.tenant-schemas")
    Map<String, String> tenantSchemas;

    @Override
    public void filter(ContainerRequestContext requestContext) {
        if (!requestContext.getUriInfo().getPath().startsWith("api/")) {
            return;
        }
        if (token == null || token.getClaim("tenant_id") == null) {
            throw new NotAuthorizedException("Bearer");
        }
        String tenantId = token.getClaim("tenant_id").toString();
        String schema = tenantSchemas.get(tenantId);
        if (schema == null || !IDENTIFIER.matcher(schema).matches()) {
            throw new NotAuthorizedException("Bearer");
        }
        tenantContext.initialize(tenantId, schema);
    }
}
