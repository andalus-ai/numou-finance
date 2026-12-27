package tech.kayys.numou.accounting.interfaces.authorization;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.application.port.ReversalAuthorizationPort;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.model.JournalEntry;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertThrows;

class DenyByDefaultReversalAdaptersTest {
    @Test
    void authorizationAdapterDeniesWhenSecurityContextIsNotComposed() {
        var adapter = new DenyByDefaultReversalAuthorizationAdapter();
        assertThrows(RuntimeException.class, () -> adapter.authorize(
                ReversalAuthorizationPort.Action.REQUEST, TenantRef.of("tenant-a"),
                LedgerId.of("primary"), JournalEntryId.generate()).await().indefinitely());
    }

    @Test
    void policyAdapterDeniesWhenNoVersionedPolicyIsConfigured() {
        var adapter = new DenyByDefaultReversalApprovalPolicyAdapter();
        var original = new JournalEntry(JournalEntryId.generate(), TenantRef.of("tenant-a"),
                LedgerId.of("primary"), "JE-1", Instant.parse("2026-12-27T00:00:00Z"), "Original");
        assertThrows(RuntimeException.class, () -> adapter.resolve(
                TenantRef.of("tenant-a"), LedgerId.of("primary"), original,
                LocalDate.of(2026, 12, 27), "maker-1").await().indefinitely());
    }
}
