# PSAK publication authorization and lifecycle readiness

## Runtime authorization behavior

The accounting adapter provides `DenyByDefaultStandardPublicationAuthorizer`
as a Quarkus default CDI bean. It rejects all publication operations unless a
deployment supplies a higher-priority, trusted implementation. The default
must remain enabled in deployments without a verified platform authorization
integration.

## Numou Security integration findings

The Security repository exposes the canonical
`CurrentPrincipalContextPort`, `AuthorizationServicePort`, and
`AccessRequest` / `AccessDecision` contracts. Authorization requests are
tenant-scoped: `PermissionEvaluator` requires the principal to be a member of
the requested tenant. Its current SPI does not express an explicit global
platform-resource scope for a global accounting-standard registry.

Therefore Finance must not map the reserved `system` / `reference-data`
persistence scope to a fabricated tenant or infer platform authority from a
tenant membership. A production adapter must wait for an explicit platform
authorization contract in Numou Security (or another approved trusted platform
boundary), and must check the authenticated principal against any actor
identifier carried by an internal command.

## Trusted lifecycle context

Transition commands now contain intent only: release version, target event,
actor, evidence, reason and event payload. They do not accept current event,
sequence, registrant, or previous actor.

The PostgreSQL unit of work:
1. Locks the immutable release row with `SELECT ... FOR UPDATE`, serializing
   concurrent lifecycle transitions for that release.
2. Loads `registered_by` from the release row.
3. Loads the current lifecycle head and its actor from the append-only event
   stream.
4. Validates legal transition, exact next sequence, registrant separation and
   reviewer independence using those persisted values.
5. Appends lifecycle, audit and outbox records in the same transaction.

The database row lock remains held until commit/rollback, so a competing
transition cannot validate against a stale lifecycle head and then append.

## Remaining production gates

- Add a Numou Security platform/global resource authorization contract and
  implement the Finance adapter against its verified principal and grant APIs.
- Add PostgreSQL Testcontainers coverage for concurrent transitions, duplicate
  attempts, invalid transitions, and rollback of lifecycle, audit and outbox.
- Verify global reference-data outbox routing so tenant consumers cannot
  accidentally process platform events.
- Validate event payload JSON and canonical provenance evidence before commit.

PSAK publication is not production-authorized or PSAK-compliance-certified
until these gates are completed.
