package tech.kayys.numou.accounting.domain.compliance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic, side-effect-free resolver for a curated standards catalogue.
 * The catalogue must be curated from authoritative publications; this class
 * does not infer eligibility or interpret standard text.
 */
public final class ReportingBasisResolver {
    private final List<AccountingStandardVersion> catalogue;

    public ReportingBasisResolver(List<AccountingStandardVersion> catalogue) {
        this.catalogue = List.copyOf(Objects.requireNonNull(catalogue, "catalogue cannot be null"));
        Set<String> versionIds = new HashSet<>();
        for (AccountingStandardVersion version : this.catalogue) {
            if (!versionIds.add(version.versionId())) {
                throw new IllegalArgumentException("Duplicate standard version ID: " + version.versionId());
            }
        }
    }

    public ResolvedReportingBasis resolve(ReportingBasisRequest request) {
        Objects.requireNonNull(request, "request cannot be null");
        List<AccountingStandardVersion> selected = new ArrayList<>();
        for (AccountingStandardVersion candidate : catalogue) {
            if (candidate.framework() == request.framework()
                    && candidate.appliesTo(request.periodStart(), request.earlyAdoption())) {
                selected.add(candidate);
            }
        }
        selected.sort(Comparator.comparing(AccountingStandardVersion::standardId)
                .thenComparing(AccountingStandardVersion::versionId));

        Set<String> selectedStandardIds = new HashSet<>();
        for (AccountingStandardVersion version : selected) {
            if (!selectedStandardIds.add(version.standardId())) {
                throw new IllegalStateException(
                        "Overlapping applicable releases for standard " + version.standardId()
                                + " in framework " + request.framework()
                                + " at " + request.periodStart());
            }
        }

        return new ResolvedReportingBasis(
                request.entityId(),
                request.framework(),
                request.periodStart(),
                request.periodEnd(),
                request.earlyAdoption(),
                selected
        );
    }
}
