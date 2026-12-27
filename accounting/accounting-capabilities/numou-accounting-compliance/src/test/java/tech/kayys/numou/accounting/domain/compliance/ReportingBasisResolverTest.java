package tech.kayys.numou.accounting.domain.compliance;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ReportingBasisResolverTest {
    private static final LocalDate START_2020 = LocalDate.of(2020, 1, 1);
    private static final LocalDate START_2025 = LocalDate.of(2025, 1, 1);
    private static final LocalDate START_2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate START_2027 = LocalDate.of(2027, 1, 1);

    @Test
    void resolvesLegacyAndNewPresentationRegimesByPeriodStart() {
        var psaK201 = standard("psak-201", "PSAK 201", "201-effective", START_2020,
                START_2027, null, AccountingStandardVersion.ReleaseStatus.SUPERSEDED);
        var psaK118 = standard("psak-118", "PSAK 118", "118-effective", START_2027,
                null, null, AccountingStandardVersion.ReleaseStatus.ISSUED);

        var resolver = new ReportingBasisResolver(List.of(psaK201, psaK118));

        var legacy = resolver.resolve(request(START_2026, false));
        var current = resolver.resolve(request(START_2027, false));

        assertEquals(List.of("psak-201"), legacy.standards().stream()
                .map(AccountingStandardVersion::standardId).toList());
        assertEquals(List.of("psak-118"), current.standards().stream()
                .map(AccountingStandardVersion::standardId).toList());
    }

    @Test
    void earlyAdoptionIsOptInAndRequiresPermittedDate() {
        var psaK118 = standard("psak-118", "PSAK 118", "118-effective", START_2027,
                null, LocalDate.of(2026, 1, 1), AccountingStandardVersion.ReleaseStatus.ISSUED);
        var resolver = new ReportingBasisResolver(List.of(psaK118));

        assertTrue(resolver.resolve(request(START_2026, false)).standards().isEmpty());
        assertEquals(1, resolver.resolve(request(START_2026, true)).standards().size());
    }

    @Test
    void rejectsFrameworkNotVerifiedAsEligible() {
        assertThrows(IllegalArgumentException.class, () -> new ReportingBasisRequest(
                "entity-1", ReportingFramework.SAK_EMKM, START_2026, LocalDate.of(2026, 12, 31),
                Set.of(ReportingFramework.SAK_INDONESIA), false));
    }

    @Test
    void rejectsOverlappingVersionsForSameStandard() {
        var first = standard("psak-109", "PSAK 109", "v1", START_2020,
                null, null, AccountingStandardVersion.ReleaseStatus.EFFECTIVE);
        var second = standard("psak-109", "PSAK 109", "v2", START_2025,
                null, null, AccountingStandardVersion.ReleaseStatus.ISSUED);
        var resolver = new ReportingBasisResolver(List.of(first, second));

        assertThrows(IllegalStateException.class, () -> resolver.resolve(request(START_2026, false)));
    }

    @Test
    void rejectsDuplicateVersionIdentifiersAtRegistryConstruction() {
        var first = standard("psak-109", "PSAK 109", "same-version", START_2020,
                null, null, AccountingStandardVersion.ReleaseStatus.EFFECTIVE);
        var second = standard("psak-115", "PSAK 115", "same-version", START_2020,
                null, null, AccountingStandardVersion.ReleaseStatus.EFFECTIVE);

        assertThrows(IllegalArgumentException.class, () -> new ReportingBasisResolver(List.of(first, second)));
    }

    @Test
    void legacyAliasDoesNotApplyBeforeItsEffectiveDate() {
        var aliases = new StandardIdentifierAliasIndex(List.of(new StandardIdentifierAlias(
                "PSAK 1", "PSAK 201", StandardIdentifierAlias.Relationship.RENUMBERED,
                LocalDate.of(2024, 1, 1))));

        assertEquals("PSAK 1", aliases.canonicalize("PSAK 1", LocalDate.of(2023, 12, 31)));
        assertEquals("PSAK 201", aliases.canonicalize("psak 1", LocalDate.of(2024, 1, 1)));
        assertEquals("PSAK 201", aliases.canonicalize("PSAK 201", START_2026));
    }

    private static ReportingBasisRequest request(LocalDate start, boolean earlyAdoption) {
        return new ReportingBasisRequest("entity-1", ReportingFramework.SAK_INDONESIA,
                start, start.plusMonths(11).plusDays(30),
                Set.of(ReportingFramework.SAK_INDONESIA), earlyAdoption);
    }

    private static AccountingStandardVersion standard(
            String id, String identifier, String version, LocalDate effectiveFrom,
            LocalDate effectiveUntil, LocalDate earlyAdoptionFrom,
            AccountingStandardVersion.ReleaseStatus status) {
        return new AccountingStandardVersion(id, identifier, version, ReportingFramework.SAK_INDONESIA,
                identifier + " presentation", LocalDate.of(2025, 1, 1), effectiveFrom,
                effectiveUntil, earlyAdoptionFrom, status);
    }
}
