package tech.kayys.numou.accounting.domain.ap;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/** Immutable, auditable adjustment; positive increases and negative decreases the obligation. */
public record PayableAdjustment(
        String adjustmentId,
        BigDecimal amount,
        String currency,
        String reason,
        String actor,
        Instant occurredAt
) {
    public PayableAdjustment {
        adjustmentId = required(adjustmentId, "adjustmentId");
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() == 0) throw new IllegalArgumentException("adjustment amount must not be zero");
        currency = required(currency, "currency");
        reason = required(reason, "reason");
        actor = required(actor, "actor");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }

    private static String required(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }
}
