package tech.kayys.numou.accounting.application.port;

import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;

import java.util.Objects;

/** Durable approval aggregate together with its optimistic-lock revision. */
public record ReversalApprovalRecord(ReversalApproval approval, long version) {
    public ReversalApprovalRecord {
        Objects.requireNonNull(approval, "approval");
        if (version < 0) throw new IllegalArgumentException("version must not be negative");
    }
}
