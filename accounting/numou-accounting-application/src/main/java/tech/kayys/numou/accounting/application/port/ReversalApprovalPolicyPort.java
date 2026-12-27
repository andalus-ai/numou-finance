package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Objects;

/** Resolves a versioned Finance policy snapshot for a reversal request. */
public interface ReversalApprovalPolicyPort {
    Uni<Policy> resolve(TenantRef tenantId, LedgerId ledgerId, JournalEntry original,
                        LocalDate accountingDate, String requesterPrincipalId);

    record Policy(String version, Duration approvalTtl) {
        public Policy {
            if (version == null || version.isBlank() || version.length() > 128) {
                throw new IllegalArgumentException("policy version must contain 1..128 characters");
            }
            Objects.requireNonNull(approvalTtl, "approvalTtl");
            if (approvalTtl.isZero() || approvalTtl.isNegative()
                    || approvalTtl.compareTo(Duration.ofDays(30)) > 0) {
                throw new IllegalArgumentException("approvalTtl must be in (0, 30 days]");
            }
        }
    }
}
