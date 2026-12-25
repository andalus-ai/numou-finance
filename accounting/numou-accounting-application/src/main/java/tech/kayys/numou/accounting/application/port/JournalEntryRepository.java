package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.List;
import java.util.Optional;

/**
 * Persistence boundary for journal entries.
 *
 * <p>Every application read must carry both tenant and ledger scope. Adapters
 * must apply that scope in the persistence query itself, before any journal
 * header or line is materialized. Implementations cannot inherit an
 * application-memory filtering fallback.</p>
 */
public interface JournalEntryRepository {

    /**
     * Legacy unscoped lookup retained only for source compatibility.
     * New application code must use the tenant/ledger-scoped overload.
     */
    @Deprecated(forRemoval = true)
    default Uni<Optional<JournalEntry>> findById(JournalEntryId id) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped journal lookup is disabled; provide tenant and ledger scope"));
    }

    /**
     * Legacy unscoped listing retained only for source compatibility.
     * New application code must use the tenant/ledger-scoped overload.
     */
    @Deprecated(forRemoval = true)
    default Uni<List<JournalEntry>> findAll() {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped journal listing is disabled; provide tenant and ledger scope"));
    }

    Uni<Optional<JournalEntry>> findById(TenantRef tenantId, LedgerId ledgerId, JournalEntryId id);

    Uni<List<JournalEntry>> findAll(TenantRef tenantId, LedgerId ledgerId);

    Uni<Void> save(JournalEntry entry);
}
