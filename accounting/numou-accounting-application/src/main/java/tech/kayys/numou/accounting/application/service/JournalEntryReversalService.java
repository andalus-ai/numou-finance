package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ReverseJournalEntryCommand;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.Objects;

/**
 * @deprecated Unapproved reversal path is disabled. Use ReversalApprovalApplicationService.
 *
 * <p>This compatibility facade intentionally performs no persistence operation. It remains
 * temporarily so old internal callers fail closed instead of silently bypassing maker-checker.</p>
 */
@Deprecated(forRemoval = true)
public final class JournalEntryReversalService {
    public JournalEntryReversalService(JournalEntryRepository journalEntries,
                                       JournalPostingUnitOfWork postingUnitOfWork) {
        Objects.requireNonNull(journalEntries, "journalEntries");
        Objects.requireNonNull(postingUnitOfWork, "postingUnitOfWork");
    }

    public Uni<JournalEntryId> reverse(ReverseJournalEntryCommand command) {
        Objects.requireNonNull(command, "command");
        return Uni.createFrom().failure(new SecurityException(
                "Unapproved journal reversal is disabled; submit and execute a durable maker-checker approval"));
    }
}
