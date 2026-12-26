# Governed PSAK publication policy

## Scope

This change adds deterministic application policy for standards release registration
and lifecycle transitions. It is deliberately not a replacement for the existing
accounting governance, audit, authorization, evidence, or outbox capabilities.

## Registration controls

A release registration must carry a stable release and standard identifier, title,
absolute HTTPS source URI, source revision, lowercase SHA-256 digest of the canonical
metadata payload, registering principal, and durable reference to authoritative
approval/provenance evidence.

The policy validates the shape of these values. It does not independently fetch,
authenticate, or certify the IAI publication; that verification belongs to the
configured evidence/review workflow.

## Lifecycle

| Current state | Allowed next state |
|---|---|
| REGISTERED | ISSUED |
| ISSUED | EFFECTIVE, WITHDRAWN |
| EFFECTIVE | SUPERSEDED, WITHDRAWN |
| SUPERSEDED | none |
| WITHDRAWN | none |

Every transition requires the exact next sequence number, a reason, and an
evidence reference. A registrant cannot approve or publish their own release.
The actor performing the next lifecycle transition must also differ from the
previous lifecycle actor, enforcing distinct reviewer/publisher roles.

## Integration contract still required

This is a pure policy component and is not yet an end-to-end publication workflow.
The next integration slice must:
1. invoke existing authorization/governance controls before calling this policy;
2. persist the release plus its initial REGISTERED event atomically;
3. read the current lifecycle head and append a transition with compare-and-set
   semantics (unique version_id + sequence remains the final concurrency guard);
4. write audit evidence and an outbox event in the same transaction as the lifecycle
   event, reusing existing accounting audit/outbox infrastructure;
5. derive current status from the append-only event stream, never mutate release
   metadata; and
6. obtain tenant, actor, and authorization claims from authenticated server context,
   never trust request-body fields for these values.

The current repository adapter's single-event append method does not yet provide
atomic release-plus-event registration or an atomic lifecycle-event/audit/outbox
unit of work. Do not treat this policy alone as production publication readiness.
