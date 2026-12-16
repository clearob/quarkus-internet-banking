# Quarkus Internet Banking APIs

Java 17+ / Quarkus REST starter organized as a Maven multi-module project. The services are separate DDD bounded contexts and own their Oracle tables:

| Module | Port | API prefix | Responsibilities |
|---|---:|---|---|
| `customer-service` | 8081 | `/api/v1/customers` | Customer profile, contact details, onboarding |
| `accounts-service` | 8082 | `/api/v1/accounts` | Tenant- and owner-scoped account views |
| `payments-service` | 8083 | `/api/v1/payments` | Beneficiaries, transfer orders, bill-payment orders |
| `access-control-service` | 8084 | `/api/v1/access` | Authenticated principal and entitlement introspection |

`banking-common` contains only cross-cutting request context, authorization, logging, and JDBC helpers. Business tables are never shared across services.

## Local prerequisites

- JDK 17 or newer
- Maven 3.9+
- Docker Compose

Copy `.env.example` to `.env` and replace the placeholders with unique local-only passwords. Use only letters, digits, dot, underscore, and hyphen for the four Oracle service-user passwords (at least 16 characters). Then start Oracle Free and Keycloak:

```powershell
Copy-Item .env.example .env
docker compose up -d
```

Oracle initializes four separate application users, each granted only the tables owned by its service, and a local tenant `tenant-a` with four service-owned schemas. The init scripts run only when the Oracle data volume is first created.

The Keycloak realm is imported at `http://localhost:8080`, with issuer `http://localhost:8080/realms/banking`. No demo users or passwords are included. Create local test users in Keycloak, assign one of the `bank-customer`, `bank-operator`, or `bank-admin` realm roles, and set user attributes:

- `tenant_id`: `tenant-a` for the local schema mapping
- `profile`: `retail`, `business`, or `banking-operations`
- `permissions`: JSON array, for example `["customer:read","accounts:read","payments:transfer:create"]`

The realm maps those attributes into signed access-token claims. Use authorization code flow with PKCE in clients; direct password grants are disabled.

## Run a service

From the repository root, build all modules:

```powershell
mvn -DskipTests package
```

Run one service in dev mode (examples):

```powershell
mvn -pl customer-service -am quarkus:dev
mvn -pl accounts-service -am quarkus:dev
mvn -pl payments-service -am quarkus:dev
mvn -pl access-control-service -am quarkus:dev
```

Service properties can be overridden with environment variables. In PowerShell, load the local credentials into the current process before starting a service:

```powershell
. .\scripts\import-local-env.ps1
mvn -pl customer-service -am quarkus:dev
```

Database credentials, JDBC URL, OIDC issuer, tenant schema mapping, service port, and payment limits are configurable. Do not use local credentials in a deployed environment.

## Initial endpoints

- `GET /api/v1/customers/me` — requires `customer:read`
- `PUT /api/v1/customers/me/contact` — requires `customer:update`
- `GET /api/v1/customers/me/preferences` — requires `customer:preferences:read`
- `PUT /api/v1/customers/me/preferences` — requires `customer:preferences:update`
- `POST /api/v1/customers/onboarding` — requires `customer:onboarding:create`
- `GET /api/v1/accounts` and `GET /api/v1/accounts/{accountId}` — require `accounts:read`; results are restricted to the token subject
- `GET /api/v1/payments/beneficiaries` — requires `payments:beneficiary:read`
- `POST /api/v1/payments/beneficiaries` — requires `payments:beneficiary:create`
- `POST /api/v1/payments/transfers` — requires `payments:transfer:create` and an `Idempotency-Key`
- `POST /api/v1/payments/bill-payments` — requires `payments:bill-payment:create` and an `Idempotency-Key`
- `GET /api/v1/access/me` — requires `access:read:self`

Every API request must include a valid bearer token with a configured tenant, recognized role, supported profile, and the exact permission required by the endpoint. Authorization is deny-by-default. SQL values are bound parameters; schema names come only from the configured tenant allowlist and are validated as Oracle identifiers.

## Payment safety boundary

Transfer requests are persisted as `REQUIRES_ACCOUNT_VALIDATION` orders; bill-payment requests are persisted as `PENDING` orders. Neither endpoint moves funds or connects to a payment rail. The transfer starter does not yet verify account ownership against the Accounts bounded context; an order remains non-executable until that integration and its service-to-service authorization are implemented. The destination token field is intended for a provider-issued opaque token, not a raw account number. Do not connect a settlement or execution worker to these orders until account ownership, approvals, fraud controls, limits, and institution-specific compliance requirements are implemented and tested.

The onboarding API records workflow state only; it does not perform identity verification. The local schema and role/permission setup are examples, not production access policies.

## Tenant isolation and operations

Each API maps the signed `tenant_id` claim to a service-specific schema name using `banking.tenant-schemas.*`. The map is an allowlist; request headers and bodies cannot select a schema. Add a schema mapping and service-specific grant set for each tenant during provisioning, then apply that tenant's schema DDL before activating it. Do not provision tenant schemas from a customer-facing API.

All JDBC access must pass through `TenantJdbc`, which qualifies fixed, validated table names with the request's configured schema. Every tenant must have its own schema per bounded context. Oracle DB credentials are supplied at runtime; never commit real passwords. The sample Oracle init DDL is a local first-boot seed and must be replaced with a controlled, versioned schema-migration process before production use. For stronger tenant isolation, provision tenant-specific DB principals and connection pools rather than granting a service principal access to every tenant schema.

Invocation logs are structured JSON and include a validated correlation ID, HTTP method, route group (not resource identifiers), status, and duration. Errors are returned with non-sensitive messages and unexpected exceptions are logged server-side. Payment and profile changes append audit rows without logging payloads, account numbers, credentials, or destination tokens. OpenTelemetry tracing is available through Quarkus; set `OTEL_ENABLED=true` and configure an exporter in the deployment environment.

Health endpoints are available through Quarkus SmallRye Health. Oracle and Keycloak local development ports are 1521 and 8080, respectively.

## Tests

Run the Maven verification from the repository root:

```powershell
mvn verify
```

The current unit tests cover deny-by-default role/profile/permission evaluation. Oracle/Keycloak integration tests are not included yet. Before production use, add and run tests for cross-tenant access denial, account ownership, entitlement changes, idempotency races, schema provisioning, audit retention/tamper resistance, and payment approval/execution workflows.
