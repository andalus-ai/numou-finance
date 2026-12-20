package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ReverseJournalEntryCommand;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Canonical application entry point for atomic, immutable journal reversal. */
public final class JournalEntryReversalService {
    private final JournalEntryRepository journalEntryRepository;
    private final JournalPostingUnitOfWork postingUnitOfWork;

    public JournalEntryReversalService(
            JournalEntryRepository journalEntryRepository,
            JournalPostingUnitOfWork postingUnitOfWork) {
        this.journalEntryRepository = Objects.requireNonNull(journalEntryRepository);
        this.postingUnitOfWork = Objects.requireNonNull(postingUnitOfWork);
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
                    if (original.getStatus() != JournalEntry.EntryStatus.POSTED || original.isReversal()) {
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Only an original POSTED journal can be fully reversed"));
                    }

                    Instant accountingInstant = command.accountingDate().atStartOfDay(ZoneOffset.UTC).toInstant();
                    JournalEntryId reversalId = JournalEntryId.generate();
                    String reversalNumber = "REV-" + original.getEntryNumber() + "-"
                            + UUID.randomUUID().toString().substring(0, 8);
                    JournalEntry reversal = original.createImmutableStornoReversal(
                            reversalId, reversalNumber, accountingInstant, command.reversedBy(), command.reason());
                    reversal.post(command.reversedBy());

                    Instant occurredAt = Instant.now();
                    UUID eventId = UUID.randomUUID();
                    String payload = reversalEventPayload(
                            command, eventId, original.id(), reversal.id(), occurredAt);
                    OutboxEvent event = new OutboxEvent(eventId, "JournalEntry",
                            reversal.id().value().toString(), "JournalEntryReversed",
                            command.tenantId(), command.ledgerId(), payload, occurredAt, null);

                    return postingUnitOfWork.reverse(original, reversal, List.of(event),
                            command.idempotencyKey(), requestFingerprint(command));
                });
    }

    private static String requestFingerprint(ReverseJournalEntryCommand command) {
        StringBuilder canonical = new StringBuilder();
        append(canonical, "journal-reversal-v1");
        append(canonical, command.tenantId().value());
        append(canonical, command.ledgerId().value());
        append(canonical, command.journalEntryId().value().toString());
        append(canonical, command.accountingDate().toString());
        append(canonical, command.reversedBy());
        append(canonical, command.reason());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void append(StringBuilder target, String value) {
        String safe = Objects.toString(value, "");
        target.append(safe.length()).append(':').append(safe);
    }

    private static String reversalEventPayload(
            ReverseJournalEntryCommand command, UUID eventId, JournalEntryId originalId,
            JournalEntryId reversalId, Instant occurredAt) {
        StringBuilder payload = new StringBuilder("{")
                .append("\"eventId\":\"").append(eventId).append("\",")
                .append("\"schemaVersion\":1,")
                .append("\"tenantId\":\"").append(json(command.tenantId().value())).append("\",")
                .append("\"ledgerId\":\"").append(json(command.ledgerId().value())).append("\",")
                .append("\"originalJournalId\":\"").append(json(originalId.value().toString())).append("\",")
                .append("\"reversalJournalId\":\"").append(json(reversalId.value().toString())).append("\",")
                .append("\"actor\":\"").append(json(command.reversedBy())).append("\",")
                .append("\"reason\":\"").append(json(command.reason())).append("\",")
                .append("\"accountingDate\":\"").append(command.accountingDate()).append("\",")
                .append("\"occurredAt\":\"").append(occurredAt).append("\"");
        appendOptional(payload, "correlationId", command.correlationId());
        appendOptional(payload, "causationId", command.causationId());
        return payload.append('}').toString();
    }

    private static void appendOptional(StringBuilder payload, String name, String value) {
        if (value != null) {
            payload.append(",\"").append(name).append("\":\"").append(json(value)).append("\"");
        }
    }

    private static String json(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (ch < 0x20) escaped.append(String.format("\\u%04x", (int) ch));
                    else escaped.append(ch);
                }
            }
        }
        return escaped.toString();
    }
}
