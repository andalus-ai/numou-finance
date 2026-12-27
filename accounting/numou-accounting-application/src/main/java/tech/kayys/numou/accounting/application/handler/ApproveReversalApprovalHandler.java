package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ApproveReversalApprovalCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRecord;
import tech.kayys.numou.accounting.application.service.ReversalApprovalApplicationService;

import java.util.Objects;

public final class ApproveReversalApprovalHandler
        implements CommandHandler<ApproveReversalApprovalCommand, ReversalApprovalRecord> {
    private final ReversalApprovalApplicationService service;

    public ApproveReversalApprovalHandler(ReversalApprovalApplicationService service) {
        this.service = Objects.requireNonNull(service);
    }

    @Override
    public Uni<ReversalApprovalRecord> handle(ApproveReversalApprovalCommand command) {
        return service.approve(command);
    }
}
