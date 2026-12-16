package com.example.banking.payments;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.example.banking.common.AccessPolicy;
import com.example.banking.common.TenantJdbc;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/api/v1/payments")
@Authenticated
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PaymentsResource {
    @Inject
    AccessPolicy accessPolicy;

    @Inject
    TenantJdbc jdbc;

    @ConfigProperty(name = "banking.payments.max-transfer")
    BigDecimal maxTransfer;

    @ConfigProperty(name = "banking.payments.max-bill-payment")
    BigDecimal maxBillPayment;

    @GET
    @Path("/beneficiaries")
    public List<BeneficiarySummary> listBeneficiaries() throws SQLException {
        accessPolicy.require("payments:beneficiary", "read");
        String sql = "SELECT BENEFICIARY_ID, DISPLAY_NAME, CURRENCY_CODE FROM "
                + jdbc.table("PAYMENT_BENEFICIARIES") + " WHERE OWNER_SUBJECT = ? ORDER BY DISPLAY_NAME";
        List<BeneficiarySummary> beneficiaries = new ArrayList<>();
        try (Connection connection = jdbc.openConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, accessPolicy.subject());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    beneficiaries.add(new BeneficiarySummary(result.getString(1), result.getString(2),
                            result.getString(3)));
                }
            }
        }
        return beneficiaries;
    }

    @POST
    @Path("/beneficiaries")
    public Response createBeneficiary(@NotNull @Valid BeneficiaryRequest request,
            @HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("payments:beneficiary", "create");
        String subject = accessPolicy.subject();
        String beneficiaryId = UUID.randomUUID().toString();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String sql = "INSERT INTO " + jdbc.table("PAYMENT_BENEFICIARIES")
                        + " (BENEFICIARY_ID, OWNER_SUBJECT, DISPLAY_NAME, DESTINATION_TOKEN, CURRENCY_CODE, CREATED_AT)"
                        + " VALUES (?, ?, ?, ?, ?, ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, beneficiaryId);
                    statement.setString(2, subject);
                    statement.setString(3, request.displayName());
                    statement.setString(4, request.destinationToken());
                    statement.setString(5, request.currency().toUpperCase(Locale.ROOT));
                    statement.setTimestamp(6, Timestamp.from(Instant.now()));
                    statement.executeUpdate();
                }
                audit(connection, subject, "BENEFICIARY_CREATED", beneficiaryId, correlationId);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return Response.status(Response.Status.CREATED)
                .entity(new BeneficiarySummary(beneficiaryId, request.displayName(),
                        request.currency().toUpperCase(Locale.ROOT)))
                .build();
    }

    @POST
    @Path("/transfers")
    public Response createOwnAccountTransfer(@NotNull @Valid TransferRequest request,
            @HeaderParam("Idempotency-Key") String idempotencyKey,
            @HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("payments:transfer", "create");
        validateIdempotencyKey(idempotencyKey);
        validateAmount(request.amount(), maxTransfer);
        if (request.sourceAccountId().equals(request.destinationAccountId())) {
            throw new WebApplicationException("Source and destination accounts must differ", 400);
        }
        String subject = accessPolicy.subject();
        OrderReceipt prior = findTransferOrder(subject, idempotencyKey, request);
        if (prior != null) {
            return Response.ok(prior).build();
        }
        String orderId = UUID.randomUUID().toString();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String sql = "INSERT INTO " + jdbc.table("TRANSFER_ORDERS")
                        + " (ORDER_ID, OWNER_SUBJECT, IDEMPOTENCY_KEY, SOURCE_ACCOUNT_ID, DESTINATION_ACCOUNT_ID,"
                        + " AMOUNT, CURRENCY_CODE, STATUS, CREATED_AT)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 'REQUIRES_ACCOUNT_VALIDATION', ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, orderId);
                    statement.setString(2, subject);
                    statement.setString(3, idempotencyKey);
                    statement.setString(4, request.sourceAccountId());
                    statement.setString(5, request.destinationAccountId());
                    statement.setBigDecimal(6, request.amount());
                    statement.setString(7, request.currency().toUpperCase(Locale.ROOT));
                    statement.setTimestamp(8, Timestamp.from(Instant.now()));
                    statement.executeUpdate();
                }
                audit(connection, subject, "TRANSFER_ORDER_SUBMITTED", orderId, correlationId);
                connection.commit();
            } catch (SQLIntegrityConstraintViolationException exception) {
                connection.rollback();
                OrderReceipt duplicate = findTransferOrder(connection, subject, idempotencyKey, request);
                if (duplicate != null) {
                    return Response.ok(duplicate).build();
                }
                throw new WebApplicationException("Order conflicts with existing data", 409);
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return Response.accepted(new OrderReceipt(orderId, "REQUIRES_ACCOUNT_VALIDATION",
                request.amount(), request.currency().toUpperCase(Locale.ROOT))).build();
    }

    @POST
    @Path("/bill-payments")
    public Response createBillPayment(@NotNull @Valid BillPaymentRequest request,
            @HeaderParam("Idempotency-Key") String idempotencyKey,
            @HeaderParam("X-Correlation-ID") String correlationId) throws SQLException {
        accessPolicy.require("payments:bill-payment", "create");
        validateIdempotencyKey(idempotencyKey);
        validateAmount(request.amount(), maxBillPayment);
        String subject = accessPolicy.subject();
        OrderReceipt prior = findBillPaymentOrder(subject, idempotencyKey, request);
        if (prior != null) {
            return Response.ok(prior).build();
        }
        String orderId = UUID.randomUUID().toString();
        try (Connection connection = jdbc.openConnection()) {
            connection.setAutoCommit(false);
            try {
                String beneficiarySql = "SELECT CURRENCY_CODE FROM " + jdbc.table("PAYMENT_BENEFICIARIES")
                        + " WHERE BENEFICIARY_ID = ? AND OWNER_SUBJECT = ?";
                try (PreparedStatement statement = connection.prepareStatement(beneficiarySql)) {
                    statement.setString(1, request.beneficiaryId());
                    statement.setString(2, subject);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new WebApplicationException("Beneficiary not found", 404);
                        }
                        if (!result.getString(1).equalsIgnoreCase(request.currency())) {
                            throw new WebApplicationException("Payment currency does not match beneficiary currency", 400);
                        }
                    }
                }
                String sql = "INSERT INTO " + jdbc.table("BILL_PAYMENT_ORDERS")
                        + " (ORDER_ID, OWNER_SUBJECT, IDEMPOTENCY_KEY, BENEFICIARY_ID, AMOUNT, CURRENCY_CODE,"
                        + " STATUS, CREATED_AT) VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, orderId);
                    statement.setString(2, subject);
                    statement.setString(3, idempotencyKey);
                    statement.setString(4, request.beneficiaryId());
                    statement.setBigDecimal(5, request.amount());
                    statement.setString(6, request.currency().toUpperCase(Locale.ROOT));
                    statement.setTimestamp(7, Timestamp.from(Instant.now()));
                    statement.executeUpdate();
                }
                audit(connection, subject, "BILL_PAYMENT_ORDER_SUBMITTED", orderId, correlationId);
                connection.commit();
            } catch (SQLIntegrityConstraintViolationException exception) {
                connection.rollback();
                OrderReceipt duplicate = findBillPaymentOrder(connection, subject, idempotencyKey, request);
                if (duplicate != null) {
                    return Response.ok(duplicate).build();
                }
                throw new WebApplicationException("Order conflicts with existing data", 409);
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return Response.accepted(new OrderReceipt(orderId, "PENDING", request.amount(),
                request.currency().toUpperCase(Locale.ROOT))).build();
    }

    private OrderReceipt findTransferOrder(String subject, String idempotencyKey, TransferRequest request)
            throws SQLException {
        try (Connection connection = jdbc.openConnection()) {
            return findTransferOrder(connection, subject, idempotencyKey, request);
        }
    }

    private OrderReceipt findTransferOrder(Connection connection, String subject, String idempotencyKey,
            TransferRequest request) throws SQLException {
        String sql = "SELECT ORDER_ID, STATUS, AMOUNT, CURRENCY_CODE, SOURCE_ACCOUNT_ID, DESTINATION_ACCOUNT_ID FROM "
                + jdbc.table("TRANSFER_ORDERS")
                + " WHERE OWNER_SUBJECT = ? AND IDEMPOTENCY_KEY = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, subject);
            statement.setString(2, idempotencyKey);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                if (!sameMoney(result.getBigDecimal(3), result.getString(4), request.amount(), request.currency())
                        || !result.getString(5).equals(request.sourceAccountId())
                        || !result.getString(6).equals(request.destinationAccountId())) {
                    throw new WebApplicationException("Idempotency key was already used for a different request", 409);
                }
                return new OrderReceipt(result.getString(1), result.getString(2),
                        result.getBigDecimal(3), result.getString(4));
            }
        }
    }

    private OrderReceipt findBillPaymentOrder(String subject, String idempotencyKey, BillPaymentRequest request)
            throws SQLException {
        try (Connection connection = jdbc.openConnection()) {
            return findBillPaymentOrder(connection, subject, idempotencyKey, request);
        }
    }

    private OrderReceipt findBillPaymentOrder(Connection connection, String subject, String idempotencyKey,
            BillPaymentRequest request) throws SQLException {
        String sql = "SELECT ORDER_ID, STATUS, AMOUNT, CURRENCY_CODE, BENEFICIARY_ID FROM "
                + jdbc.table("BILL_PAYMENT_ORDERS") + " WHERE OWNER_SUBJECT = ? AND IDEMPOTENCY_KEY = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, subject);
            statement.setString(2, idempotencyKey);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                if (!sameMoney(result.getBigDecimal(3), result.getString(4), request.amount(), request.currency())
                        || !result.getString(5).equals(request.beneficiaryId())) {
                    throw new WebApplicationException("Idempotency key was already used for a different request", 409);
                }
                return new OrderReceipt(result.getString(1), result.getString(2),
                        result.getBigDecimal(3), result.getString(4));
            }
        }
    }

    private boolean sameMoney(BigDecimal existingAmount, String existingCurrency, BigDecimal requestAmount,
            String requestCurrency) {
        return existingAmount.compareTo(requestAmount) == 0 && existingCurrency.equalsIgnoreCase(requestCurrency);
    }

    private void audit(Connection connection, String subject, String action, String orderId, String correlationId)
            throws SQLException {
        String sql = "INSERT INTO " + jdbc.table("AUDIT_EVENTS")
                + " (EVENT_ID, TENANT_ID, ACTOR_SUBJECT, ACTION, RESOURCE_REFERENCE, CORRELATION_ID, OCCURRED_AT)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, jdbc.tenantId());
            statement.setString(3, subject);
            statement.setString(4, action);
            statement.setString(5, orderId);
            statement.setString(6, correlationId);
            statement.setTimestamp(7, Timestamp.from(Instant.now()));
            statement.executeUpdate();
        }
    }

    private void validateAmount(BigDecimal amount, BigDecimal limit) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(limit) > 0) {
            throw new WebApplicationException("Amount is invalid or exceeds the configured limit", 400);
        }
    }

    private void validateIdempotencyKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._-]{8,100}")) {
            throw new WebApplicationException("A valid Idempotency-Key header is required", 400);
        }
    }

    public record BeneficiaryRequest(@NotBlank @Size(max = 80) String displayName,
            @NotBlank @Size(max = 256) String destinationToken,
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency) {
    }

    public record TransferRequest(@NotBlank @Size(max = 64) String sourceAccountId,
            @NotBlank @Size(max = 64) String destinationAccountId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency) {
    }

    public record BillPaymentRequest(@NotBlank @Size(max = 64) String beneficiaryId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency) {
    }

    public record BeneficiarySummary(String beneficiaryId, String displayName, String currency) {
    }

    public record OrderReceipt(String orderId, String status, BigDecimal amount, String currency) {
    }
}
