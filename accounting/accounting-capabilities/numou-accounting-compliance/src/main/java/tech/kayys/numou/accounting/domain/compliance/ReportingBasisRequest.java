package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;

/** Explicit, caller-verified context for resolving a reporting basis. */
public record ReportingBasisRequest(
        String entityId,
        ReportingFramework framework,
        LocalDate periodStart,
        LocalDate periodEnd,
        Set<ReportingFramework> eligibleFrameworks,
        boolean earlyAdoption
) {
    public ReportingBasisRequest {
        if (entityId == null || entityId.isBlank()) {
            throw new IllegalArgumentException("entityId cannot be blank");
        }
        entityId = entityId.trim();
        Objects.requireNonNull(framework, "framework cannot be null");
        Objects.requireNonNull(periodStart, "periodStart cannot be null");
        Objects.requireNonNull(periodEnd, "periodEnd cannot be null");
        if (periodEnd.isBefore(periodStart)) {
            throw new IllegalArgumentException("periodEnd cannot be before periodStart");
        }
        eligibleFrameworks = Set.copyOf(Objects.requireNonNull(
                eligibleFrameworks, "eligibleFrameworks cannot be null"));
        if (!eligibleFrameworks.contains(framework)) {
            throw new IllegalArgumentException("Entity is not verified as eligible for " + framework);
        }
    }
}
