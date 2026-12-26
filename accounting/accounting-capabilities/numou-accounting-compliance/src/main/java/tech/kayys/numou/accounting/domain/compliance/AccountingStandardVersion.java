package tech.kayys.numou.accounting.domain.compliance;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Immutable metadata for one published standard release.
 *
 * Effective dates refer to the beginning of an annual reporting period.
 * This type stores metadata only; it does not reproduce or interpret the
 * authoritative text of an accounting standard.
 */
public record AccountingStandardVersion(
        String standardId,
        String identifier,
        String versionId,
        ReportingFramework framework,
        String title,
        LocalDate publishedOn,
        LocalDate effectiveFrom,
        LocalDate effectiveUntilExclusive,
        LocalDate earlyAdoptionFrom,
        ReleaseStatus status
) {
    public AccountingStandardVersion {
        standardId = requireText(standardId, "standardId");
        identifier = requireText(identifier, "identifier");
        versionId = requireText(versionId, "versionId");
        Objects.requireNonNull(framework, "framework cannot be null");
        title = requireText(title, "title");
        Objects.requireNonNull(publishedOn, "publishedOn cannot be null");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom cannot be null");
        Objects.requireNonNull(status, "status cannot be null");
        if (effectiveUntilExclusive != null && !effectiveUntilExclusive.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("effectiveUntilExclusive must be after effectiveFrom");
        }
        if (earlyAdoptionFrom != null && earlyAdoptionFrom.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("earlyAdoptionFrom cannot be after effectiveFrom");
        }
        if (status == ReleaseStatus.DRAFT) {
            throw new IllegalArgumentException("Draft releases cannot enter a production registry");
        }
        if (status == ReleaseStatus.SUPERSEDED && effectiveUntilExclusive == null) {
            throw new IllegalArgumentException("Superseded releases require an exclusive effective end date");
        }
    }

    public boolean appliesTo(LocalDate reportingPeriodStart, boolean earlyAdoption) {
        Objects.requireNonNull(reportingPeriodStart, "reportingPeriodStart cannot be null");
        if (status == ReleaseStatus.WITHDRAWN) {
            return false;
        }
        boolean withinEnd = effectiveUntilExclusive == null
                || reportingPeriodStart.isBefore(effectiveUntilExclusive);
        boolean effective = !reportingPeriodStart.isBefore(effectiveFrom);
        boolean early = earlyAdoption
                && earlyAdoptionFrom != null
                && !reportingPeriodStart.isBefore(earlyAdoptionFrom);
        return withinEnd && (effective || early);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " cannot be blank");
        }
        return value.trim();
    }

    public enum ReleaseStatus {
        ISSUED,
        EFFECTIVE,
        SUPERSEDED,
        WITHDRAWN,
        DRAFT
    }
}
