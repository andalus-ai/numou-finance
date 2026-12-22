# Payment Runtime Hardening — M13

## CI failure found after M12 merge

Finance CI run 210 failed during Maven project model construction, before the
payment REST module or its tests were compiled. The failure is in
\`payment/numou-payment-core/pom.xml\`: three retired Quarkus extension
coordinates were not managed by the Quarkus 4.0.2 BOM:

- \`quarkus-resteasy-reactive-jackson\`
- \`quarkus-rest-client-reactive-jackson\`
- \`quarkus-rest-client-reactive\`

M13 replaces them with the Quarkus 4 extension coordinates
\`quarkus-rest-jackson\`, \`quarkus-rest-client-jackson\`, and
\`quarkus-rest-client\`. This is a build-model correction, not a change to the
payment application contract.

## Authentication regression coverage

The versioned REST resource now has focused unit regression tests for create,
lookup, and refund. Each test supplies a tenant header but no verified
Numou Security principal context and asserts HTTP 401. The application port is
a fail-fast test double, proving that unauthenticated requests do not reach
payment operations.

The existing PostgreSQL adapter tests continue to cover durable idempotency,
tenant-scoped reads, refunds, outbox writes, and adapter authorization behavior.

## What this milestone does not claim

These tests do not simulate an authenticated OIDC request or start the complete
REST + Security + PostgreSQL CDI graph. That requires an integration-test host
with explicit OIDC test identity configuration and a PostgreSQL service. The
next runtime acceptance gate remains authenticated HTTP tests using two
verified tenant principals, plus HTTP idempotency replay/conflict and refund
scenarios.
