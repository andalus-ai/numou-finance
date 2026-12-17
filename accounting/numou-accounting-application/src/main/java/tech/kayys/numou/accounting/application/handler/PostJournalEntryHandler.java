package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.service.JournalPostingService;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.Objects;

/**
 * CQRS adapter for the canonical journal posting application use case.
 * Posting rules and persistence orchestration belong to JournalPostingService.
 */
public final class PostJournalEntryHandler implements CommandHandler<PostJournalEntryCommand, JournalEntryId> {
    private final JournalPostingService postingService;

    public PostJournalEntryHandler(JournalPostingService postingService) {
        this.postingService = Objects.requireNonNull(postingService, "postingService");
    }

    @Override
    public Uni<JournalEntryId> handle(PostJournalEntryCommand command) {
        return postingService.post(command);
    }
}
