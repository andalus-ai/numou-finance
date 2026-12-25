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

The versioned REST resource has both direct unit tests and Quarkus HTTP tests
for create, lookup, and refund. Each HTTP test supplies a tenant header but no
authenticated Numou Security principal and expects HTTP 401 with the stable
\`UNAUTHENTICATED\` error code. The direct unit tests also use a fail-fast
application-port test double to prove that no payment operation is invoked.

These Quarkus tests exercise route discovery and CDI composition in the REST
test runtime. Existing PostgreSQL adapter tests cover durable idempotency,
tenant-scoped reads, refunds, outbox writes, and adapter authorization behavior.

## Remaining production acceptance gate

M13 does not simulate authenticated OIDC identities or prove the complete
REST + Security + PostgreSQL graph with a verified principal. The next gate is
authenticated HTTP tests using two verified tenant principals, plus HTTP
idempotency replay/conflict and refund scenarios against PostgreSQL. No live
provider processing or settlement readiness is claimed.
