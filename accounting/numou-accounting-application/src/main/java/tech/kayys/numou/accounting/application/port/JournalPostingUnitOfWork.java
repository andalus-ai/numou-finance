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
     * Atomically persists a full immutable reversal. The original snapshot is used
     * for semantic validation; the adapter must reload and lock the durable original
     * inside the same transaction before applying any writes.
     */
    default Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry postedReversal,
                                List<OutboxEvent> outboxEvents, String idempotencyKey,
                                String requestFingerprint) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Atomic journal reversal is not supported by this unit-of-work adapter"));
    }
}
