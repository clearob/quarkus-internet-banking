package com.example.banking.access;

import java.util.List;

import org.eclipse.microprofile.jwt.JsonWebToken;

import com.example.banking.common.AccessPolicy;
import com.example.banking.common.TenantJdbc;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("/api/v1/access")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class AccessResource {
    @Inject
    AccessPolicy accessPolicy;

    @Inject
    TenantJdbc jdbc;

    @Inject
    JsonWebToken token;

    @GET
    @Path("/me")
    public AccessSummary getMyAccess() {
        accessPolicy.require("access", "read:self");
        Object profile = token.getClaim("profile");
        Object permissions = token.getClaim("permissions");
        List<String> granted = permissions instanceof List<?> values
                ? values.stream().filter(String.class::isInstance).map(String.class::cast).toList()
                : List.of();
        return new AccessSummary(jdbc.tenantId(), accessPolicy.subject(),
                profile instanceof String value ? value : "unknown",
                token.getGroups().stream().sorted().toList(), granted);
    }

    public record AccessSummary(String tenantId, String subject, String profile, List<String> roles,
            List<String> permissions) {
    }
}
