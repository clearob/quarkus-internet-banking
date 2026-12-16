package com.example.banking.accounts;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.example.banking.common.AccessPolicy;
import com.example.banking.common.TenantJdbc;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;

@Path("/api/v1/accounts")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class AccountsResource {
    @Inject
    AccessPolicy accessPolicy;

    @Inject
    TenantJdbc jdbc;

    @GET
    public List<AccountSummary> listAccounts() throws SQLException {
        accessPolicy.require("accounts", "read");
        String sql = "SELECT ACCOUNT_ID, MASKED_ACCOUNT, CURRENCY_CODE, BALANCE FROM "
                + jdbc.table("ACCOUNT_BALANCES") + " WHERE OWNER_SUBJECT = ? ORDER BY ACCOUNT_ID";
        List<AccountSummary> accounts = new ArrayList<>();
        try (Connection connection = jdbc.openConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, accessPolicy.subject());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    accounts.add(new AccountSummary(result.getString(1), result.getString(2),
                            result.getString(3), result.getBigDecimal(4)));
                }
            }
        }
        return accounts;
    }

    @GET
    @Path("/{accountId}")
    public AccountSummary getAccount(@PathParam("accountId") String accountId) throws SQLException {
        accessPolicy.require("accounts", "read");
        String sql = "SELECT ACCOUNT_ID, MASKED_ACCOUNT, CURRENCY_CODE, BALANCE FROM "
                + jdbc.table("ACCOUNT_BALANCES") + " WHERE ACCOUNT_ID = ? AND OWNER_SUBJECT = ?";
        try (Connection connection = jdbc.openConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, accountId);
            statement.setString(2, accessPolicy.subject());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new WebApplicationException("Account not found", 404);
                }
                return new AccountSummary(result.getString(1), result.getString(2),
                        result.getString(3), result.getBigDecimal(4));
            }
        }
    }

    public record AccountSummary(String accountId, String maskedAccount, String currency, BigDecimal balance) {
    }
}
