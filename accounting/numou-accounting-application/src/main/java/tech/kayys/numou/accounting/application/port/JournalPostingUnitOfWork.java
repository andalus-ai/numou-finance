package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.domain.model.JournalEntry;

import java.util.List;

/**
 * Atomic persistence boundary for a posted journal and its balance/outbox effects.
 * Implementations must commit all supplied state together or roll it all back.
 */
public interface JournalPostingUnitOfWork {
    Uni<Void> commit(JournalEntry postedEntry, List<OutboxEvent> outboxEvents);
}
