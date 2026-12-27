package tech.kayys.numou.accounting.application.api.command;

import tech.kayys.numou.accounting.application.cqrs.Command;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.util.Objects;

/** Executes exactly one approved reversal using the caller's observed approval version. */
public record ExecuteApprovedReversalCommand(
        ReversalApprovalId approvalId,
        TenantRef tenantId,
        LedgerId ledgerId,
        long expectedApprovalVersion,
        String idempotencyKey
) implements Command {
    public ExecuteApprovedReversalCommand {
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
        if (expectedApprovalVersion < 1) {
            throw new IllegalArgumentException("expectedApprovalVersion must be positive");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("idempotencyKey must contain 1..128 characters");
        }
    }
}
