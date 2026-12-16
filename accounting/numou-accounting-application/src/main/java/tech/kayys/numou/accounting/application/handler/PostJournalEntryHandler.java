package tech.kayys.numou.accounting.application.handler;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.accounting.application.compliance.ComplianceRulePipeline;
import tech.kayys.numou.accounting.application.cqrs.CommandHandler;
import tech.kayys.numou.accounting.application.outbox.OutboxRepository;
import tech.kayys.numou.accounting.application.port.AccountRepository;
import tech.kayys.numou.accounting.application.port.FiscalPeriodRepository;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.projection.ProjectionRegistry;
import tech.kayys.numou.accounting.application.service.AccountingComplianceEngine;
import tech.kayys.numou.accounting.application.service.JournalPostingService;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.Objects;

/**
 * CQRS adapter for the canonical journal posting application use case.
 * No posting rules or persistence orchestration belong in this handler.
 */
public class PostJournalEntryHandler implements CommandHandler<PostJournalEntryCommand, JournalEntryId> {
    private final JournalPostingService postingService;

    public PostJournalEntryHandler(JournalPostingService postingService) {
        this.postingService = Objects.requireNonNull(postingService, "postingService");
    }

    /**
     * Compatibility constructor for existing wiring and tests. New composition
     * roots should construct JournalPostingService once and inject it directly.
     */
    public PostJournalEntryHandler(
            JournalEntryRepository journalEntryRepository,
            AccountRepository accountRepository,
            FiscalPeriodRepository fiscalPeriodRepository,
            OutboxRepository outboxRepository,
            ProjectionRegistry projectionRegistry,
            AccountingComplianceEngine complianceEngine,
            ComplianceRulePipeline rulePipeline) {
        this(new JournalPostingService(journalEntryRepository, accountRepository, fiscalPeriodRepository,
                outboxRepository, projectionRegistry, complianceEngine, rulePipeline));
    }

    @Override
    public Uni<JournalEntryId> handle(PostJournalEntryCommand command) {
        return postingService.post(command);
    }
}
