package com.example.banking.customer;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import com.example.banking.common.AccessPolicy;
import com.example.banking.common.TenantJdbc;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/api/v1/customers")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class CustomerResource {
    @Inject
    AccessPolicy accessPolicy;

    @Inject
    TenantJdbc jdbc;

    @GET
    @Path("/me")
    public CustomerProfile getProfile() throws SQLException {
        accessPolicy.require("customer", "read");
        String sql = "SELECT CUSTOMER_ID, DISPLAY_NAME, EMAIL, PHONE FROM " + jdbc.table("CUSTOMER_PROFILE")
                + " WHERE SUBJECT_ID = ?";
        try (Connection connection = jdbc.openConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, accessPolicy.subject());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new WebApplicationException("Customer profile not found", 404);
                }
                return new CustomerProfile(result.getString(1), result.getString(2),
                        result.getString(3), result.getString(4));
            }
        }
    }

    @PUT
    @Path("/me/contact")
    public CustomerProfile updateContact(@NotNull @Valid ContactUpdate update,
            @HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("customer", "update");
        String subject = accessPolicy.subject();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String updateSql = "UPDATE " + jdbc.table("CUSTOMER_PROFILE")
                        + " SET EMAIL = ?, PHONE = ? WHERE SUBJECT_ID = ?";
                try (PreparedStatement statement = connection.prepareStatement(updateSql)) {
                    statement.setString(1, update.email());
                    statement.setString(2, update.phone());
                    statement.setString(3, subject);
                    if (statement.executeUpdate() != 1) {
                        connection.rollback();
                        throw new WebApplicationException("Customer profile not found", 404);
                    }
                }
                insertAudit(connection, subject, "CUSTOMER_CONTACT_UPDATED", subject, correlationId);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return getProfile();
    }

    @POST
    @Path("/onboarding")
    public Response startOnboarding(@HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("customer", "onboarding:create");
        String subject = accessPolicy.subject();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String sql = "INSERT INTO " + jdbc.table("CUSTOMER_ONBOARDING")
                        + " (ONBOARDING_ID, SUBJECT_ID, STATUS, CREATED_AT) VALUES (?, ?, 'PENDING', ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, UUID.randomUUID().toString());
                    statement.setString(2, subject);
                    statement.setTimestamp(3, Timestamp.from(Instant.now()));
                    statement.executeUpdate();
                }
                String preferencesSql = "INSERT INTO " + jdbc.table("CUSTOMER_PREFERENCES")
                        + " (SUBJECT_ID, MARKETING_EMAIL, STATEMENT_EMAIL, SMS_ALERTS) VALUES (?, 0, 1, 0)";
                try (PreparedStatement statement = connection.prepareStatement(preferencesSql)) {
                    statement.setString(1, subject);
                    statement.executeUpdate();
                }
                insertAudit(connection, subject, "CUSTOMER_ONBOARDING_STARTED", "onboarding", correlationId);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return Response.accepted(new OnboardingStatus("PENDING")).build();
    }

    @GET
    @Path("/me/preferences")
    public CommunicationPreferences getPreferences() throws SQLException {
        accessPolicy.require("customer:preferences", "read");
        String sql = "SELECT MARKETING_EMAIL, STATEMENT_EMAIL, SMS_ALERTS FROM "
                + jdbc.table("CUSTOMER_PREFERENCES") + " WHERE SUBJECT_ID = ?";
        try (Connection connection = jdbc.openConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, accessPolicy.subject());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new WebApplicationException("Customer preferences not found", 404);
                }
                return new CommunicationPreferences(result.getInt(1) == 1, result.getInt(2) == 1,
                        result.getInt(3) == 1);
            }
        }
    }

    @PUT
    @Path("/me/preferences")
    public CommunicationPreferences updatePreferences(@NotNull @Valid CommunicationPreferences preferences,
            @HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("customer:preferences", "update");
        String subject = accessPolicy.subject();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String sql = "UPDATE " + jdbc.table("CUSTOMER_PREFERENCES")
                        + " SET MARKETING_EMAIL = ?, STATEMENT_EMAIL = ?, SMS_ALERTS = ? WHERE SUBJECT_ID = ?";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setInt(1, preferences.marketingEmail() ? 1 : 0);
                    statement.setInt(2, preferences.statementEmail() ? 1 : 0);
                    statement.setInt(3, preferences.smsAlerts() ? 1 : 0);
                    statement.setString(4, subject);
                    if (statement.executeUpdate() != 1) {
                        connection.rollback();
                        throw new WebApplicationException("Customer preferences not found", 404);
                    }
                }
                insertAudit(connection, subject, "CUSTOMER_PREFERENCES_UPDATED", subject, correlationId);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return preferences;
    }

    private void insertAudit(Connection connection, String subject, String action, String resource, String correlationId)
            throws SQLException {
        String sql = "INSERT INTO " + jdbc.table("AUDIT_EVENTS")
                + " (EVENT_ID, TENANT_ID, ACTOR_SUBJECT, ACTION, RESOURCE_REFERENCE, CORRELATION_ID, OCCURRED_AT)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, jdbc.tenantId());
            statement.setString(3, subject);
            statement.setString(4, action);
            statement.setString(5, resource);
            statement.setString(6, correlationId);
            statement.setTimestamp(7, Timestamp.from(Instant.now()));
            statement.executeUpdate();
        }
    }

    public record CustomerProfile(String customerId, String displayName, String email, String phone) {
    }

    public record ContactUpdate(@NotBlank @Email @Size(max = 254) String email,
            @Size(max = 32) String phone) {
    }

    public record OnboardingStatus(String status) {
    }

    public record CommunicationPreferences(@NotNull Boolean marketingEmail, @NotNull Boolean statementEmail,
            @NotNull Boolean smsAlerts) {
    }
}
