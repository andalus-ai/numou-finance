package tech.kayys.numou.accounting.application.api.command;

import tech.kayys.numou.accounting.application.cqrs.Command;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;
import java.util.Objects;

public record ReverseJournalEntryCommand(
        JournalEntryId journalEntryId,
        TenantRef tenantId,
        LedgerId ledgerId,
        LocalDate accountingDate,
        String idempotencyKey,
        String reversedBy,
        String reason
) implements Command {
    public ReverseJournalEntryCommand {
        Objects.requireNonNull(journalEntryId, "journalEntryId cannot be null");
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        Objects.requireNonNull(ledgerId, "ledgerId cannot be null");
        Objects.requireNonNull(accountingDate, "accountingDate cannot be null");
        requireText(idempotencyKey, "idempotencyKey");
        requireText(reversedBy, "reversedBy");
        requireText(reason, "reason");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        int maximum = switch (field) {
            case "idempotencyKey" -> 256;
            case "reversedBy" -> 64;
            case "reason" -> 400;
            default -> throw new IllegalArgumentException("Unsupported field: " + field);
        };
        if (value.length() > maximum) {
            throw new IllegalArgumentException(field + " must not exceed " + maximum + " characters");
        }
    }
}
