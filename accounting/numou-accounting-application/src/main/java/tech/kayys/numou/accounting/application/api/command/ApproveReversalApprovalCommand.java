package tech.kayys.numou.accounting.application.api.command;

import tech.kayys.numou.accounting.application.cqrs.Command;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.util.Objects;

/** Approves a scoped reversal request; the approver identity is resolved by Security, never by the command. */
public record ApproveReversalApprovalCommand(
        ReversalApprovalId approvalId,
        TenantRef tenantId,
        LedgerId ledgerId,
        long expectedVersion,
        String decisionReason
) implements Command {
    public ApproveReversalApprovalCommand {
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
        if (expectedVersion < 0) throw new IllegalArgumentException("expectedVersion must not be negative");
        if (decisionReason != null && decisionReason.length() > 400) {
            throw new IllegalArgumentException("decisionReason must not exceed 400 characters");
        }
    }
}
