package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;

import java.util.List;

/** Atomic journal, balance, outbox and source-idempotency persistence boundary. */
public interface JournalPostingUnitOfWork {
    Uni<JournalEntryId> commit(JournalEntry postedEntry, List<OutboxEvent> outboxEvents,
                               String sourceType, String sourceId);

    /**
     * Atomically records a full storno reversal without changing the original posted journal.
     * Implementations must lock the original in tenant/ledger scope, enforce one reversal per
     * original, reserve the supplied source identity, validate the accounting period, lock
     * accounts deterministically, and commit journal, balances and outbox together.
     */
    default Uni<JournalEntryId> reverse(JournalEntryId originalId, JournalEntry reversalEntry,
                                        List<OutboxEvent> outboxEvents, String sourceType, String sourceId) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Atomic journal reversal is not supported by this unit-of-work adapter"));
    }
}
