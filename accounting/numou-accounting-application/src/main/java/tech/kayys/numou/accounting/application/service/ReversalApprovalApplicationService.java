package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.api.command.ApproveReversalApprovalCommand;
import tech.kayys.numou.accounting.application.api.command.ExecuteApprovedReversalCommand;
import tech.kayys.numou.accounting.application.api.command.RequestReversalApprovalCommand;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.AuthorizedReversalActor;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.application.port.ReversalApprovalPolicyPort;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRecord;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRepository;
import tech.kayys.numou.accounting.application.port.ReversalAuthorizationPort;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.reversal.JournalEntryFingerprint;
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Orchestrates request, maker-checker approval and execution of a full reversal.
 * Principal identity is resolved only through ReversalAuthorizationPort; no command actor
 * field is accepted. Financial writes and approval consumption remain in the posting UOW.
 */
public final class ReversalApprovalApplicationService {
    private final JournalEntryRepository journalEntries;
    private final ReversalApprovalRepository approvals;
    private final JournalPostingUnitOfWork postingUnitOfWork;
    private final ReversalAuthorizationPort authorization;
    private final ReversalApprovalPolicyPort policy;
    private final Clock clock;

    public ReversalApprovalApplicationService(
            JournalEntryRepository journalEntries,
            ReversalApprovalRepository approvals,
            JournalPostingUnitOfWork postingUnitOfWork,
            ReversalAuthorizationPort authorization,
            ReversalApprovalPolicyPort policy,
            Clock clock) {
        this.journalEntries = Objects.requireNonNull(journalEntries, "journalEntries");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.postingUnitOfWork = Objects.requireNonNull(postingUnitOfWork, "postingUnitOfWork");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Uni<ReversalApprovalRecord> request(RequestReversalApprovalCommand command) {
        Objects.requireNonNull(command, "command");
        return authorization.authorize(ReversalAuthorizationPort.Action.REQUEST,
                        command.tenantId(), command.ledgerId(), command.originalJournalId())
                .chain(actor -> {
                    requireActorScope(actor, command.tenantId(), command.ledgerId());
                    return journalEntries.findById(command.tenantId(), command.ledgerId(),
                                    command.originalJournalId())
                            .chain(optional -> {
                                if (optional.isEmpty()) {
                                    return Uni.createFrom().failure(new IllegalArgumentException(
                                            "Original journal not found in tenant/ledger scope"));
                                }
                                JournalEntry original = optional.get();
                                requireJournalScope(original, command.tenantId(), command.ledgerId());
                                if (original.getStatus() != JournalEntry.EntryStatus.POSTED || original.isReversal()) {
                                    return Uni.createFrom().failure(new IllegalStateException(
                                            "Only an original POSTED journal can be submitted for full reversal"));
                                }
                                String originalFingerprint = JournalEntryFingerprint.of(original);
                                return policy.resolve(command.tenantId(), command.ledgerId(), original,
                                                command.accountingDate(), actor.principalId())
                                        .chain(snapshot -> {
                                            Instant requestedAt = clock.instant();
                                            ReversalApproval approval = ReversalApproval.request(
                                                    ReversalApprovalId.generate(), command.tenantId(),
                                                    command.ledgerId(), original.id(), originalFingerprint,
                                                    command.accountingDate(), command.reason(), actor.principalId(),
                                                    snapshot.version(), requestedAt,
                                                    requestedAt.plus(snapshot.approvalTtl()));
                                            String fingerprint = requestFingerprint(command, originalFingerprint,
                                                    actor.principalId(), snapshot.version());
                                            return approvals.create(approval, command.requestKey(), fingerprint);
                                        });
                            });
                });
    }

    public Uni<ReversalApprovalRecord> approve(ApproveReversalApprovalCommand command) {
        Objects.requireNonNull(command, "command");
        return approvals.findById(command.tenantId(), command.ledgerId(), command.approvalId())
                .chain(optional -> {
                    if (optional.isEmpty()) {
                        return Uni.createFrom().failure(new IllegalArgumentException(
                                "Reversal approval not found in tenant/ledger scope"));
                    }
                    ReversalApprovalRecord record = optional.get();
                    ReversalApproval approval = record.approval();
                    requireApprovalScope(approval, command.tenantId(), command.ledgerId());
                    return authorization.authorize(ReversalAuthorizationPort.Action.APPROVE,
                                    command.tenantId(), command.ledgerId(), approval.originalJournalId())
                            .chain(actor -> {
                                requireActorScope(actor, command.tenantId(), command.ledgerId());
                                approval.approve(actor.principalId(), clock.instant());
                                return approvals.update(approval, command.expectedVersion(),
                                        actor.principalId(), command.decisionReason());
                            });
                });
    }

    public Uni<JournalEntryId> execute(ExecuteApprovedReversalCommand command) {
        Objects.requireNonNull(command, "command");
        return approvals.findById(command.tenantId(), command.ledgerId(), command.approvalId())
                .chain(optional -> {
                    if (optional.isEmpty()) {
                        return Uni.createFrom().failure(new IllegalArgumentException(
                                "Reversal approval not found in tenant/ledger scope"));
                    }
                    ReversalApprovalRecord record = optional.get();
                    ReversalApproval approval = record.approval();
                    requireApprovalScope(approval, command.tenantId(), command.ledgerId());
                    if (record.version() != command.expectedApprovalVersion()) {
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Reversal approval version changed; reload before execution"));
                    }
                    if (approval.state() != ReversalApproval.State.APPROVED) {
                        return Uni.createFrom().failure(new IllegalStateException(
                                "Only an APPROVED reversal request can be executed"));
                    }
                    return authorization.authorize(ReversalAuthorizationPort.Action.EXECUTE,
                                    command.tenantId(), command.ledgerId(), approval.originalJournalId())
                            .chain(actor -> {
                                requireActorScope(actor, command.tenantId(), command.ledgerId());
                                if (!actor.principalId().equals(approval.approverPrincipalId())) {
                                    return Uni.createFrom().failure(new SecurityException(
                                            "Only the verified approver can execute this approved reversal"));
                                }
                                return journalEntries.findById(command.tenantId(), command.ledgerId(),
                                                approval.originalJournalId())
                                        .chain(originalOptional -> {
                                            if (originalOptional.isEmpty()) {
                                                return Uni.createFrom().failure(new IllegalArgumentException(
                                                        "Original journal not found in tenant/ledger scope"));
                                            }
                                            JournalEntry original = originalOptional.get();
                                            requireJournalScope(original, command.tenantId(), command.ledgerId());
                                            if (original.getStatus() != JournalEntry.EntryStatus.POSTED
                                                    || original.isReversal()) {
                                                return Uni.createFrom().failure(new IllegalStateException(
                                                        "Only an original POSTED journal can be reversed"));
                                            }
                                            String originalFingerprint = JournalEntryFingerprint.of(original);
                                            if (!approval.originalJournalFingerprint().equals(originalFingerprint)) {
                                                return Uni.createFrom().failure(new IllegalStateException(
                                                        "Original journal changed after reversal approval"));
                                            }
                                            Instant accountingInstant = approval.accountingDate()
                                                    .atStartOfDay().toInstant(ZoneOffset.UTC);
                                            String reversalNumber = "REV-" + original.getEntryNumber() + "-"
                                                    + UUID.randomUUID().toString().substring(0, 8);
                                            JournalEntry reversal = original.createImmutableStornoReversal(
                                                    JournalEntryId.generate(), reversalNumber, accountingInstant,
                                                    actor.principalId(), approval.reason());
                                            reversal.post(actor.principalId());
                                            OutboxEvent event = OutboxEvent.of("JournalEntry",
                                                    reversal.id().value().toString(), "JournalEntryReversed",
                                                    command.tenantId(), command.ledgerId(),
                                                    reversalEventPayload(approval, reversal.id()));
                                            return postingUnitOfWork.reverse(original, reversal, List.of(event),
                                                    approval.id(), record.version(), actor.principalId(),
                                                    command.idempotencyKey(),
                                                    JournalEntryFingerprint.ofReversal(reversal));
                                        });
                            });
                });
    }

    private static void requireJournalScope(JournalEntry entry,
                                            tech.kayys.numou.accounting.domain.multitenancy.TenantRef tenantId,
                                            tech.kayys.numou.accounting.domain.ledger.LedgerId ledgerId) {
        if (!entry.tenantId().equals(tenantId) || !entry.ledgerId().equals(ledgerId)) {
            throw new SecurityException("Journal repository returned an entry outside the requested tenant/ledger");
        }
    }

    private static void requireApprovalScope(ReversalApproval approval,
                                             tech.kayys.numou.accounting.domain.multitenancy.TenantRef tenantId,
                                             tech.kayys.numou.accounting.domain.ledger.LedgerId ledgerId) {
        if (!approval.tenantId().equals(tenantId) || !approval.ledgerId().equals(ledgerId)) {
            throw new SecurityException("Approval repository returned a record outside the requested tenant/ledger");
        }
    }

    private static void requireActorScope(AuthorizedReversalActor actor,
                                          tech.kayys.numou.accounting.domain.multitenancy.TenantRef tenantId,
                                          tech.kayys.numou.accounting.domain.ledger.LedgerId ledgerId) {
        if (!actor.tenantId().equals(tenantId) || !actor.ledgerId().equals(ledgerId)) {
            throw new SecurityException("Verified principal scope does not match the requested tenant/ledger");
        }
    }

    private static String requestFingerprint(RequestReversalApprovalCommand command,
                                             String originalFingerprint, String requester, String policyVersion) {
        StringBuilder value = new StringBuilder();
        append(value, command.tenantId().value());
        append(value, command.ledgerId().value());
        append(value, command.originalJournalId().value().toString());
        append(value, originalFingerprint);
        append(value, command.accountingDate().toString());
        append(value, command.reason());
        append(value, requester);
        append(value, policyVersion);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void append(StringBuilder target, String field) {
        String normalized = Objects.toString(field, "");
        target.append(normalized.length()).append(':').append(normalized);
    }

    private static String reversalEventPayload(ReversalApproval approval, JournalEntryId reversalId) {
        return "{\"schemaVersion\":1"
                + ",\"eventType\":\"JournalEntryReversed\""
                + ",\"tenantId\":\"" + json(approval.tenantId().value()) + "\""
                + ",\"ledgerId\":\"" + json(approval.ledgerId().value()) + "\""
                + ",\"originalJournalEntryId\":\"" + approval.originalJournalId().value() + "\""
                + ",\"reversalJournalEntryId\":\"" + reversalId.value() + "\""
                + ",\"accountingDate\":\"" + approval.accountingDate() + "\""
                + ",\"actor\":\"" + json(approval.approverPrincipalId()) + "\""
                + ",\"reason\":\"" + json(approval.reason()) + "\"}";
    }

    private static String json(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
