package tech.kayys.numou.accounting.domain.reversal;

import java.util.Objects;
import java.util.UUID;

/** Stable identity of one immutable reversal approval request. */
public record ReversalApprovalId(UUID value) {
    public ReversalApprovalId {
        Objects.requireNonNull(value, "value cannot be null");
    }

    public static ReversalApprovalId generate() {
        return new ReversalApprovalId(UUID.randomUUID());
    }

    public static ReversalApprovalId of(UUID value) {
        return new ReversalApprovalId(value);
    }
}
