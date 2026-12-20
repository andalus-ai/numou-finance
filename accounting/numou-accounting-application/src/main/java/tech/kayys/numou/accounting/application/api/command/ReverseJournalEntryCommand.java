package tech.kayys.numou.accounting.application.api.command;

import tech.kayys.numou.accounting.application.cqrs.Command;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;

/** Explicitly scoped, retry-safe full storno reversal request. */
public record ReverseJournalEntryCommand(
        JournalEntryId journalEntryId,
        TenantRef tenantId,
        LedgerId ledgerId,
        String reversedBy,
        String reason,
        LocalDate accountingDate,
        String idempotencyKey
) implements Command {
    /** Compatibility bridge only; new integrations must provide accounting date and stable idempotency key. */
    @Deprecated(forRemoval = false)
    public ReverseJournalEntryCommand(JournalEntryId journalEntryId, TenantRef tenantId, LedgerId ledgerId,
                                      String reversedBy, String reason) {
        this(journalEntryId, tenantId, ledgerId, reversedBy, reason,
                LocalDate.now(ZoneOffset.UTC), "legacy-reversal:" + journalEntryId.value());
    }

    @Deprecated(forRemoval = false)
    public ReverseJournalEntryCommand(JournalEntryId journalEntryId, String reversedBy, String reason) {
        this(journalEntryId, TenantRef.defaultTenant(), LedgerId.primary(), reversedBy, reason);
    }

    public ReverseJournalEntryCommand {
        Objects.requireNonNull(journalEntryId, "journalEntryId cannot be null");
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        Objects.requireNonNull(ledgerId, "ledgerId cannot be null");
        if (reversedBy == null || reversedBy.isBlank())
            throw new IllegalArgumentException("reversedBy is required");
        if (reason == null || reason.isBlank())
            throw new IllegalArgumentException("reason is required");
        Objects.requireNonNull(accountingDate, "accountingDate is required");
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 256)
            throw new IllegalArgumentException("idempotencyKey must contain 1..256 characters");
    }
}
