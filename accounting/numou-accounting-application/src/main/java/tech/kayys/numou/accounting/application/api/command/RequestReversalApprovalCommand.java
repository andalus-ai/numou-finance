package tech.kayys.numou.accounting.application.api.command;

import tech.kayys.numou.accounting.application.cqrs.Command;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;
import java.util.Objects;

/** Requests maker-checker authorization for one immutable full-storno operation. */
public record RequestReversalApprovalCommand(
        JournalEntryId originalJournalId,
        TenantRef tenantId,
        LedgerId ledgerId,
        LocalDate accountingDate,
        String requestKey,
        String reason
) implements Command {
    public RequestReversalApprovalCommand {
        Objects.requireNonNull(originalJournalId, "originalJournalId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
        Objects.requireNonNull(accountingDate, "accountingDate");
        requireText(requestKey, "requestKey", 128);
        requireText(reason, "reason", 400);
    }

    private static void requireText(String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(field + " must contain 1.." + max + " characters");
        }
    }
}
