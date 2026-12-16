package tech.kayys.numou.accounting.domain.ap;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Source-neutral AP open item. Source capabilities supply business facts;
 * Finance owns approval and the payable lifecycle.
 *
 * Amount and ISO currency code are stored in the same representation already
 * used by this module's vendor-invoice domain. Adapters must map to the shared
 * Foundation Money contract at integration boundaries; this aggregate does
 * not introduce another Money value object.
 */
public final class PayableObligation {
    private final PayableObligationId id;
    private final VendorInvoiceScope scope;
    private final PayeeReference payee;
    private final PayableSourceReference source;
    private final String description;
    private final BigDecimal originalAmount;
    private final String currency;
    private final Instant dueAt;
    private final String idempotencyKey;
    private final Instant registeredAt;
    private final List<PayableAdjustment> adjustments = new ArrayList<>();
    private PayableObligationStatus status = PayableObligationStatus.PENDING_APPROVAL;
    private String holdReason;
    private String disputeReason;
    private String approvedBy;
    private Instant approvedAt;

    public PayableObligation(
            PayableObligationId id,
            VendorInvoiceScope scope,
            PayeeReference payee,
            PayableSourceReference source,
            String description,
            BigDecimal originalAmount,
            String currency,
            Instant dueAt,
            String idempotencyKey,
            Instant registeredAt
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.payee = Objects.requireNonNull(payee, "payee");
        this.source = Objects.requireNonNull(source, "source");
        this.description = required(description, "description");
        this.originalAmount = positive(originalAmount, "originalAmount");
        this.currency = required(currency, "currency").toUpperCase(java.util.Locale.ROOT);
        this.dueAt = Objects.requireNonNull(dueAt, "dueAt");
        this.idempotencyKey = required(idempotencyKey, "idempotencyKey");
        this.registeredAt = Objects.requireNonNull(registeredAt, "registeredAt");
    }

    public void approve(String actor, Instant at) {
        requireStatus(PayableObligationStatus.PENDING_APPROVAL);
        approvedBy = required(actor, "actor");
        approvedAt = Objects.requireNonNull(at, "at");
        status = PayableObligationStatus.OPEN;
    }

    public void placeHold(String reason) {
        if (status != PayableObligationStatus.OPEN && status != PayableObligationStatus.PARTIALLY_SETTLED) {
            throw new IllegalStateException("Only open or partially settled obligations can be placed on hold");
        }
        holdReason = required(reason, "reason");
        status = PayableObligationStatus.ON_HOLD;
    }

    public void releaseHold() {
        requireStatus(PayableObligationStatus.ON_HOLD);
        holdReason = null;
        status = settledAmount().signum() > 0
                ? PayableObligationStatus.PARTIALLY_SETTLED : PayableObligationStatus.OPEN;
    }

    public void openDispute(String reason) {
        if (status != PayableObligationStatus.OPEN && status != PayableObligationStatus.PARTIALLY_SETTLED) {
            throw new IllegalStateException("Only open or partially settled obligations can be disputed");
        }
        disputeReason = required(reason, "reason");
        status = PayableObligationStatus.DISPUTED;
    }

    public void resolveDispute(boolean upholdObligation) {
        requireStatus(PayableObligationStatus.DISPUTED);
        disputeReason = null;
        status = upholdObligation
                ? (settledAmount().signum() > 0 ? PayableObligationStatus.PARTIALLY_SETTLED : PayableObligationStatus.OPEN)
                : PayableObligationStatus.VOIDED;
    }

    public void adjust(PayableAdjustment adjustment) {
        Objects.requireNonNull(adjustment, "adjustment");
        if (status != PayableObligationStatus.PENDING_APPROVAL && status != PayableObligationStatus.OPEN) {
            throw new IllegalStateException("Adjustments require a pending or open obligation");
        }
        if (!currency.equalsIgnoreCase(adjustment.currency())) {
            throw new IllegalArgumentException("Adjustment currency must match obligation currency");
        }
        if (currentAmount().add(adjustment.amount()).signum() < 0) {
            throw new IllegalArgumentException("Adjustment cannot make obligation amount negative");
        }
        if (adjustments.stream().anyMatch(a -> a.adjustmentId().equals(adjustment.adjustmentId()))) {
            throw new IllegalArgumentException("Duplicate adjustmentId: " + adjustment.adjustmentId());
        }
        adjustments.add(adjustment);
    }

    public void voidObligation(String reason) {
        if (status != PayableObligationStatus.PENDING_APPROVAL && status != PayableObligationStatus.OPEN) {
            throw new IllegalStateException("Only pending or open obligations can be voided");
        }
        required(reason, "reason");
        status = PayableObligationStatus.VOIDED;
    }

    public BigDecimal currentAmount() {
        return adjustments.stream().map(PayableAdjustment::amount)
                .reduce(originalAmount, BigDecimal::add);
    }

    /** Settlement allocation is introduced in the subsequent disbursement milestone. */
    public BigDecimal settledAmount() {
        return BigDecimal.ZERO;
    }

    public PayableObligationId id() { return id; }
    public VendorInvoiceScope scope() { return scope; }
    public PayeeReference payee() { return payee; }
    public PayableSourceReference source() { return source; }
    public String description() { return description; }
    public BigDecimal originalAmount() { return originalAmount; }
    public BigDecimal currentAmountValue() { return currentAmount(); }
    public String currency() { return currency; }
    public Instant dueAt() { return dueAt; }
    public String idempotencyKey() { return idempotencyKey; }
    public Instant registeredAt() { return registeredAt; }
    public PayableObligationStatus status() { return status; }
    public String holdReason() { return holdReason; }
    public String disputeReason() { return disputeReason; }
    public String approvedBy() { return approvedBy; }
    public Instant approvedAt() { return approvedAt; }
    public List<PayableAdjustment> adjustments() { return List.copyOf(adjustments); }

    private void requireStatus(PayableObligationStatus expected) {
        if (status != expected) throw new IllegalStateException("Expected " + expected + "; current=" + status);
    }

    private static BigDecimal positive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name);
        if (value.signum() <= 0) throw new IllegalArgumentException(name + " must be > 0");
        return value;
    }

    private static String required(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }
}
