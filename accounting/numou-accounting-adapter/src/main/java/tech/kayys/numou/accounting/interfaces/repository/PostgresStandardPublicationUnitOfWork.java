package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.compliance.StandardPublicationPolicy;
import tech.kayys.numou.accounting.application.port.StandardPublicationUnitOfWork;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Atomic JDBC unit of work reusing accounting audit and outbox tables.
 * The release row serializes lifecycle transitions; all separation-of-duties
 * facts are read from immutable registration and append-only lifecycle history.
 */
@ApplicationScoped
public final class PostgresStandardPublicationUnitOfWork implements StandardPublicationUnitOfWork {
    private static final String SYSTEM_TENANT = "system";
    private static final String SYSTEM_LEDGER = "reference-data";
    private final DataSource dataSource;
    private final StandardPublicationPolicy policy = new StandardPublicationPolicy();

    @Inject
    public PostgresStandardPublicationUnitOfWork(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    @Override
    public Uni<Void> register(Registration r) {
        Objects.requireNonNull(r, "registration");
        return run(c -> {
            try (PreparedStatement s = c.prepareStatement("""
                    INSERT INTO accounting.accounting_standard_release
                    (version_id,standard_id,identifier,framework,title,published_on,effective_from,
                     effective_until_exclusive,early_adoption_from,source_uri,source_revision,metadata_sha256,registered_by)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """)) {
                s.setString(1, r.versionId()); s.setString(2, r.standardId());
                s.setString(3, r.identifier()); s.setString(4, r.framework()); s.setString(5, r.title());
                s.setObject(6, date(r.publishedOn())); s.setObject(7, date(r.effectiveFrom()));
                s.setObject(8, date(r.effectiveUntilExclusive())); s.setObject(9, date(r.earlyAdoptionFrom()));
                s.setString(10, r.sourceUri()); s.setString(11, r.sourceRevision());
                s.setString(12, r.metadataSha256()); s.setString(13, r.registeredBy());
                s.executeUpdate();
            }
            lifecycle(c, r.versionId(), 1, "REGISTERED", r.registeredBy(),
                    "Registered; evidence=" + r.authorityEvidenceRef());
            audit(c, r.auditId(), "STANDARD_REGISTERED", r.registeredBy(),
                    "accounting-standard:" + r.versionId(), r.metadataJson());
            outbox(c, r.outboxId(), r.versionId(), "ACCOUNTING_STANDARD_REGISTERED", r.metadataJson());
            return null;
        });
    }

    @Override
    public Uni<Void> transition(Transition t) {
        Objects.requireNonNull(t, "transition");
        return run(c -> {
            // Lock the immutable release row to serialize all transitions for this version.
            String registeredBy;
            try (PreparedStatement s = c.prepareStatement("""
                    SELECT registered_by FROM accounting.accounting_standard_release
                    WHERE version_id=? FOR UPDATE
                    """)) {
                s.setString(1, t.versionId());
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) throw new IllegalStateException("Accounting-standard release does not exist");
                    registeredBy = rs.getString(1);
                }
            }

            long sequence;
            String currentEvent;
            String previousActor;
            try (PreparedStatement s = c.prepareStatement("""
                    SELECT sequence,event_type,actor_principal_id
                    FROM accounting.accounting_standard_release_event
                    WHERE version_id=? ORDER BY sequence DESC LIMIT 1
                    """)) {
                s.setString(1, t.versionId());
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) throw new IllegalStateException("Release lifecycle head is missing");
                    sequence = rs.getLong("sequence");
                    currentEvent = rs.getString("event_type");
                    previousActor = rs.getString("actor_principal_id");
                }
            }

            var current = StandardPublicationPolicy.Event.valueOf(currentEvent);
            var target = StandardPublicationPolicy.Event.valueOf(t.targetEvent());
            policy.validateTransition(new StandardPublicationPolicy.Transition(
                    current, target, sequence, Math.addExact(sequence, 1), registeredBy,
                    previousActor, t.actorPrincipalId(), t.authorityEvidenceRef(), t.reason()));

            lifecycle(c, t.versionId(), Math.addExact(sequence, 1), t.targetEvent(), t.actorPrincipalId(),
                    t.reason() + "; evidence=" + t.authorityEvidenceRef());
            audit(c, t.auditId(), "STANDARD_" + t.targetEvent(), t.actorPrincipalId(),
                    "accounting-standard:" + t.versionId(), t.eventPayload());
            outbox(c, t.outboxId(), t.versionId(), "ACCOUNTING_STANDARD_" + t.targetEvent(), t.eventPayload());
            return null;
        });
    }

    private static void lifecycle(Connection c, String version, long sequence, String event,
            String actor, String reason) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO accounting.accounting_standard_release_event
                (version_id,sequence,event_type,actor_principal_id,occurred_at,reason)
                VALUES(?,?,?,?,CURRENT_TIMESTAMP,?)
                """)) {
            s.setString(1, version); s.setLong(2, sequence); s.setString(3, event);
            s.setString(4, actor); s.setString(5, reason); s.executeUpdate();
        }
    }

    private static void audit(Connection c, String id, String action, String actor,
            String target, String details) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO accounting.audit_record(id,action,actor,tenant_id,correlation_id,occurred_at,target,outcome,details)
                VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,?,'SUCCESS',?)
                """)) {
            s.setString(1, id); s.setString(2, action); s.setString(3, actor);
            s.setString(4, SYSTEM_TENANT); s.setString(5, id); s.setString(6, target);
            s.setString(7, details); s.executeUpdate();
        }
    }

    private static void outbox(Connection c, java.util.UUID id, String aggregate,
            String type, String payload) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("""
                INSERT INTO accounting.outbox_event(id,aggregate_type,aggregate_id,event_type,tenant_id,ledger_id,payload,created_at)
                VALUES(?,'ACCOUNTING_STANDARD',?,?,?,?,?::jsonb,CURRENT_TIMESTAMP)
                """)) {
            s.setObject(1, id); s.setString(2, aggregate); s.setString(3, type);
            s.setString(4, SYSTEM_TENANT); s.setString(5, SYSTEM_LEDGER); s.setString(6, payload);
            s.executeUpdate();
        }
    }

    private static LocalDate date(String value) {
        return value == null || value.isBlank() ? null : LocalDate.parse(value);
    }

    private Uni<Void> run(SqlWork work) {
        return Uni.createFrom().item(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try {
                    work.apply(c);
                    c.commit();
                    return Boolean.TRUE;
                } catch (Exception e) {
                    try { c.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                    throw new IllegalStateException("Publication transaction rolled back", e);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Cannot execute publication transaction", e);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
    }

    @FunctionalInterface
    private interface SqlWork { void apply(Connection connection) throws Exception; }
}
