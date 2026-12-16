package com.example.banking.common;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

import org.eclipse.microprofile.jwt.JsonWebToken;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;

@ApplicationScoped
public class AccessPolicy {
    @Inject
    JsonWebToken token;

    public void require(String resourceType, String action) {
        Object profile = token.getClaim("profile");
        Object permissions = token.getClaim("permissions");
        String required = resourceType + ":" + action;
        if (!isAuthorized(token.getGroups(), token.getClaim("realm_access"), profile, permissions, required)) {
            throw new ForbiddenException("The requested action is not permitted");
        }
    }

    static boolean isAuthorized(Set<String> groups, Object realmAccess, Object profile, Object permissions,
            String requiredPermission) {
        boolean recognizedRole = groups != null && groups.stream()
                .anyMatch(role -> "bank-customer".equals(role) || "bank-operator".equals(role)
                        || "bank-admin".equals(role));
        if (!recognizedRole && realmAccess instanceof Map<?, ?> claims
                && claims.get("roles") instanceof Collection<?> roles) {
            recognizedRole = roles.stream()
                    .anyMatch(role -> role instanceof String name
                            && Set.of("bank-customer", "bank-operator", "bank-admin").contains(name));
        }
        boolean recognizedProfile = profile instanceof String value
                && (value.equals("retail") || value.equals("business") || value.equals("banking-operations"));
        boolean permitted = permissions instanceof Collection<?> values
                && values.stream().anyMatch(requiredPermission::equals);
        return recognizedRole && recognizedProfile && permitted;
    }

    public String subject() {
        String subject = token.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new ForbiddenException("Authenticated subject is unavailable");
        }
        return subject;
    }
}
