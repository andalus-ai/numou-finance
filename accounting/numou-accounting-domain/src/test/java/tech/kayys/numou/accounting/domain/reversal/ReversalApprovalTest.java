package tech.kayys.numou.accounting.domain.reversal;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class ReversalApprovalTest {
    private static final Instant REQUESTED = Instant.parse("2026-12-21T00:00:00Z");
    private static final Instant EXPIRES = REQUESTED.plusSeconds(3600);

    private ReversalApproval request() {
        return ReversalApproval.request(
                ReversalApprovalId.generate(), TenantRef.of("tenant-a"), LedgerId.of("ledger-a"),
                JournalEntryId.generate(), "original-sha256-fingerprint",
                LocalDate.of(2026, 12, 21), "Correct duplicate supplier invoice",
                "principal:maker-1", "reversal-policy-v1", REQUESTED, EXPIRES);
    }

    @Test
    void requesterCannotApproveOwnReversal() {
        ReversalApproval approval = request();
        assertThrows(IllegalArgumentException.class,
                () -> approval.approve("principal:maker-1", REQUESTED.plusSeconds(60)));
        assertEquals(ReversalApproval.State.REQUESTED, approval.state());
    }

    @Test
    void approvalIsBoundToOriginalFingerprintAndConsumedOnce() {
        ReversalApproval approval = request();
        approval.approve("principal:checker-1", REQUESTED.plusSeconds(60));
        JournalEntryId reversalId = JournalEntryId.generate();

        assertThrows(IllegalStateException.class,
                () -> approval.consume(reversalId, "different-fingerprint", REQUESTED.plusSeconds(120)));
        assertEquals(ReversalApproval.State.APPROVED, approval.state());

        approval.consume(reversalId, "original-sha256-fingerprint", REQUESTED.plusSeconds(120));
        assertEquals(ReversalApproval.State.CONSUMED, approval.state());
        assertEquals(reversalId, approval.consumedByReversalId());
        assertThrows(IllegalStateException.class,
                () -> approval.consume(JournalEntryId.generate(),
                        "original-sha256-fingerprint", REQUESTED.plusSeconds(180)));
    }

    @Test
    void expiredApprovalCannotBeApprovedOrConsumed() {
        ReversalApproval pending = request();
        assertThrows(IllegalStateException.class, () -> pending.approve("principal:checker", EXPIRES));
        pending.expire(EXPIRES);
        assertEquals(ReversalApproval.State.EXPIRED, pending.state());

        ReversalApproval approved = request();
        approved.approve("principal:checker", REQUESTED.plusSeconds(60));
        approved.expire(EXPIRES);
        assertEquals(ReversalApproval.State.EXPIRED, approved.state());
        assertThrows(IllegalStateException.class,
                () -> approved.consume(JournalEntryId.generate(),
                        "original-sha256-fingerprint", EXPIRES));
    }

    @Test
    void onlyRequesterCanCancelPendingApproval() {
        ReversalApproval approval = request();
        assertThrows(IllegalArgumentException.class,
                () -> approval.cancel("principal:other", REQUESTED.plusSeconds(60)));
        approval.cancel("principal:maker-1", REQUESTED.plusSeconds(60));
        assertEquals(ReversalApproval.State.CANCELLED, approval.state());
    }

    @Test
    void rejectedApprovalIsTerminalAndRequiresNewRequest() {
        ReversalApproval approval = request();
        approval.reject("principal:checker-1", "Insufficient supporting evidence", REQUESTED.plusSeconds(60));
        assertEquals(ReversalApproval.State.REJECTED, approval.state());
        assertThrows(IllegalStateException.class,
                () -> approval.approve("principal:checker-2", REQUESTED.plusSeconds(120)));
    }

    @Test
    void expiryPreservesPriorApprovalDecisionTimestamp() {
        ReversalApproval approval = request();
        Instant approvedAt = REQUESTED.plusSeconds(60);
        approval.approve("principal:checker", approvedAt);
        approval.expire(EXPIRES);
        assertEquals(ReversalApproval.State.EXPIRED, approval.state());
        assertEquals(approvedAt, approval.decidedAt());
        assertEquals(EXPIRES, approval.expiredAt());
    }

    @Test
    void reconstitutionRejectsInconsistentLifecycleState() {
        assertThrows(IllegalArgumentException.class, () -> ReversalApproval.reconstitute(
                ReversalApprovalId.generate(), TenantRef.of("tenant-a"), LedgerId.of("ledger-a"),
                JournalEntryId.generate(), "fingerprint", LocalDate.of(2026, 12, 21),
                "reason", "principal:maker", "policy-v1", REQUESTED, EXPIRES,
                ReversalApproval.State.APPROVED, null, null, null, null, null, null));
    }

    @Test
    void requestRequiresPositiveExpiryWindow() {
        assertThrows(IllegalArgumentException.class, () -> ReversalApproval.request(
                ReversalApprovalId.generate(), TenantRef.of("tenant-a"), LedgerId.of("ledger-a"),
                JournalEntryId.generate(), "fingerprint", LocalDate.of(2026, 12, 21),
                "reason", "principal:maker", "policy-v1", REQUESTED, REQUESTED));
    }
}
