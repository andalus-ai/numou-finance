package tech.kayys.numou.accounting.domain.ap;

import java.util.Objects;

/**
 * Immutable pointer to the business fact that created a payable.
 * All identifiers are opaque; this type has no dependency on source capabilities.
 */
public record PayableSourceReference(
        String capability,
        String sourceType,
        String sourceId,
        long sourceRevision,
        String sourceEventId
) {
    public PayableSourceReference {
        capability = required(capability, "capability");
        sourceType = required(sourceType, "sourceType");
        sourceId = required(sourceId, "sourceId");
        sourceEventId = required(sourceEventId, "sourceEventId");
        if (sourceRevision < 0) throw new IllegalArgumentException("sourceRevision must be >= 0");
    }

    private static String required(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }
}
