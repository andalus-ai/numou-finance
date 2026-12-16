package tech.kayys.numou.accounting.domain.ap;

import java.util.Objects;
import java.util.UUID;

/** Stable identity of a source-neutral payable obligation. */
public record PayableObligationId(String value) {
    public PayableObligationId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) throw new IllegalArgumentException("PayableObligationId must not be blank");
    }

    public static PayableObligationId generate() {
        return new PayableObligationId(UUID.randomUUID().toString());
    }

    public static PayableObligationId of(String value) {
        return new PayableObligationId(value);
    }
}
