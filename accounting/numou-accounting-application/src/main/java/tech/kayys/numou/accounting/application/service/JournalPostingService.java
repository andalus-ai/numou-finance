package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.compliance.ComplianceRulePipeline;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.outbox.OutboxRepository;
import tech.kayys.numou.accounting.application.port.AccountRepository;
import tech.kayys.numou.accounting.application.port.FiscalPeriodRepository;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.projection.ProjectionRegistry;
import tech.kayys.numou.accounting.domain.event.AccountingEvent;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.Account;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.foundation.domain.event.DomainEvent;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/**
 * Canonical orchestration entry point for posting journal entries.
 *
 * <p>All command adapters should delegate here. This service centralizes
 * journal construction, scoped validation, balance application and outbox
 * coordination. The current repository ports still perform independent
 * writes; atomic unit-of-work support is a separate M1.2 requirement.</p>
 */
public final class JournalPostingService {
    private final JournalEntryRepository journalEntryRepository;
    private final AccountRepository accountRepository;
    private final FiscalPeriodRepository fiscalPeriodRepository;
    private final OutboxRepository outboxRepository;
    private final ProjectionRegistry projectionRegistry;
    private final AccountingComplianceEngine complianceEngine;
    private final ComplianceRulePipeline rulePipeline;

    public JournalPostingService(
            JournalEntryRepository journalEntryRepository,
            AccountRepository accountRepository,
            FiscalPeriodRepository fiscalPeriodRepository,
            OutboxRepository outboxRepository,
            ProjectionRegistry projectionRegistry,
            AccountingComplianceEngine complianceEngine,
            ComplianceRulePipeline rulePipeline) {
        this.journalEntryRepository = Objects.requireNonNull(journalEntryRepository);
        this.accountRepository = Objects.requireNonNull(accountRepository);
        this.fiscalPeriodRepository = Objects.requireNonNull(fiscalPeriodRepository);
        this.outboxRepository = Objects.requireNonNull(outboxRepository);
        this.projectionRegistry = Objects.requireNonNull(projectionRegistry);
        this.complianceEngine = Objects.requireNonNull(complianceEngine);
        this.rulePipeline = Objects.requireNonNull(rulePipeline);
    }

    public Uni<JournalEntryId> post(PostJournalEntryCommand command) {
        Objects.requireNonNull(command, "command");
        TenantRef tenantId = Objects.requireNonNull(command.tenantId(), "tenantId is required");
        LedgerId ledgerId = Objects.requireNonNull(command.ledgerId(), "ledgerId is required");

        JournalEntryId entryId = command.journalEntryId() != null
                ? command.journalEntryId() : JournalEntryId.generate();
        Instant createdAt = Instant.now();
        JournalEntry entry = new JournalEntry(entryId, tenantId, ledgerId,
                command.referenceNumber() != null ? command.referenceNumber()
                        : "JE-" + UUID.randomUUID().toString().substring(0, 8),
                createdAt, command.description());

        for (PostJournalEntryCommand.JournalLineCommand lineCmd : command.lines()) {
            AccountId accountId = AccountId.of(lineCmd.accountId());
            Money amount = Money.of(new BigDecimal(lineCmd.amount()), lineCmd.currencyCode());
            Money debit = "DEBIT".equalsIgnoreCase(lineCmd.type())
                    ? amount : Money.zero(lineCmd.currencyCode());
            Money credit = "CREDIT".equalsIgnoreCase(lineCmd.type())
                    ? amount : Money.zero(lineCmd.currencyCode());
            entry.addLine(accountId, debit, credit, lineCmd.description());
        }

        complianceEngine.validateJournalEntry(entry);
        rulePipeline.execute(entry, complianceEngine.getConfiguration());
        entry.post(command.postedBy() != null ? command.postedBy() : "system");
        LocalDate accountingDate = LocalDate.ofInstant(entry.getEntryDate(), ZoneOffset.UTC);

        return fiscalPeriodRepository.findActivePeriod(tenantId, ledgerId, accountingDate)
                .chain(optionalPeriod -> {
                    if (optionalPeriod.isPresent() && !optionalPeriod.get().isOpen()
                            && complianceEngine.getConfiguration().strictPeriodLocking()) {
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Cannot post entry into closed or locked fiscal period: "
                                        + optionalPeriod.get().getPeriodName()));
                    }

                    Uni<Void> applyLines = Uni.createFrom().voidItem();
                    for (JournalEntry.JournalLine line : entry.getLines()) {
                        applyLines = applyLines.chain(() -> accountRepository
                                .findById(tenantId, ledgerId, line.accountId())
                                .chain(optionalAccount -> {
                                    if (optionalAccount.isEmpty()) {
                                        return Uni.createFrom().failure(new IllegalArgumentException(
                                                "Account not found in tenant/ledger scope: " + line.accountId()));
                                    }
                                    Account account = optionalAccount.get();
                                    complianceEngine.validateAccount(account);
                                    if (line.debit().isPositive()) account.debit(line.debit());
                                    if (line.credit().isPositive()) account.credit(line.credit());
                                    return accountRepository.save(account);
                                }));
                    }

                    return applyLines.chain(() -> journalEntryRepository.save(entry))
                            .chain(() -> persistOutboxEvents(entry, entryId))
                            .map(ignored -> entryId);
                });
    }

    private Uni<Void> persistOutboxEvents(JournalEntry entry, JournalEntryId entryId) {
        Uni<Void> chain = Uni.createFrom().voidItem();
        for (DomainEvent event : entry.pullDomainEvents()) {
            if (event instanceof AccountingEvent accountingEvent) {
                OutboxEvent outbox = OutboxEvent.of("JournalEntry", entryId.value().toString(),
                        accountingEvent.eventType(), accountingEvent.tenantId(),
                        accountingEvent.ledgerId(), accountingEvent.toString());
                chain = chain.chain(() -> outboxRepository.save(outbox));
                // Projection delivery is currently retained for compatibility. M1.2 moves it
                // behind committed outbox processing so projection failure cannot fail posting.
                chain = chain.chain(() -> projectionRegistry.publishToProjections(accountingEvent));
            }
        }
        return chain;
    }
}
