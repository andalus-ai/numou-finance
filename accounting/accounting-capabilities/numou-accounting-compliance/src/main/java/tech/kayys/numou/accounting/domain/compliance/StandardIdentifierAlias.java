package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Lookup alias between legacy and current standard identifiers.
 * A renumbering alias is deliberately not a standard-version substitution.
 */
public record StandardIdentifierAlias(
        String alias,
        String canonicalIdentifier,
        Relationship relationship,
        LocalDate effectiveOn
) {
    public StandardIdentifierAlias {
        alias = requireText(alias, "alias");
        canonicalIdentifier = requireText(canonicalIdentifier, "canonicalIdentifier");
        Objects.requireNonNull(relationship, "relationship cannot be null");
        Objects.requireNonNull(effectiveOn, "effectiveOn cannot be null");
        if (alias.equalsIgnoreCase(canonicalIdentifier)) {
            throw new IllegalArgumentException("Alias and canonical identifier must differ");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        return value.trim();
    }

    public enum Relationship {
        RENUMBERED,
        REPLACED,
        RELATED
    }
}
