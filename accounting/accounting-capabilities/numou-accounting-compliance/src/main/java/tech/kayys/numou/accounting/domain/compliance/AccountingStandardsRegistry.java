package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Immutable in-memory registry facade. Persistence and publication governance
 * are deliberately left to an adapter/application layer.
 */
public final class AccountingStandardsRegistry {
    private final ReportingBasisResolver resolver;
    private final StandardIdentifierAliasIndex aliases;

    public AccountingStandardsRegistry(
            List<AccountingStandardVersion> standards,
            List<StandardIdentifierAlias> aliases) {
        this.resolver = new ReportingBasisResolver(standards);
        this.aliases = new StandardIdentifierAliasIndex(aliases);
    }

    public ResolvedReportingBasis resolve(ReportingBasisRequest request) {
        return resolver.resolve(request);
    }

    public String canonicalizeIdentifier(String identifier, LocalDate asOf) {
        Objects.requireNonNull(asOf, "asOf cannot be null");
        return aliases.canonicalize(identifier, asOf);
    }
}
