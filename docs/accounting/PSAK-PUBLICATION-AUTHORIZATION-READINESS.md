# PSAK publication authorization readiness

## Current runtime behavior

The accounting adapter supplies `DenyByDefaultStandardPublicationAuthorizer`
as the CDI implementation of `StandardPublicationAuthorizer`. Until a
security-backed implementation replaces it, every registration and lifecycle
transition fails with `SecurityException`. This is intentional: absence of an
authorization integration must never become implicit permission.

## Required production integration

The production adapter must:

1. Resolve the actor from Numou Security's verified server-side principal
   context. It must not treat `actorPrincipalId` from a command or HTTP body as
   proof of identity.
2. Authorize the requested standard and exact operation using the canonical
   Numou Security permission/grant contract.
3. Enforce tenant/platform scope explicitly. Standards are global reference
   data; the reserved `system` / `reference-data` persistence scope is not a
   customer tenant identity or an authorization grant.
4. Preserve separation of duties using registrant and prior lifecycle actor
   values loaded from persisted lifecycle history, never values supplied by the
   caller.
5. Fail closed on missing principal context, missing grants, unavailable
   security service, or ambiguous scope.

## Known integration boundary

The Finance repository currently demonstrates use of
`CurrentPrincipalContextPort` in the payment adapter for verified principal
and tenant context. That port alone is not evidence of a standard-publication
permission API. The publication adapter must use the canonical grant/permission
contract from Numou Security when its exact SPI is available; Finance must not
create a parallel role or permission registry.

## Remaining release gates

- Replace the deny-by-default bean with the Numou Security-backed adapter.
- Change publication commands to obtain actor identity from trusted execution
  context rather than caller-provided fields.
- Load registrant and previous actor from the persisted lifecycle stream before
  evaluating separation of duties; retain a transactional head check to prevent
  time-of-check/time-of-use races.
- Add PostgreSQL Testcontainers tests for concurrent transitions, duplicate
  sequence attempts, and rollback of lifecycle, audit, and outbox writes.
- Verify global reference-data outbox routing and prevent customer-tenant
  consumers from processing platform events accidentally.

Until these gates pass, PSAK publication remains deliberately unavailable in
the default deployment and must not be described as production-authorized.
