package com.example.banking.common;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class AccessPolicyTest {
    @Test
    void allowsOnlyWhenRoleProfileAndExactPermissionArePresent() {
        assertTrue(AccessPolicy.isAuthorized(Set.of("bank-customer"), null, "retail",
                List.of("accounts:read"), "accounts:read"));
    }

    @Test
    void recognizesKeycloakRealmRoleClaims() {
        assertTrue(AccessPolicy.isAuthorized(Set.of(), Map.of("roles", List.of("bank-admin")),
                "banking-operations", List.of("access:policy:manage"), "access:policy:manage"));
    }

    @Test
    void deniesMissingOrMismatchedAuthorizationClaims() {
        assertFalse(AccessPolicy.isAuthorized(Set.of("bank-customer"), null, "retail",
                List.of("accounts:read"), "payments:transfer:create"));
        assertFalse(AccessPolicy.isAuthorized(Set.of("unrecognized"), null, "retail",
                List.of("accounts:read"), "accounts:read"));
        assertFalse(AccessPolicy.isAuthorized(Set.of("bank-customer"), null, "unsupported",
                List.of("accounts:read"), "accounts:read"));
        assertFalse(AccessPolicy.isAuthorized(Set.of("bank-customer"), null, "retail", null, "accounts:read"));
    }
}
