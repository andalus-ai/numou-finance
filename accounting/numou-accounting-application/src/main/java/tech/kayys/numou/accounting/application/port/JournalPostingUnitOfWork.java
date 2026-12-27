package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.util.List;

/** Atomic journal, balance, approval, outbox and source-idempotency persistence boundary. */
public interface JournalPostingUnitOfWork {
    Uni<JournalEntryId> commit(JournalEntry postedEntry, List<OutboxEvent> outboxEvents,
                               String sourceType, String sourceId);

    /**
     * Legacy reversal contract retained for source compatibility during migration.
     * New application flows must use the approval-bound overload below.
     */
    @Deprecated(forRemoval = true)
    default Uni<JournalEntryId> reverse(JournalEntryId originalId, JournalEntry reversalEntry,
                                        List<OutboxEvent> outboxEvents, String sourceType, String sourceId) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Use the approval-bound atomic reversal contract"));
    }

    /**
     * Legacy snapshot-aware reversal contract retained for source compatibility only.
     * It does not carry maker-checker evidence and must not be used by new application flows.
     */
    @Deprecated(forRemoval = true)
    default Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry reversalEntry,
            List<OutboxEvent> outboxEvents, String idempotencyKey, String requestFingerprint) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Use the approval-bound atomic reversal contract"));
    }

    /**
     * Consumes an approved reversal request and posts the reversal in one database transaction.
     * The adapter must revalidate the original journal fingerprint and approval version/state,
     * require the verified approver principal to match the persisted approver, and atomically
     * update the approval snapshot/event, journal, balances, idempotency and outbox.
     */
    default Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry reversalEntry,
            List<OutboxEvent> outboxEvents, ReversalApprovalId approvalId, long expectedApprovalVersion,
            String verifiedApproverPrincipalId, String idempotencyKey, String requestFingerprint) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Atomic approval-backed journal reversal is not supported by this adapter"));
    }
}
