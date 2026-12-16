package tech.kayys.numou.accounting.domain.ap;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class PayableObligationTest {
    private static final Instant NOW = Instant.parse("2026-12-16T09:00:00Z");

    private PayableObligation newObligation() {
        return new PayableObligation(
                PayableObligationId.of("pay-1"),
                new PayableScope("tenant-a", "company-a", "ledger-a", "period-a"),
                new PayeeReference("party", "party-42"),
                new PayableSourceReference("affiliate", "commission", "commission-9", 3, "evt-9"),
                "Approved affiliate commission", new BigDecimal("125000.00"), "idr",
                NOW.plusSeconds(86400), "tenant-a:affiliate:evt-9", NOW);
    }

    @Test
    void starts_pending_and_approves_to_open() {
        var payable = newObligation();
        assertEquals(PayableObligationStatus.PENDING_APPROVAL, payable.status());
        payable.approve("finance-user", NOW.plusSeconds(1));
        assertEquals(PayableObligationStatus.OPEN, payable.status());
        assertEquals("finance-user", payable.approvedBy());
    }

    @Test
    void prevents_approval_twice() {
        var payable = newObligation();
        payable.approve("finance-user", NOW);
        assertThrows(IllegalStateException.class, () -> payable.approve("finance-user", NOW));
    }

    @Test
    void records_adjustments_immutably_and_calculates_current_amount() {
        var payable = newObligation();
        payable.adjust(new PayableAdjustment("adj-1", new BigDecimal("-5000"), "IDR",
                "Source correction", "finance-user", NOW));
        assertEquals(new BigDecimal("120000.00"), payable.currentAmount());
        assertEquals(1, payable.adjustments().size());
        assertThrows(IllegalArgumentException.class, () -> payable.adjust(
                new PayableAdjustment("adj-1", new BigDecimal("1000"), "IDR",
                        "Duplicate", "finance-user", NOW)));
    }

    @Test
    void rejects_cross_currency_and_negative_total_adjustments() {
        var payable = newObligation();
        assertThrows(IllegalArgumentException.class, () -> payable.adjust(
                new PayableAdjustment("adj-fx", new BigDecimal("1"), "USD", "FX", "u1", NOW)));
        assertThrows(IllegalArgumentException.class, () -> payable.adjust(
                new PayableAdjustment("adj-too-large", new BigDecimal("-130000"), "IDR", "bad", "u1", NOW)));
    }

    @Test
    void hold_and_dispute_are_explicit_lifecycle_states() {
        var payable = newObligation();
        payable.approve("finance-user", NOW);
        payable.placeHold("Bank detail verification");
        assertEquals(PayableObligationStatus.ON_HOLD, payable.status());
        payable.releaseHold();
        assertEquals(PayableObligationStatus.OPEN, payable.status());
        payable.openDispute("Source evidence challenged");
        assertEquals(PayableObligationStatus.DISPUTED, payable.status());
        payable.resolveDispute(true);
        assertEquals(PayableObligationStatus.OPEN, payable.status());
    }

    @Test
    void voids_only_pending_or_open_obligations() {
        var payable = newObligation();
        payable.voidObligation("Source cancelled");
        assertEquals(PayableObligationStatus.VOIDED, payable.status());
        assertEquals("Source cancelled", payable.voidReason());
        assertThrows(IllegalStateException.class, () -> payable.approve("u1", NOW));
    }

    @Test
    void validates_source_revision_and_positive_amount() {
        assertThrows(IllegalArgumentException.class, () -> new PayableSourceReference(
                "affiliate", "commission", "c-1", -1, "evt-1"));
        assertThrows(IllegalArgumentException.class, () -> new PayableObligation(
                PayableObligationId.generate(),
                new PayableScope("t", "c", "l", "p"),
                new PayeeReference("party", "p1"),
                new PayableSourceReference("x", "y", "z", 1, "evt"),
                "description", BigDecimal.ZERO, "IDR", NOW, "key", NOW));
        assertThrows(IllegalArgumentException.class, () -> new PayableObligation(
                PayableObligationId.generate(), new PayableScope("t", "c", "l", "p"),
                new PayeeReference("party", "p1"), new PayableSourceReference("x", "y", "z", 1, "evt"),
                "description", BigDecimal.ONE, "NOT-A-CURRENCY", NOW, "key-2", NOW));
    }
}
