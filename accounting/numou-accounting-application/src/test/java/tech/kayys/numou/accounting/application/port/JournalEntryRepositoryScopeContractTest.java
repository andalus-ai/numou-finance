package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JournalEntryRepositoryScopeContractTest {

    @Test
    void unscopedCompatibilityMethodsFailClosed() {
        JournalEntryRepository repository = scopedOnlyRepository();

        assertThrows(RuntimeException.class,
                () -> repository.findById(JournalEntryId.generate()).await().indefinitely());
        assertThrows(RuntimeException.class,
                () -> repository.findAll().await().indefinitely());
    }

    @Test
    void scopedMethodsRemainAvailableWithoutUnscopedFallback() {
        JournalEntryRepository repository = scopedOnlyRepository();

        assertEquals(Optional.empty(), repository.findById(
                TenantRef.of("tenant-a"), LedgerId.of("primary"), JournalEntryId.generate())
                .await().indefinitely());
        assertEquals(List.of(), repository.findAll(
                TenantRef.of("tenant-a"), LedgerId.of("primary")).await().indefinitely());
    }

    private static JournalEntryRepository scopedOnlyRepository() {
        return new JournalEntryRepository() {
            @Override
            public Uni<Optional<JournalEntry>> findById(
                    TenantRef tenantId, LedgerId ledgerId, JournalEntryId id) {
                return Uni.createFrom().item(Optional.empty());
            }

            @Override
            public Uni<List<JournalEntry>> findAll(TenantRef tenantId, LedgerId ledgerId) {
                return Uni.createFrom().item(List.of());
            }

            @Override
            public Uni<Void> save(JournalEntry entry) {
                return Uni.createFrom().voidItem();
            }
        };
    }
}
