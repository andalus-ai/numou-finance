package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.Objects;

/**
 * Compatibility facade for callers of the former General Ledger service.
 *
 * Journal construction, validation, posting and persistence are exclusively
 * owned by {@link JournalPostingService}; this facade intentionally contains
 * no repository access or posting algorithm.
 */
@Deprecated(forRemoval = false)
public final class GeneralLedgerService {
    private final JournalPostingService postingService;

    public GeneralLedgerService(JournalPostingService postingService) {
        this.postingService = Objects.requireNonNull(postingService, "postingService");
    }

    public Uni<JournalEntryId> postJournalEntry(PostJournalEntryCommand command) {
        return postingService.post(command);
    }
}