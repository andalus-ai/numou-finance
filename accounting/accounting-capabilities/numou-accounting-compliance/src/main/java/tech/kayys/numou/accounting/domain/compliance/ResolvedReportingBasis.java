package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** Immutable result snapshot; persist this exact result with an issued report. */
public record ResolvedReportingBasis(
        String entityId,
        ReportingFramework framework,
        LocalDate periodStart,
        LocalDate periodEnd,
        boolean earlyAdoption,
        List<AccountingStandardVersion> standards
) {
    public ResolvedReportingBasis {
        if (entityId == null || entityId.isBlank()) {
            throw new IllegalArgumentException("entityId cannot be blank");
        }
        Objects.requireNonNull(framework, "framework cannot be null");
        Objects.requireNonNull(periodStart, "periodStart cannot be null");
        Objects.requireNonNull(periodEnd, "periodEnd cannot be null");
        standards = List.copyOf(Objects.requireNonNull(standards, "standards cannot be null"));
    }
}
