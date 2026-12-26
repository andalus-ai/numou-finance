package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.AccountingStandardsRepository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** JDBC adapter for the append-only standards registry and scoped basis snapshots. */
@ApplicationScoped
public final class PostgresAccountingStandardsRepository implements AccountingStandardsRepository {
    private final DataSource dataSource;

    @Inject
    public PostgresAccountingStandardsRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Uni<Void> registerRelease(StandardReleaseRecord release) {
        Objects.requireNonNull(release, "release");
        requireText(release.versionId(), "versionId");
        requireText(release.sourceUri(), "sourceUri");
        requireText(release.sourceRevision(), "sourceRevision");
        requireText(release.registeredBy(), "registeredBy");
        return run(() -> {
            try (Connection c = dataSource.getConnection();
                 PreparedStatement s = c.prepareStatement("""
                    INSERT INTO accounting.accounting_standard_release
                    (version_id, standard_id, identifier, framework, title, published_on,
                     effective_from, effective_until_exclusive, early_adoption_from,
                     source_uri, source_revision, metadata_sha256, registered_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                s.setString(1, release.versionId()); s.setString(2, release.standardId());
                s.setString(3, release.identifier()); s.setString(4, release.framework());
                s.setString(5, release.title()); s.setObject(6, release.publishedOn());
                s.setObject(7, release.effectiveFrom()); s.setObject(8, release.effectiveUntilExclusive());
                s.setObject(9, release.earlyAdoptionFrom()); s.setString(10, release.sourceUri());
                s.setString(11, release.sourceRevision()); s.setString(12, release.metadataSha256());
                s.setString(13, release.registeredBy()); s.executeUpdate();
            } catch (SQLException e) { throw failure("register standard release", e); }
            return null;
        });
    }

    @Override
    public Uni<List<StandardReleaseRecord>> findReleases(String framework, LocalDate periodStart, boolean allowEarlyAdoption) {
        requireText(framework, "framework"); Objects.requireNonNull(periodStart, "periodStart");
        return run(() -> {
            List<StandardReleaseRecord> result = new ArrayList<>();
            try (Connection c = dataSource.getConnection();
                 PreparedStatement s = c.prepareStatement("""
                    SELECT version_id, standard_id, identifier, framework, title, published_on,
                           effective_from, effective_until_exclusive, early_adoption_from,
                           source_uri, source_revision, metadata_sha256, registered_by
                      FROM accounting.accounting_standard_release
                     WHERE framework = ? AND (effective_from <= ? OR (? AND early_adoption_from IS NOT NULL AND early_adoption_from <= ?))
                       AND (effective_until_exclusive IS NULL OR ? < effective_until_exclusive)
                     ORDER BY standard_id, effective_from, version_id
                    """)) {
                s.setString(1, framework); s.setObject(2, periodStart); s.setBoolean(3, allowEarlyAdoption);
                s.setObject(4, periodStart); s.setObject(5, periodStart);
                try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) result.add(new StandardReleaseRecord(
                        rs.getString("version_id"), rs.getString("standard_id"), rs.getString("identifier"),
                        rs.getString("framework"), rs.getString("title"),
                        rs.getObject("published_on", LocalDate.class),
                        rs.getObject("effective_from", LocalDate.class),
                        rs.getObject("effective_until_exclusive", LocalDate.class),
                        rs.getObject("early_adoption_from", LocalDate.class),
                        rs.getString("source_uri"), rs.getString("source_revision"),
                        rs.getString("metadata_sha256"), rs.getString("registered_by")));
                }
            } catch (SQLException e) { throw failure("list standard releases", e); }
            return List.copyOf(result);
        });
    }

    @Override
    public Uni<Void> appendReleaseEvent(String versionId, long sequence, String eventType,
            String actorPrincipalId, String reason) {
        requireText(versionId, "versionId"); requireText(eventType, "eventType");
        requireText(actorPrincipalId, "actorPrincipalId");
        return run(() -> {
            try (Connection c = dataSource.getConnection();
                 PreparedStatement s = c.prepareStatement("""
                    INSERT INTO accounting.accounting_standard_release_event
                    (version_id, sequence, event_type, actor_principal_id, occurred_at, reason)
                    VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?)
                    """)) {
                s.setString(1, versionId); s.setLong(2, sequence); s.setString(3, eventType);
                s.setString(4, actorPrincipalId); s.setString(5, reason); s.executeUpdate();
            } catch (SQLException e) { throw failure("append standard lifecycle event", e); }
            return null;
        });
    }

    @Override
    public Uni<Void> saveReportingBasisSnapshot(ReportingBasisSnapshotRecord snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        requireText(snapshot.tenantId(), "tenantId"); requireText(snapshot.ledgerId(), "ledgerId");
        requireText(snapshot.snapshotPayload(), "snapshotPayload");
        return run(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (PreparedStatement s = c.prepareStatement("""
                    INSERT INTO accounting.reporting_basis_snapshot
                    (tenant_id, ledger_id, snapshot_id, entity_id, framework, period_start,
                     period_end, early_adoption, registry_revision, snapshot_payload,
                     snapshot_sha256, issued_report_id, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                    """)) {
                    s.setString(1, snapshot.tenantId()); s.setString(2, snapshot.ledgerId());
                    s.setObject(3, snapshot.snapshotId()); s.setString(4, snapshot.entityId());
                    s.setString(5, snapshot.framework()); s.setObject(6, snapshot.periodStart());
                    s.setObject(7, snapshot.periodEnd()); s.setBoolean(8, snapshot.earlyAdoption());
                    s.setString(9, snapshot.registryRevision()); s.setString(10, snapshot.snapshotPayload());
                    s.setString(11, snapshot.snapshotSha256()); s.setString(12, snapshot.issuedReportId());
                    s.setString(13, snapshot.createdBy()); s.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) { throw failure("save reporting basis snapshot", e); }
            return null;
        });
    }

    @Override
    public Uni<Optional<ReportingBasisSnapshotRecord>> findReportingBasisSnapshot(
            String tenantId, String ledgerId, UUID snapshotId) {
        requireText(tenantId, "tenantId"); requireText(ledgerId, "ledgerId");
        Objects.requireNonNull(snapshotId, "snapshotId");
        return run(() -> {
            try (Connection c = dataSource.getConnection();
                 PreparedStatement s = c.prepareStatement("""
                    SELECT tenant_id, ledger_id, snapshot_id, entity_id, framework, period_start,
                           period_end, early_adoption, registry_revision, snapshot_payload::text,
                           snapshot_sha256, issued_report_id, created_by
                      FROM accounting.reporting_basis_snapshot
                     WHERE tenant_id = ? AND ledger_id = ? AND snapshot_id = ?
                    """)) {
                s.setString(1, tenantId); s.setString(2, ledgerId); s.setObject(3, snapshotId);
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) return Optional.empty();
                    return Optional.of(new ReportingBasisSnapshotRecord(
                        rs.getString("tenant_id"), rs.getString("ledger_id"), rs.getObject("snapshot_id", UUID.class),
                        rs.getString("entity_id"), rs.getString("framework"),
                        rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                        rs.getBoolean("early_adoption"), rs.getString("registry_revision"),
                        rs.getString("snapshot_payload"), rs.getString("snapshot_sha256"),
                        rs.getString("issued_report_id"), rs.getString("created_by")));
                }
            } catch (SQLException e) { throw failure("load reporting basis snapshot", e); }
        });
    }

    private static Uni<Void> run(SqlWork<Void> work) {
        return Uni.createFrom().item(() -> work.execute())
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
    }
    private static IllegalStateException failure(String operation, SQLException cause) {
        return new IllegalStateException("Unable to " + operation, cause);
    }
    @FunctionalInterface private interface SqlWork<T> { T execute(); }
}
