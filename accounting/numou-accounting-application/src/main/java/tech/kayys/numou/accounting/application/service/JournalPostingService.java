package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.accounting.application.compliance.ComplianceRulePipeline;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.FiscalPeriodRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.domain.event.AccountingEvent;
import tech.kayys.numou.accounting.domain.event.DomainEvent;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Canonical journal-posting use case. All durable writes are delegated to the
 * atomic unit-of-work port; no repository-by-repository partial commit path remains.
 */
public final class JournalPostingService {
    private final FiscalPeriodRepository fiscalPeriodRepository;
    private final JournalPostingUnitOfWork unitOfWork;
    private final AccountingComplianceEngine complianceEngine;
    private final ComplianceRulePipeline rulePipeline;

    public JournalPostingService(
            FiscalPeriodRepository fiscalPeriodRepository,
            JournalPostingUnitOfWork unitOfWork,
            AccountingComplianceEngine complianceEngine,
            ComplianceRulePipeline rulePipeline) {
        this.fiscalPeriodRepository = Objects.requireNonNull(fiscalPeriodRepository);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        this.complianceEngine = Objects.requireNonNull(complianceEngine);
        this.rulePipeline = Objects.requireNonNull(rulePipeline);
    }

    public Uni<JournalEntryId> post(PostJournalEntryCommand command) {
        Objects.requireNonNull(command, "command");
        TenantRef tenantId = Objects.requireNonNull(command.tenantId(), "tenantId is required");
        LedgerId ledgerId = Objects.requireNonNull(command.ledgerId(), "ledgerId is required");

        JournalEntryId entryId = command.journalEntryId() != null
                ? command.journalEntryId() : JournalEntryId.generate();
        JournalEntry entry = new JournalEntry(entryId, tenantId, ledgerId,
                command.referenceNumber() != null ? command.referenceNumber()
                        : "JE-" + UUID.randomUUID().toString().substring(0, 8),
                Instant.now(), command.description());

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
                    List<OutboxEvent> events = new ArrayList<>();
                    for (DomainEvent event : entry.pullDomainEvents()) {
                        if (event instanceof AccountingEvent accountingEvent) {
                            events.add(OutboxEvent.of("JournalEntry", entryId.value().toString(),
                                    accountingEvent.eventType(), accountingEvent.tenantId(),
                                    accountingEvent.ledgerId(), eventPayload(accountingEvent)));
                        }
                    }
                    return unitOfWork.commit(entry, List.copyOf(events), command.sourceType(), command.sourceId());
                });
    }

    private static String eventPayload(AccountingEvent event) {
        String encoded = Base64.getEncoder().encodeToString(
                event.toString().getBytes(StandardCharsets.UTF_8));
        return "{\"eventType\":\"" + event.eventType()
                + "\",\"payloadBase64\":\"" + encoded + "\"}";
    }
}
