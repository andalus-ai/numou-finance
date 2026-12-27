package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.RequestReversalApprovalCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRecord;
import tech.kayys.numou.accounting.application.service.ReversalApprovalApplicationService;

import java.util.Objects;

public final class RequestReversalApprovalHandler
        implements CommandHandler<RequestReversalApprovalCommand, ReversalApprovalRecord> {
    private final ReversalApprovalApplicationService service;

    public RequestReversalApprovalHandler(ReversalApprovalApplicationService service) {
        this.service = Objects.requireNonNull(service);
    }

    @Override
    public Uni<ReversalApprovalRecord> handle(RequestReversalApprovalCommand command) {
        return service.request(command);
    }
}
