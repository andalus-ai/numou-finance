package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.application.api.command.ApproveReversalApprovalCommand;
import tech.kayys.numou.accounting.application.api.command.ExecuteApprovedReversalCommand;
import tech.kayys.numou.accounting.application.api.command.RequestReversalApprovalCommand;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.*;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;
import tech.kayys.numou.foundation.domain.valueobject.Currency;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ReversalApprovalApplicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-27T03:00:00Z");
    private static final TenantRef TENANT = TenantRef.of("tenant-approval-service");
    private static final LedgerId LEDGER = LedgerId.of("primary");
    private static final LocalDate ACCOUNTING_DATE = LocalDate.of(2026, 12, 27);

    @Test
    void requestApproveAndExecuteUseVerifiedActorsAndApprovalBoundUnitOfWork() {
        JournalEntry original = postedOriginal();
        InMemoryJournalEntries journals = new InMemoryJournalEntries(original);
        InMemoryApprovals approvals = new InMemoryApprovals();
        CapturingUnitOfWork unitOfWork = new CapturingUnitOfWork();
        ReversalAuthorizationPort authorization = (action, tenant, ledger, journalId) ->
                Uni.createFrom().item(new AuthorizedReversalActor(
                        action == ReversalAuthorizationPort.Action.REQUEST ? "maker-1" : "checker-1",
                        tenant, ledger));
        ReversalApprovalPolicyPort policy = (tenant, ledger, entry, date, requester) ->
                Uni.createFrom().item(new ReversalApprovalPolicyPort.Policy("reversal-policy-v3",
                        Duration.ofMinutes(20)));
        ReversalApprovalApplicationService service = new ReversalApprovalApplicationService(
                journals, approvals, unitOfWork, authorization, policy,
                Clock.fixed(NOW, ZoneOffset.UTC));

        RequestReversalApprovalCommand request = new RequestReversalApprovalCommand(
                original.id(), TENANT, LEDGER, ACCOUNTING_DATE, "request-reversal-1",
                "Correct an erroneous journal");
        ReversalApprovalRecord created = service.request(request).await().indefinitely();
        assertEquals(ReversalApproval.State.REQUESTED, created.approval().state());
        assertEquals("maker-1", created.approval().requesterPrincipalId());
        assertEquals("reversal-policy-v3", created.approval().policyVersion());

        ReversalApprovalRecord replay = service.request(request).await().indefinitely();
        assertEquals(created.approval().id(), replay.approval().id(),
                "same request key and semantics must return the canonical approval");

        ReversalApprovalRecord approved = service.approve(new ApproveReversalApprovalCommand(
                created.approval().id(), TENANT, LEDGER, created.version(), "Reviewed source evidence"))
                .await().indefinitely();
        assertEquals(ReversalApproval.State.APPROVED, approved.approval().state());
        assertEquals("checker-1", approved.approval().approverPrincipalId());
        assertEquals(1, approved.version());

        ReversalAuthorizationPort wrongExecutor = (action, tenant, ledger, journalId) ->
                Uni.createFrom().item(new AuthorizedReversalActor("different-principal", tenant, ledger));
        ReversalApprovalApplicationService unauthorizedExecutor = new ReversalApprovalApplicationService(
                journals, approvals, unitOfWork, wrongExecutor, policy, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThrows(RuntimeException.class, () -> unauthorizedExecutor.execute(
                new ExecuteApprovedReversalCommand(approved.approval().id(), TENANT, LEDGER,
                        approved.version(), "wrong-executor-key")).await().indefinitely());
        assertNull(unitOfWork.approvalId, "unauthorized execution must not reach the posting unit of work");

        JournalEntryId reversalId = service.execute(new ExecuteApprovedReversalCommand(
                approved.approval().id(), TENANT, LEDGER, approved.version(), "execute-reversal-1"))
                .await().indefinitely();

        assertNotNull(reversalId);
        assertEquals(approved.approval().id(), unitOfWork.approvalId);
        assertEquals(approved.version(), unitOfWork.expectedApprovalVersion);
        assertEquals("checker-1", unitOfWork.verifiedApprover);
        assertEquals("execute-reversal-1", unitOfWork.idempotencyKey);
        assertEquals(original.id(), unitOfWork.original.id());
        assertEquals(original.id(), unitOfWork.reversal.getReversalOfEntryId());
        assertEquals(JournalEntry.EntryStatus.POSTED, unitOfWork.reversal.getStatus());
        assertEquals(1, unitOfWork.events.size());
        assertEquals("JournalEntryReversed", unitOfWork.events.get(0).eventType());
        assertTrue(unitOfWork.events.get(0).payload().contains(reversalId.value().toString()));
    }

    @Test
    void requestFailsBeforeJournalReadWhenAuthorizationIsDenied() {
        JournalEntry original = postedOriginal();
        InMemoryJournalEntries journals = new InMemoryJournalEntries(original);
        ReversalAuthorizationPort denied = (action, tenant, ledger, journalId) ->
                Uni.createFrom().failure(new SecurityException("denied"));
        ReversalApprovalApplicationService service = new ReversalApprovalApplicationService(
                journals, new InMemoryApprovals(), new CapturingUnitOfWork(), denied,
                (tenant, ledger, entry, date, requester) -> Uni.createFrom().failure(
                        new AssertionError("policy must not be consulted after authorization denial")),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThrows(RuntimeException.class, () -> service.request(new RequestReversalApprovalCommand(
                original.id(), TENANT, LEDGER, ACCOUNTING_DATE, "denied-request",
                "Unauthorized correction")).await().indefinitely());
        assertEquals(0, journals.reads);
    }

    private static JournalEntry postedOriginal() {
        JournalEntry entry = new JournalEntry(JournalEntryId.generate(), TENANT, LEDGER,
                "JE-APPROVAL-1", NOW.minusSeconds(3600), "Original posting");
        AccountId debit = AccountId.generate();
        AccountId credit = AccountId.generate();
        Money amount = Money.of(125L, Currency.of("IDR"));
        entry.addLine(debit, amount, Money.zero(Currency.IDR()), "Debit");
        entry.addLine(credit, Money.zero(Currency.IDR()), amount, "Credit");
        entry.post("integration-system");
        return entry;
    }

    private static final class InMemoryJournalEntries implements JournalEntryRepository {
        private final JournalEntry original;
        private int reads;

        private InMemoryJournalEntries(JournalEntry original) {
            this.original = original;
        }

        @Override
        public Uni<Optional<JournalEntry>> findById(TenantRef tenantId, LedgerId ledgerId, JournalEntryId id) {
            reads++;
            if (!TENANT.equals(tenantId) || !LEDGER.equals(ledgerId) || !original.id().equals(id)) {
                return Uni.createFrom().item(Optional.empty());
            }
            return Uni.createFrom().item(Optional.of(original));
        }

        @Override
        public Uni<List<JournalEntry>> findAll(TenantRef tenantId, LedgerId ledgerId) {
            return Uni.createFrom().item(List.of());
        }

        @Override
        public Uni<Void> save(JournalEntry entry) {
            return Uni.createFrom().voidItem();
        }
    }

    private static final class InMemoryApprovals implements ReversalApprovalRepository {
        private final Map<ReversalApprovalId, ReversalApprovalRecord> records = new HashMap<>();
        private final Map<String, ReversalApprovalId> keys = new HashMap<>();
        private final Map<String, String> fingerprints = new HashMap<>();

        @Override
        public Uni<ReversalApprovalRecord> create(ReversalApproval approval, String requestKey,
                                                  String requestFingerprint) {
            String key = approval.tenantId().value() + "|" + approval.ledgerId().value() + "|" + requestKey;
            ReversalApprovalId existingId = keys.get(key);
            if (existingId != null) {
                if (!requestFingerprint.equals(fingerprints.get(key))) {
                    return Uni.createFrom().failure(new IllegalStateException("request fingerprint conflict"));
                }
                return Uni.createFrom().item(records.get(existingId));
            }
            ReversalApprovalRecord created = new ReversalApprovalRecord(approval, 0);
            keys.put(key, approval.id());
            fingerprints.put(key, requestFingerprint);
            records.put(approval.id(), created);
            return Uni.createFrom().item(created);
        }

        @Override
        public Uni<Optional<ReversalApprovalRecord>> findById(
                TenantRef tenantId, LedgerId ledgerId, ReversalApprovalId approvalId) {
            ReversalApprovalRecord record = records.get(approvalId);
            if (record == null || !record.approval().tenantId().equals(tenantId)
                    || !record.approval().ledgerId().equals(ledgerId)) {
                return Uni.createFrom().item(Optional.empty());
            }
            return Uni.createFrom().item(Optional.of(record));
        }

        @Override
        public Uni<ReversalApprovalRecord> update(ReversalApproval approval, long expectedVersion,
                                                  String actorPrincipalId, String details) {
            ReversalApprovalRecord current = records.get(approval.id());
            if (current == null || current.version() != expectedVersion) {
                return Uni.createFrom().failure(new IllegalStateException("stale approval version"));
            }
            ReversalApprovalRecord updated = new ReversalApprovalRecord(approval, expectedVersion + 1);
            records.put(approval.id(), updated);
            return Uni.createFrom().item(updated);
        }
    }

    private static final class CapturingUnitOfWork implements JournalPostingUnitOfWork {
        private ReversalApprovalId approvalId;
        private long expectedApprovalVersion;
        private String verifiedApprover;
        private String idempotencyKey;
        private JournalEntry original;
        private JournalEntry reversal;
        private List<OutboxEvent> events = List.of();

        @Override
        public Uni<JournalEntryId> commit(JournalEntry postedEntry, List<OutboxEvent> outboxEvents,
                                          String sourceType, String sourceId) {
            return Uni.createFrom().item(postedEntry.id());
        }

        @Override
        public Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry reversalEntry,
                List<OutboxEvent> outboxEvents, ReversalApprovalId approvalId, long expectedApprovalVersion,
                String verifiedApproverPrincipalId, String idempotencyKey, String requestFingerprint) {
            this.original = originalSnapshot;
            this.reversal = reversalEntry;
            this.events = outboxEvents;
            this.approvalId = approvalId;
            this.expectedApprovalVersion = expectedApprovalVersion;
            this.verifiedApprover = verifiedApproverPrincipalId;
            this.idempotencyKey = idempotencyKey;
            return Uni.createFrom().item(reversalEntry.id());
        }
    }
}
