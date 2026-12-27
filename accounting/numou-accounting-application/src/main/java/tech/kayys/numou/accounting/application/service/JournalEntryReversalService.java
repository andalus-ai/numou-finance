package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ReverseJournalEntryCommand;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.domain.event.AccountingEvent;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.foundation.domain.event.DomainEvent;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * @deprecated Unapproved reversal path is disabled. Use ReversalApprovalApplicationService.
 */
@Deprecated(forRemoval = true)
public final class JournalEntryReversalService {
    private static final String SOURCE_TYPE = "journal-reversal";

    private final JournalEntryRepository journalEntryRepository;
    private final JournalPostingUnitOfWork unitOfWork;

    public JournalEntryReversalService(JournalEntryRepository journalEntryRepository,
                                       JournalPostingUnitOfWork unitOfWork) {
        this.journalEntryRepository = Objects.requireNonNull(journalEntryRepository);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
    }

    public Uni<JournalEntryId> reverse(ReverseJournalEntryCommand command) {
        Objects.requireNonNull(command, "command");
        return Uni.createFrom().failure(new SecurityException(
                "Unapproved journal reversal is disabled; submit and execute a durable maker-checker approval"));
    }

    private static String reversalEventPayload(ReverseJournalEntryCommand command, JournalEntryId reversalId) {
        return "{\"schemaVersion\":1"
                + ",\"eventType\":\"JournalEntryReversed\""
                + ",\"tenantId\":\"" + json(command.tenantId().value()) + "\""
                + ",\"ledgerId\":\"" + json(command.ledgerId().value()) + "\""
                + ",\"originalJournalEntryId\":\"" + command.journalEntryId().value() + "\""
                + ",\"reversalJournalEntryId\":\"" + reversalId.value() + "\""
                + ",\"accountingDate\":\"" + command.accountingDate() + "\""
                + ",\"actor\":\"" + json(command.reversedBy()) + "\""
                + ",\"reason\":\"" + json(command.reason()) + "\"}";
    }

    private static String json(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
