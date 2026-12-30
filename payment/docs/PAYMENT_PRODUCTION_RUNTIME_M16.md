# Payment M16 — Production runtime hardening

## Scope and non-goals

M16 defines the production deployment contract for the versioned payment REST runtime and PostgreSQL outbox relay, building on the authenticated HTTP composition in M15.

This milestone does not activate a payment provider, execute a charge, settle funds, reconcile provider statements, or establish live-money readiness. The current payment application creates payment obligations and refund requests. Provider execution and settlement remain separate capabilities.

## Production identity boundary

- Use a dedicated confidential OIDC client for the payment API.
- Configure the expected issuer and audience explicitly. The issuer must match the trusted identity-provider realm; the audience must identify this API.
- Keep PAYMENT_OIDC_CLIENT_SECRET in the deployment secret manager. Never put it in source control, container image layers, committed deployment values, or logs.
- Do not enable password/direct-access grants for production service clients. The password-grant flow in M15 is a disposable test fixture.
- Keep Numou RequestSecurityFilter enabled for /api/. Do not use the M14 test-only bypass or X-Test-Principal-Tenant selector.
- X-Tenant-Id remains a tenant-scope assertion only; it must never construct or replace the verified principal.
- Define signing-key rotation and issuer-outage procedures before rollout.

## Configuration contract

Use payment-rest-production.properties.example as a deployment template, not as an automatically loaded profile.

Required values:
- PAYMENT_OIDC_ISSUER_URL: HTTPS issuer URL for the trusted realm.
- PAYMENT_OIDC_CLIENT_ID: dedicated API client identifier.
- PAYMENT_OIDC_CLIENT_SECRET: secret-manager supplied confidential-client credential.
- PAYMENT_OIDC_EXPECTED_AUDIENCE: explicit API audience.
- PAYMENT_DATABASE_JDBC_URL: TLS-enabled PostgreSQL JDBC endpoint.
- PAYMENT_DATABASE_USERNAME: least-privilege runtime database role.
- PAYMENT_DATABASE_PASSWORD: secret-manager supplied database credential.

The database role must be limited to payment schema objects required by the application. Prefer a separate migration identity with DDL privileges; the steady-state runtime identity should not retain schema-owner privileges. Apply Flyway migrations as a controlled release step or a single designated migration job, not concurrently from every replica.

## Network and transport

- Terminate TLS at a trusted ingress or service mesh and encrypt the ingress-to-service hop where supported.
- Require TLS for PostgreSQL and restrict database ingress to payment workloads and the migration job.
- Keep the identity-provider issuer/JWKS endpoint reachable; monitor metadata and key retrieval failures.
- Do not expose database, management, or internal worker ports publicly.
- Apply request-size, connection, and rate limits at the ingress/API boundary.

## Outbox worker operating model

The PostgreSQL adapter exposes a bounded PaymentOutboxRelay.runOnce(workerId, batchSize) operation. It does not own a scheduler or create an unmanaged background thread.

- Run the relay in a dedicated worker deployment or explicitly managed host scheduler.
- Use a stable, unique worker identifier per process instance and a bounded batch size (the store accepts 1–500).
- The current relay lease is two minutes; delivery must finish within the lease or tolerate lease expiry and duplicate delivery.
- Delivery is at-least-once. Downstream consumers must deduplicate by event identity and be safe under replay.
- A per-claim lease token fences acknowledgements. A worker that loses its lease must not overwrite the newer claimant's state.
- Retry delay is exponential and capped at one hour; events reaching their configured attempt limit become terminal and require operator inspection.
- Stop claiming new batches during shutdown. Allow in-flight delivery to finish within the platform termination grace period; lease expiry can cause redelivery.
- Preserve tenant identity from each claimed event when routing downstream. Never infer tenant scope from worker configuration.
- Do not mark an event published until downstream delivery has acknowledged it.

No automatic scheduler, provider delivery implementation, dead-letter UI, or operator replay endpoint is introduced by this milestone. The host must supply these controls.

## Health, readiness, and rollout gates

The REST module has no production-specific health/readiness contract or outbox-worker health indicator established by M15. Do not configure an orchestrator to treat an unverified health path as authoritative.

Before enabling production traffic, the deployment owner must provide and verify:
1. Liveness that reflects process health without depending on external providers.
2. Readiness that verifies required database connectivity and successful schema migration state.
3. Separate worker readiness/heartbeat and oldest-pending-event age monitoring.
4. Alerts for terminal outbox events, repeated delivery failures, database pool exhaustion, OIDC/JWKS validation failures, and elevated 401/403/5xx rates.
5. A rollout gate that confirms the expected migration version before sending traffic.

A future runtime-health milestone should implement and integration-test these checks in the REST and worker hosts. This document does not claim generic Quarkus health endpoints prove payment readiness.

## Observability and data handling

- Emit structured logs with correlation/request ID, tenant ID where policy permits, payment aggregate ID, outbox event ID, and operation outcome.
- Never log bearer tokens, OIDC client secrets, database credentials, full payment payloads, card data, bank credentials, or provider authorization headers.
- Sanitize exception messages before logs or operator views. The current store truncates persisted error text but does not guarantee arbitrary exception messages are free of sensitive data.
- Measure payment requests, idempotency replays/conflicts, authorization failures, outbox claims/deliveries/retries/terminal events, event age, and database pool pressure.
- Apply retention and access controls to audit and operational logs.

## Release and incident checklist

- Verify issuer, audience, HTTPS, JWKS reachability, key rotation, and service-client credentials.
- Verify database TLS, least-privilege roles, backup/restore, migration status, and connection-pool sizing.
- Verify ingress limits, tenant assertion enforcement, and absence of test-only headers/configuration.
- Verify outbox delivery idempotency, worker uniqueness, lease expiry, retries, and terminal-event alerting.
- Exercise graceful shutdown and restart while events are in flight.
- Document who can inspect/replay terminal events; require an auditable approval path for manual replay.
- Test identity-provider, database, and downstream delivery outages and recovery without dropping accepted obligations.

## Acceptance boundary

M16 supplies the production configuration template and operational contract. It does not certify that the current REST module exposes health/metrics endpoints, automatically starts the outbox worker, or is ready to process live money. Those are explicit follow-up implementation gates.
