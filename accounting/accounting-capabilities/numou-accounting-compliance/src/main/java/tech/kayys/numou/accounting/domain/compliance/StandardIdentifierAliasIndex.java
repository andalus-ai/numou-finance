package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable lookup index for legacy/current standard identifiers. */
public final class StandardIdentifierAliasIndex {
    private final Map<String, StandardIdentifierAlias> aliases;

    public StandardIdentifierAliasIndex(List<StandardIdentifierAlias> aliases) {
        Objects.requireNonNull(aliases, "aliases cannot be null");
        Map<String, StandardIdentifierAlias> index = new HashMap<>();
        for (StandardIdentifierAlias alias : aliases) {
            String key = normalize(alias.alias());
            StandardIdentifierAlias previous = index.putIfAbsent(key, alias);
            if (previous != null && !previous.equals(alias)) {
                throw new IllegalArgumentException("Conflicting standard alias: " + alias.alias());
            }
        }
        this.aliases = Map.copyOf(index);
    }

    /** Returns the canonical identifier only when the alias is effective on the lookup date. */
    public String canonicalize(String identifier, LocalDate asOf) {
        if (identifier == null || identifier.isBlank()) {
            throw new IllegalArgumentException("identifier cannot be blank");
        }
        Objects.requireNonNull(asOf, "asOf cannot be null");
        StandardIdentifierAlias alias = aliases.get(normalize(identifier));
        if (alias == null || asOf.isBefore(alias.effectiveOn())) {
            return identifier.trim();
        }
        return alias.canonicalIdentifier();
    }

    private static String normalize(String value) {
        return value.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
