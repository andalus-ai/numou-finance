# Payment Versioned REST Integration — M12

## Scope

Adds a provider-neutral \`/api/v1/payments\` transport over the existing
\`PaymentApplicationPort\`. The legacy \`/api/payments\` resource remains
unchanged for compatibility.

## Runtime composition

- \`numou-payment-postgres-adapter\` supplies durable payment/refund idempotency,
  tenant-scoped reads, and transactional outbox writes.
- \`numou-security-adapter\` supplies \`CurrentPrincipalContextPort\` from the
  authenticated, tenant-resolved Numou Security request context.
- \`numou-payment-api\` remains the transport-independent application contract.

The host must configure PostgreSQL, payment Flyway migrations, and Numou
Security authentication/tenant resolution. No request header is accepted as
proof of identity.

## HTTP contract

- \`POST /api/v1/payments\`: requires \`X-Tenant-Id\` and \`Idempotency-Key\`.
  Body: \`callerReference\`, \`amount\`, \`currency\`, optional \`description\`
  and non-sensitive \`metadata\`.
- \`GET /api/v1/payments/{paymentId}\`: requires \`X-Tenant-Id\`.
- \`POST /api/v1/payments/{paymentId}/refunds\`: requires both headers and
  body fields \`amount\`, \`reason\`.

\`X-Tenant-Id\` is only a scope assertion. The resource requires an authenticated
Numou Security context, and the PostgreSQL adapter independently compares the
asserted tenant with the verified tenant before any tenant-scoped operation.
Actor identity is never accepted from the client.

Create returns 201 for a created or idempotently replayed obligation; refund
returns 202 because acceptance is not provider settlement. Errors map to 401
unauthenticated, 403 tenant mismatch, 404 tenant-scoped absence, 409 idempotency
conflict, 400 malformed command, and 422 policy rejection.

## Acceptance gates

This slice does not execute provider payments or remove the legacy API.
Production acceptance still requires authenticated Quarkus integration tests
against PostgreSQL, tenant-isolation tests with two verified principals,
idempotency replay/conflict tests, and runtime verification of host Security
configuration. No live payment or settlement readiness is claimed.
