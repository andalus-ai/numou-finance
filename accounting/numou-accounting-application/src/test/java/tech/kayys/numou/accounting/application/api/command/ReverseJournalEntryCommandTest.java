package tech.kayys.numou.accounting.application.api.command;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class ReverseJournalEntryCommandTest {

    @Test
    void canonicalConstructorPreservesExplicitScopeAndRetryMetadata() {
        JournalEntryId journalId = JournalEntryId.generate();
        LocalDate accountingDate = LocalDate.of(2026, 12, 26);

        ReverseJournalEntryCommand command = new ReverseJournalEntryCommand(
                journalId, TenantRef.defaultTenant(), LedgerId.primary(), accountingDate,
                "reverse-request-123", "correlation-1", "causation-1", "principal-1", "Correction");

        assertEquals(journalId, command.journalEntryId());
        assertEquals(accountingDate, command.accountingDate());
        assertEquals("reverse-request-123", command.idempotencyKey());
        assertEquals("correlation-1", command.correlationId());
        assertEquals("causation-1", command.causationId());
    }

    @Test
    @SuppressWarnings("deprecation")
    void legacyScopedConstructorSuppliesCompatibilityMetadata() {
        JournalEntryId journalId = JournalEntryId.generate();

        ReverseJournalEntryCommand command = new ReverseJournalEntryCommand(
                journalId, TenantRef.defaultTenant(), LedgerId.primary(), "principal-1", "Correction");

        assertEquals(journalId, command.journalEntryId());
        assertNotNull(command.accountingDate());
        assertEquals("legacy-reversal:" + journalId.value(), command.idempotencyKey());
    }

    @Test
    void rejectsBlankIdempotencyKey() {
        assertThrows(IllegalArgumentException.class, () -> new ReverseJournalEntryCommand(
                JournalEntryId.generate(), TenantRef.defaultTenant(), LedgerId.primary(),
                LocalDate.of(2026, 12, 26), " ", null, null, "principal-1", "Correction"));
    }

    @Test
    void rejectsInvalidOptionalTraceMetadata() {
        assertThrows(IllegalArgumentException.class, () -> new ReverseJournalEntryCommand(
                JournalEntryId.generate(), TenantRef.defaultTenant(), LedgerId.primary(),
                LocalDate.of(2026, 12, 26), "reverse-request-123", " ", null, "principal-1", "Correction"));
    }
}
