package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ReverseJournalEntryCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.service.JournalEntryReversalService;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import java.util.Objects;

/** CQRS adapter; reversal policy and orchestration live in JournalEntryReversalService. */
public final class ReverseJournalEntryHandler implements CommandHandler<ReverseJournalEntryCommand, JournalEntryId> {
    private final JournalEntryReversalService reversalService;
    public ReverseJournalEntryHandler(JournalEntryReversalService reversalService) {
        this.reversalService = Objects.requireNonNull(reversalService);
    }
    @Override
    public Uni<JournalEntryId> handle(ReverseJournalEntryCommand command) {
        return reversalService.reverse(command);
    }
}
