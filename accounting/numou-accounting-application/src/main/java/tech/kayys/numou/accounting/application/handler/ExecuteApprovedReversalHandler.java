package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ExecuteApprovedReversalCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.service.ReversalApprovalApplicationService;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.Objects;

public final class ExecuteApprovedReversalHandler
        implements CommandHandler<ExecuteApprovedReversalCommand, JournalEntryId> {
    private final ReversalApprovalApplicationService service;

    public ExecuteApprovedReversalHandler(ReversalApprovalApplicationService service) {
        this.service = Objects.requireNonNull(service);
    }

    @Override
    public Uni<JournalEntryId> handle(ExecuteApprovedReversalCommand command) {
        return service.execute(command);
    }
}
