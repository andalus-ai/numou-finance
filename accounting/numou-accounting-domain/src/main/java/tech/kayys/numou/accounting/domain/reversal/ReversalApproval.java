package tech.kayys.numou.accounting.domain.reversal;

import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Finance-owned, immutable-in-meaning maker-checker request for one full journal reversal.
 *
 * <p>This aggregate records approval evidence; it does not authenticate principals or
 * authorize access. Those decisions must be supplied by the Security adapter before
 * invoking the transition methods.</p>
 */
public final class ReversalApproval {
    public enum State {
        REQUESTED, APPROVED, REJECTED, CANCELLED, EXPIRED, CONSUMED
    }

    private final ReversalApprovalId id;
    private final TenantRef tenantId;
    private final LedgerId ledgerId;
    private final JournalEntryId originalJournalId;
    private final String originalJournalFingerprint;
    private final LocalDate accountingDate;
    private final String reason;
    private final String requesterPrincipalId;
    private final String policyVersion;
    private final Instant requestedAt;
    private final Instant expiresAt;

    private State state;
    private String approverPrincipalId;
    private String decisionReason;
    private Instant decidedAt;
    private Instant expiredAt;
    private JournalEntryId consumedByReversalId;
    private Instant consumedAt;

    private ReversalApproval(
            ReversalApprovalId id, TenantRef tenantId, LedgerId ledgerId,
            JournalEntryId originalJournalId, String originalJournalFingerprint,
            LocalDate accountingDate, String reason, String requesterPrincipalId,
            String policyVersion, Instant requestedAt, Instant expiresAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.ledgerId = Objects.requireNonNull(ledgerId, "ledgerId");
        this.originalJournalId = Objects.requireNonNull(originalJournalId, "originalJournalId");
        this.originalJournalFingerprint = requireText(originalJournalFingerprint, "originalJournalFingerprint", 128);
        this.accountingDate = Objects.requireNonNull(accountingDate, "accountingDate");
        this.reason = requireText(reason, "reason", 400);
        this.requesterPrincipalId = requireText(requesterPrincipalId, "requesterPrincipalId", 256);
        this.policyVersion = requireText(policyVersion, "policyVersion", 128);
        this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(requestedAt)) {
            throw new IllegalArgumentException("expiresAt must be after requestedAt");
        }
        this.state = State.REQUESTED;
    }

    /** Restores durable state without replaying lifecycle transitions. */
    public static ReversalApproval reconstitute(
            ReversalApprovalId id, TenantRef tenantId, LedgerId ledgerId,
            JournalEntryId originalJournalId, String originalJournalFingerprint,
            LocalDate accountingDate, String reason, String requesterPrincipalId,
            String policyVersion, Instant requestedAt, Instant expiresAt, State state,
            String approverPrincipalId, String decisionReason, Instant decidedAt,
            Instant expiredAt, JournalEntryId consumedByReversalId, Instant consumedAt) {
        ReversalApproval approval = new ReversalApproval(id, tenantId, ledgerId, originalJournalId,
                originalJournalFingerprint, accountingDate, reason, requesterPrincipalId,
                policyVersion, requestedAt, expiresAt);
        approval.state = Objects.requireNonNull(state, "state");
        approval.approverPrincipalId = approverPrincipalId;
        approval.decisionReason = decisionReason;
        approval.decidedAt = decidedAt;
        approval.expiredAt = expiredAt;
        approval.consumedByReversalId = consumedByReversalId;
        approval.consumedAt = consumedAt;
        approval.validatePersistedState();
        return approval;
    }

    private void validatePersistedState() {
        switch (state) {
            case REQUESTED -> requirePersisted(decidedAt == null && expiredAt == null
                    && approverPrincipalId == null && consumedByReversalId == null && consumedAt == null,
                    "REQUESTED state contains decision or consumption data");
            case APPROVED -> requirePersisted(approverPrincipalId != null && decidedAt != null
                    && expiredAt == null && consumedByReversalId == null && consumedAt == null,
                    "APPROVED state is missing decision data or contains consumption data");
            case REJECTED -> requirePersisted(approverPrincipalId != null && decidedAt != null
                    && decisionReason != null && expiredAt == null
                    && consumedByReversalId == null && consumedAt == null,
                    "REJECTED state is missing decision data");
            case CANCELLED -> requirePersisted(decidedAt != null && expiredAt == null
                    && approverPrincipalId == null && consumedByReversalId == null && consumedAt == null,
                    "CANCELLED state contains invalid decision or consumption data");
            case EXPIRED -> requirePersisted(expiredAt != null && consumedByReversalId == null
                    && consumedAt == null,
                    "EXPIRED state is missing expiry data or contains consumption data");
            case CONSUMED -> requirePersisted(approverPrincipalId != null && decidedAt != null
                    && consumedByReversalId != null && consumedAt != null && expiredAt == null,
                    "CONSUMED state is missing approval or consumption data");
        }
    }

    private static void requirePersisted(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    public static ReversalApproval request(
            ReversalApprovalId id, TenantRef tenantId, LedgerId ledgerId,
            JournalEntryId originalJournalId, String originalJournalFingerprint,
            LocalDate accountingDate, String reason, String requesterPrincipalId,
            String policyVersion, Instant requestedAt, Instant expiresAt) {
        return new ReversalApproval(id, tenantId, ledgerId, originalJournalId,
                originalJournalFingerprint, accountingDate, reason, requesterPrincipalId,
                policyVersion, requestedAt, expiresAt);
    }

    public void approve(String approverPrincipalId, Instant decidedAt) {
        requirePending(decidedAt);
        String approver = requireText(approverPrincipalId, "approverPrincipalId", 256);
        if (requesterPrincipalId.equals(approver)) {
            throw new IllegalArgumentException("Requester cannot approve their own reversal");
        }
        this.approverPrincipalId = approver;
        this.decidedAt = Objects.requireNonNull(decidedAt, "decidedAt");
        this.state = State.APPROVED;
    }

    public void reject(String approverPrincipalId, String decisionReason, Instant decidedAt) {
        requirePending(decidedAt);
        String approver = requireText(approverPrincipalId, "approverPrincipalId", 256);
        if (requesterPrincipalId.equals(approver)) {
            throw new IllegalArgumentException("Requester cannot reject their own reversal");
        }
        this.approverPrincipalId = approver;
        this.decisionReason = requireText(decisionReason, "decisionReason", 400);
        this.decidedAt = Objects.requireNonNull(decidedAt, "decidedAt");
        this.state = State.REJECTED;
    }

    public void cancel(String actorPrincipalId, Instant cancelledAt) {
        requireState(State.REQUESTED);
        if (!requesterPrincipalId.equals(requireText(actorPrincipalId, "actorPrincipalId", 256))) {
            throw new IllegalArgumentException("Only the requester can cancel a pending reversal");
        }
        requireBeforeExpiry(cancelledAt);
        this.decidedAt = Objects.requireNonNull(cancelledAt, "cancelledAt");
        this.state = State.CANCELLED;
    }

    public void expire(Instant now) {
        Objects.requireNonNull(now, "now");
        if (state != State.REQUESTED && state != State.APPROVED) {
            throw new IllegalStateException("Only requested or approved reversals can expire");
        }
        if (now.isBefore(expiresAt)) {
            throw new IllegalStateException("Reversal approval has not expired");
        }
        this.state = State.EXPIRED;
        this.expiredAt = now;
    }

    /**
     * Consumes approval only after the caller has revalidated Security authorization,
     * original-journal scope and fingerprint inside the financial transaction.
     */
    public void consume(
            JournalEntryId reversalId, String currentOriginalFingerprint, Instant consumedAt) {
        requireState(State.APPROVED);
        Instant at = Objects.requireNonNull(consumedAt, "consumedAt");
        requireBeforeExpiry(at);
        if (!originalJournalFingerprint.equals(requireText(
                currentOriginalFingerprint, "currentOriginalFingerprint", 128))) {
            throw new IllegalStateException("Original journal no longer matches the approved fingerprint");
        }
        this.consumedByReversalId = Objects.requireNonNull(reversalId, "reversalId");
        this.consumedAt = at;
        this.state = State.CONSUMED;
    }

    private void requirePending(Instant at) {
        requireState(State.REQUESTED);
        requireBeforeExpiry(at);
    }

    private void requireBeforeExpiry(Instant at) {
        Objects.requireNonNull(at, "timestamp");
        if (!at.isBefore(expiresAt)) {
            throw new IllegalStateException("Reversal approval has expired");
        }
    }

    private void requireState(State expected) {
        if (state != expected) {
            throw new IllegalStateException("Expected reversal approval state " + expected + " but was " + state);
        }
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(field + " must contain 1.." + maxLength + " characters");
        }
        return value;
    }

    public ReversalApprovalId id() { return id; }
    public TenantRef tenantId() { return tenantId; }
    public LedgerId ledgerId() { return ledgerId; }
    public JournalEntryId originalJournalId() { return originalJournalId; }
    public String originalJournalFingerprint() { return originalJournalFingerprint; }
    public LocalDate accountingDate() { return accountingDate; }
    public String reason() { return reason; }
    public String requesterPrincipalId() { return requesterPrincipalId; }
    public String policyVersion() { return policyVersion; }
    public Instant requestedAt() { return requestedAt; }
    public Instant expiresAt() { return expiresAt; }
    public State state() { return state; }
    public String approverPrincipalId() { return approverPrincipalId; }
    public String decisionReason() { return decisionReason; }
    public Instant decidedAt() { return decidedAt; }
    public Instant expiredAt() { return expiredAt; }
    public JournalEntryId consumedByReversalId() { return consumedByReversalId; }
    public Instant consumedAt() { return consumedAt; }
}
