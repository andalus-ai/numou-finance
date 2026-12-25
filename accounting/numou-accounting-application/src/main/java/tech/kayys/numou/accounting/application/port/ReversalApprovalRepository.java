package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.util.Optional;

/**
 * Durable, tenant/ledger-scoped persistence boundary for reversal approval evidence.
 *
 * <p>The actor passed to update must be the opaque principal ID resolved from a
 * verified server-side Security context. This port does not authenticate or
 * authorize that principal. Approval consumption must be persisted by the
 * journal posting unit of work in the same transaction as the reversal; callers
 * must not use update() as a substitute for atomic reversal consumption.</p>
 */
public interface ReversalApprovalRepository {
    /**
     * Creates a request or returns the canonical request for an exact idempotent
     * replay. Reusing the key with a different fingerprint must fail.
     */
    Uni<ReversalApprovalRecord> create(
            ReversalApproval approval, String requestKey, String requestFingerprint);

    Uni<Optional<ReversalApprovalRecord>> findById(
            TenantRef tenantId, LedgerId ledgerId, ReversalApprovalId approvalId);

    /**
     * Persists one already-validated domain transition using compare-and-set.
     * The adapter appends its immutable audit event in the same database transaction.
     */
    Uni<ReversalApprovalRecord> update(
            ReversalApproval approval, long expectedVersion,
            String actorPrincipalId, String details);
}
