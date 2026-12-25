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

/** Canonical full-storno reversal use case; all durable effects belong to one adapter transaction. */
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
        return journalEntryRepository.findById(command.tenantId(), command.ledgerId(), command.journalEntryId())
                .chain(optional -> {
                    if (optional.isEmpty()) {
                        return Uni.createFrom().failure(new IllegalArgumentException(
                                "Journal entry not found in tenant/ledger scope"));
                    }
                    JournalEntry original = optional.get();
                    if (original.getStatus() != JournalEntry.EntryStatus.POSTED)
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Only a POSTED journal can be fully reversed"));

                    JournalEntryId reversalId = JournalEntryId.generate();
                    Instant accountingInstant = command.accountingDate().atStartOfDay().toInstant(ZoneOffset.UTC);
                    String reversalNumber = "REV-" + original.getEntryNumber() + "-"
                            + UUID.randomUUID().toString().substring(0, 8);
                    JournalEntry reversal = original.createStornoReversal(reversalId, reversalNumber,
                            accountingInstant, command.reversedBy(), command.reason());
                    reversal.post(command.reversedBy());

                    List<OutboxEvent> events = new ArrayList<>();
                    for (DomainEvent event : original.pullDomainEvents()) {
                        if (event instanceof AccountingEvent accountingEvent
                                && "JournalEntryReversed".equals(accountingEvent.eventType())) {
                            String payload = reversalEventPayload(command, reversalId);
                            events.add(OutboxEvent.of("JournalEntry", reversalId.value().toString(),
                                    "JournalEntryReversed", command.tenantId(), command.ledgerId(), payload));
                        }
                    }
                    if (events.isEmpty()) {
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Reversal aggregate did not emit JournalEntryReversed"));
                    }
                    return unitOfWork.reverse(original.id(), reversal, List.copyOf(events),
                            SOURCE_TYPE, command.idempotencyKey());
                });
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
