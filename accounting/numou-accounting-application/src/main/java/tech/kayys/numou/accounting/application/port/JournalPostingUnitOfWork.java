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
}
