package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for the versioned accounting-standards catalogue.
 * Standard metadata is global; reporting snapshots are explicitly scoped.
 */
public interface AccountingStandardsRepository {
    Uni<Void> registerRelease(StandardReleaseRecord release);
    Uni<List<StandardReleaseRecord>> findReleases(String framework, LocalDate periodStart, boolean allowEarlyAdoption);
    Uni<Void> appendReleaseEvent(String versionId, long sequence, String eventType,
            String actorPrincipalId, String reason);
    Uni<Void> saveReportingBasisSnapshot(ReportingBasisSnapshotRecord snapshot);
    Uni<Optional<ReportingBasisSnapshotRecord>> findReportingBasisSnapshot(
            String tenantId, String ledgerId, UUID snapshotId);

    record StandardReleaseRecord(
            String versionId, String standardId, String identifier, String framework,
            String title, LocalDate publishedOn, LocalDate effectiveFrom,
            LocalDate effectiveUntilExclusive, LocalDate earlyAdoptionFrom,
            String sourceUri, String sourceRevision, String metadataSha256,
            String registeredBy) {}

    record ReportingBasisSnapshotRecord(
            String tenantId, String ledgerId, UUID snapshotId, String entityId,
            String framework, LocalDate periodStart, LocalDate periodEnd,
            boolean earlyAdoption, String registryRevision, String snapshotPayload,
            String snapshotSha256, String issuedReportId, String createdBy) {}
}
