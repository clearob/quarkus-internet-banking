# Quarkus Internet Banking API — Project Plan

## Goal

Build a Java 21 (or current Quarkus-supported LTS) internet-banking API project with Quarkus, organized as independently deployable services around DDD bounded contexts. Persist business data in Oracle, isolate tenants by schema, authenticate with OIDC/JWT, enforce tenant-aware authorization, and log API invocations, errors, and security-relevant business actions.

This is a secure development starter, not a production banking platform. External payment rails, real bill-payment execution, KYC-provider integrations, and institution-specific regulatory certification are not included.

## Confirmed scope

- **Customer domain:** view and update customer profile/contact details, view linked accounts, manage communication preferences, and support onboarding/KYC workflow records.
- **Accounts domain:** view account details and balances.
- **Payments domain:** manage beneficiaries, submit transfers between a customer's own accounts, and submit bill-payment orders.
- **Identity and authorization:** OIDC JWT authentication with Keycloak for local development; authorization considers tenant, user profile, role, resource type, and resource ownership.
- **Persistence:** Oracle, with tenant data isolated by Oracle schema.
- **Observability:** record API invocations and errors; audit transfer and other security-sensitive actions. Redact credentials and sensitive payment data. Use correlation/trace identifiers.
- **Authorization defaults:** deny by default, enforce tenant isolation on every request, and make transaction limits configurable.

## Architecture

Use a Maven multi-module repository with independently runnable Quarkus services. Each service owns its domain model, API, and persistence schema; services do not read or write another service's tables.

| Service | Bounded context | Initial responsibilities |
|---|---|---|
| Customer API | Customer | Customer profiles, contact information, communication preferences, onboarding/KYC workflow state |
| Accounts API | Accounts | Account views and balances; account ownership and tenant-scoped resource access |
| Payments API | Payments | Beneficiaries, own-account transfer orders, bill-payment orders, idempotency and configurable limits |
| Access Control API | Access and entitlements | Tenant-scoped profiles, roles, resource-type permissions, and authorization policy evaluation |

OIDC identity and token issuance are provided by Keycloak in local development rather than being reimplemented as an application service. Quarkus services validate JWTs and enforce authorization at the API and resource level. The access-control service supplies entitlement policy; each owning service remains responsible for protecting its own resources and enforcing tenant boundaries.

Synchronous REST APIs are the initial integration mechanism. Keep bounded-context contracts explicit and versioned. An API gateway or event broker can be added later without making either a prerequisite for the starter.

## Tenant isolation and Oracle data organization

- Treat the authenticated tenant claim as the tenant identity. Do not trust a tenant identifier supplied only in a request header or body.
- Resolve each request to a configured tenant and a tenant-specific Oracle schema connection. Reject unknown or inactive tenants before accessing domain data.
- Use separate service-owned schemas for customer, accounts, payments, and access-control data. Within each service, provision one isolated schema per tenant. Do not share tables across services.
- Apply tenant context to authorization, database routing, logs, audit events, and background work. Prevent tenant context from leaking across pooled connections or asynchronous tasks.
- Version schema changes with Flyway migrations, applied per service and tenant schema. Do not use ORM schema auto-update in deployed environments.
- Organize each service's tables around its business activities (for example, customer profile/preferences/onboarding; accounts; beneficiaries/transfers/bill-payment orders; access profiles/roles/resource permissions). Keep audit events logically separate from mutable business records.

## Security

- Validate JWT signature, issuer, audience, expiration, and required claims using Quarkus OIDC.
- Establish tenant identity from trusted, validated identity claims and verify that the authenticated principal is active in that tenant.
- Enforce tenant-scoped profile/role/resource-type permissions and resource ownership in every service. Use deny-by-default behavior and return non-disclosing authorization errors.
- Keep secrets out of source control; use environment-based local configuration and document production secret-management requirements.
- Require idempotency keys for payment-order submission. Validate positive amounts, currency, account/beneficiary ownership, configurable limits, and allowed state transitions. Persist auditable order state.
- The starter records transfer and bill-payment **orders** only; it does not connect to payment rails or move real money. KYC is represented as workflow state, not identity verification against a live provider.
- Do not log access tokens, credentials, full account identifiers, or sensitive payment payloads. Apply field-level redaction and safe error responses.

## Logging and observability

- Emit structured JSON logs with timestamp, service, tenant identifier, trace/correlation ID, HTTP method/route, status, duration, and outcome. Avoid logging sensitive request/response bodies.
- Log invocation completion and failures consistently, including validation and authorization failures, while excluding secrets and unnecessary personal data.
- Write a separate append-only audit record for security-relevant actions such as profile/entitlement changes, beneficiary changes, transfer submissions, and bill-payment order submissions. Include actor, tenant, action, resource reference, outcome, and correlation ID.
- Use Quarkus OpenTelemetry integration for trace context propagation across service calls and health/readiness endpoints for service status.
- Make audit retention configurable and document that production retention, access, and tamper-resistance requirements must be set by the deploying institution.

## Local development and delivery

- Provide a root Maven build with a module per service and shared code only for stable cross-cutting concerns (for example, API error shapes and trace/tenant context contracts).
- Provide local container orchestration for Keycloak and Oracle Free, plus documented setup, configuration, migration, and startup commands. Each API must be runnable and testable independently.
- Provide example Keycloak realm/client configuration with non-production sample users and tenant-scoped roles; never include production credentials.
- Add OpenAPI documentation and health/readiness endpoints for each API.
- Include unit tests for domain rules, API tests for authentication and authorization, and integration tests for Oracle persistence, tenant/schema isolation, migrations, and audit/error logging. Tests must verify a user from one tenant cannot access another tenant's resources.
- CI should build and test each module and run formatting/static checks using repository-standard tooling.

## Initial acceptance criteria

1. The repository builds as a Maven multi-module Java/Quarkus project.
2. Each bounded context exposes documented REST endpoints and owns its Oracle schema/migrations.
3. A valid OIDC token is required; unauthenticated, unauthorized, inactive-tenant, and unknown-tenant requests are rejected.
4. Tests demonstrate tenant isolation across customer, account, payment, and entitlement data.
5. Profile/role/resource-type authorization and resource ownership are enforced, including deny-by-default cases.
6. Customer/account read operations and payment-order/beneficiary operations persist through Oracle repositories.
7. Payment-order submission is idempotent and applies configurable validation/limits without executing real payments.
8. Invocation, error, and audit events include correlation context, and tests verify secrets/sensitive payment data are redacted.
9. Local setup instructions allow a developer to start dependencies, apply migrations, run services, and execute tests.

## Assumptions to confirm during implementation

- “Schema per tenant” means a dedicated tenant schema within each service-owned Oracle schema boundary, rather than one shared schema with `tenant_id` filters or a separate Oracle database per tenant.
- A tenant registry/configuration mechanism and safe connection-pool strategy are required; tenant creation and schema provisioning are operational workflows and are not self-service endpoints in the initial scope.
- Transfer and bill-payment APIs create auditable orders only. No live payment network, settlement, or bank-core integration is implied.
- KYC onboarding stores workflow state only; document capture, screening, and verification providers are future integrations.
- Tenant-specific role assignments, limits, and resource policies are configurable; exact role names, transfer thresholds, and approval rules should be supplied by the adopting institution.
- Database vendor/version, deployment target, and production audit-retention requirements remain environment-specific configuration decisions.
