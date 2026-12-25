package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRecord;
import tech.kayys.numou.accounting.application.port.ReversalApprovalRepository;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** PostgreSQL implementation; all operations enforce tenant and ledger in SQL. */
@ApplicationScoped
public final class PostgresReversalApprovalRepository implements ReversalApprovalRepository {
    private final DataSource dataSource;

    @Inject
    public PostgresReversalApprovalRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Uni<ReversalApprovalRecord> create(
            ReversalApproval approval, String requestKey, String requestFingerprint) {
        Objects.requireNonNull(approval, "approval");
        requireText(requestKey, "requestKey", 128);
        requireFingerprint(requestFingerprint);
        if (approval.state() != ReversalApproval.State.REQUESTED) {
            return Uni.createFrom().failure(new IllegalArgumentException("Only REQUESTED approvals can be created"));
        }
        return Uni.createFrom().item(() -> createBlocking(approval, requestKey, requestFingerprint))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private ReversalApprovalRecord createBlocking(
            ReversalApproval approval, String requestKey, String requestFingerprint) {
        String sql = """
            INSERT INTO accounting.reversal_approval (
                id, tenant_id, ledger_id, original_journal_id, original_journal_fingerprint,
                accounting_date, reason, requester_principal_id, policy_version, requested_at,
                expires_at, state, request_key, request_fingerprint, version
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'REQUESTED', ?, ?, 0)
            ON CONFLICT (tenant_id, ledger_id, request_key) DO NOTHING
            RETURNING version
            """;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement(sql)) {
                bindCreate(insert, approval, requestKey, requestFingerprint);
                try (ResultSet rows = insert.executeQuery()) {
                    if (rows.next()) {
                        appendEvent(connection, approval, 0, "REQUESTED",
                                approval.requesterPrincipalId(), approval.requestedAt(), approval.reason());
                        connection.commit();
                        return new ReversalApprovalRecord(approval, 0);
                    }
                }
                ReversalApprovalRecord existing = findByRequestKey(connection, approval.tenantId(),
                        approval.ledgerId(), requestKey).orElseThrow(() ->
                        new SQLException("Approval request conflict could not be resolved"));
                String storedFingerprint = readRequestFingerprint(connection, approval, requestKey);
                if (!requestFingerprint.equals(storedFingerprint)) {
                    throw new IllegalStateException("Approval request key was reused with a different payload");
                }
                connection.commit();
                return existing;
            } catch (Exception failure) {
                rollback(connection, failure);
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Unable to create reversal approval", failure);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to create reversal approval", exception);
        }
    }

    private static void bindCreate(PreparedStatement statement, ReversalApproval approval,
            String requestKey, String requestFingerprint) throws SQLException {
        statement.setObject(1, approval.id().value());
        statement.setString(2, approval.tenantId().value());
        statement.setString(3, approval.ledgerId().value());
        statement.setString(4, approval.originalJournalId().value().toString());
        statement.setString(5, approval.originalJournalFingerprint());
        statement.setObject(6, approval.accountingDate());
        statement.setString(7, approval.reason());
        statement.setString(8, approval.requesterPrincipalId());
        statement.setString(9, approval.policyVersion());
        statement.setTimestamp(10, Timestamp.from(approval.requestedAt()));
        statement.setTimestamp(11, Timestamp.from(approval.expiresAt()));
        statement.setString(12, requestKey);
        statement.setString(13, requestFingerprint);
    }

    @Override
    public Uni<Optional<ReversalApprovalRecord>> findById(
            TenantRef tenantId, LedgerId ledgerId, ReversalApprovalId approvalId) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
        Objects.requireNonNull(approvalId, "approvalId");
        return Uni.createFrom().item(() -> findBlocking(tenantId, ledgerId, approvalId))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private Optional<ReversalApprovalRecord> findBlocking(
            TenantRef tenantId, LedgerId ledgerId, ReversalApprovalId approvalId) {
        String sql = "SELECT * FROM accounting.reversal_approval WHERE tenant_id = ? AND ledger_id = ? AND id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenantId.value());
            statement.setString(2, ledgerId.value());
            statement.setObject(3, approvalId.value());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(map(rows)) : Optional.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to load scoped reversal approval", exception);
        }
    }

    @Override
    public Uni<ReversalApprovalRecord> update(
            ReversalApproval approval, long expectedVersion, String actorPrincipalId, String details) {
        Objects.requireNonNull(approval, "approval");
        requireText(actorPrincipalId, "actorPrincipalId", 256);
        if (expectedVersion < 0) return Uni.createFrom().failure(
                new IllegalArgumentException("expectedVersion must not be negative"));
        if (details != null && details.length() > 400) return Uni.createFrom().failure(
                new IllegalArgumentException("details must not exceed 400 characters"));
        return Uni.createFrom().item(() -> updateBlocking(
                approval, expectedVersion, actorPrincipalId, details))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private ReversalApprovalRecord updateBlocking(
            ReversalApproval approval, long expectedVersion, String actor, String details) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                String select = """
                    SELECT version, state, original_journal_id, original_journal_fingerprint,
                           accounting_date, reason, requester_principal_id, policy_version,
                           requested_at, expires_at
                      FROM accounting.reversal_approval
                     WHERE tenant_id = ? AND ledger_id = ? AND id = ?
                     FOR UPDATE
                    """;
                long currentVersion;
                String currentState;
                try (PreparedStatement query = connection.prepareStatement(select)) {
                    query.setString(1, approval.tenantId().value());
                    query.setString(2, approval.ledgerId().value());
                    query.setObject(3, approval.id().value());
                    try (ResultSet rows = query.executeQuery()) {
                        if (!rows.next()) throw new IllegalArgumentException("Reversal approval not found in tenant/ledger scope");
                        currentVersion = rows.getLong("version");
                        currentState = rows.getString("state");
                        requirePersistedMatch(rows, approval);
                    }
                }
                if (currentVersion != expectedVersion) {
                    throw new IllegalStateException("Reversal approval was concurrently modified; reload before retrying");
                }
                if (currentState.equals(approval.state().name())) {
                    throw new IllegalStateException("Reversal approval update must represent a state transition");
                }
                String update = """
                    UPDATE accounting.reversal_approval
                       SET state = ?, approver_principal_id = ?, decision_reason = ?, decided_at = ?,
                           expired_at = ?, consumed_by_reversal_id = ?, consumed_at = ?,
                           version = version + 1, updated_at = CURRENT_TIMESTAMP
                     WHERE tenant_id = ? AND ledger_id = ? AND id = ? AND version = ?
                    """;
                try (PreparedStatement statement = connection.prepareStatement(update)) {
                    statement.setString(1, approval.state().name());
                    statement.setString(2, approval.approverPrincipalId());
                    statement.setString(3, approval.decisionReason());
                    setInstant(statement, 4, approval.decidedAt());
                    setInstant(statement, 5, approval.expiredAt());
                    if (approval.consumedByReversalId() == null) statement.setNull(6, java.sql.Types.VARCHAR);
                    else statement.setString(6, approval.consumedByReversalId().value().toString());
                    setInstant(statement, 7, approval.consumedAt());
                    statement.setString(8, approval.tenantId().value());
                    statement.setString(9, approval.ledgerId().value());
                    statement.setObject(10, approval.id().value());
                    statement.setLong(11, expectedVersion);
                    if (statement.executeUpdate() != 1) throw new IllegalStateException("Reversal approval optimistic update lost");
                }
                long nextVersion = expectedVersion + 1;
                appendEvent(connection, approval, nextVersion, approval.state().name(),
                        actor, eventTime(approval), details);
                connection.commit();
                return new ReversalApprovalRecord(approval, nextVersion);
            } catch (Exception failure) {
                rollback(connection, failure);
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Unable to update reversal approval", failure);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to update reversal approval", exception);
        }
    }

    private static void requirePersistedMatch(ResultSet rows, ReversalApproval approval) throws SQLException {
        boolean matches = approval.originalJournalId().value().toString().equals(rows.getString("original_journal_id"))
                && approval.originalJournalFingerprint().equals(rows.getString("original_journal_fingerprint").trim())
                && approval.accountingDate().equals(rows.getObject("accounting_date", LocalDate.class))
                && approval.reason().equals(rows.getString("reason"))
                && approval.requesterPrincipalId().equals(rows.getString("requester_principal_id"))
                && approval.policyVersion().equals(rows.getString("policy_version"))
                && approval.requestedAt().equals(rows.getTimestamp("requested_at").toInstant())
                && approval.expiresAt().equals(rows.getTimestamp("expires_at").toInstant());
        if (!matches) throw new IllegalArgumentException("Reversal approval immutable request fields do not match persisted record");
    }

    private static Instant eventTime(ReversalApproval approval) {
        return switch (approval.state()) {
            case REQUESTED -> approval.requestedAt();
            case APPROVED, REJECTED, CANCELLED -> approval.decidedAt();
            case EXPIRED -> approval.expiredAt();
            case CONSUMED -> approval.consumedAt();
        };
    }

    private static void appendEvent(Connection connection, ReversalApproval approval, long sequence,
            String type, String actor, Instant occurredAt, String details) throws SQLException {
        String sql = """
            INSERT INTO accounting.reversal_approval_event
                (tenant_id, ledger_id, approval_id, sequence, event_type, actor_principal_id, occurred_at, details)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, approval.tenantId().value());
            statement.setString(2, approval.ledgerId().value());
            statement.setObject(3, approval.id().value());
            statement.setLong(4, sequence);
            statement.setString(5, type);
            statement.setString(6, actor);
            statement.setTimestamp(7, Timestamp.from(Objects.requireNonNull(occurredAt, "occurredAt")));
            statement.setString(8, details);
            statement.executeUpdate();
        }
    }

    private static Optional<ReversalApprovalRecord> findByRequestKey(
            Connection connection, TenantRef tenant, LedgerId ledger, String requestKey) throws SQLException {
        String sql = """
            SELECT * FROM accounting.reversal_approval
             WHERE tenant_id = ? AND ledger_id = ? AND request_key = ?
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            statement.setString(3, requestKey);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(map(rows)) : Optional.empty();
            }
        }
    }

    private static String readRequestFingerprint(
            Connection connection, ReversalApproval approval, String requestKey) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT request_fingerprint FROM accounting.reversal_approval
                 WHERE tenant_id = ? AND ledger_id = ? AND request_key = ?
                """)) {
            statement.setString(1, approval.tenantId().value());
            statement.setString(2, approval.ledgerId().value());
            statement.setString(3, requestKey);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Approval idempotency row disappeared");
                return rows.getString(1).trim();
            }
        }
    }

    private static ReversalApprovalRecord map(ResultSet rows) throws SQLException {
        ReversalApproval approval = ReversalApproval.reconstitute(
                ReversalApprovalId.of(UUID.fromString(rows.getString("id"))),
                TenantRef.of(rows.getString("tenant_id")),
                LedgerId.of(rows.getString("ledger_id")),
                JournalEntryId.of(rows.getString("original_journal_id")),
                rows.getString("original_journal_fingerprint").trim(),
                rows.getObject("accounting_date", LocalDate.class),
                rows.getString("reason"),
                rows.getString("requester_principal_id"),
                rows.getString("policy_version"),
                instant(rows, "requested_at"),
                instant(rows, "expires_at"),
                ReversalApproval.State.valueOf(rows.getString("state")),
                rows.getString("approver_principal_id"),
                rows.getString("decision_reason"),
                nullableInstant(rows, "decided_at"),
                nullableInstant(rows, "expired_at"),
                rows.getObject("consumed_by_reversal_id") == null ? null
                        : JournalEntryId.of(rows.getString("consumed_by_reversal_id")),
                nullableInstant(rows, "consumed_at"));
        return new ReversalApprovalRecord(approval, rows.getLong("version"));
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        return rows.getTimestamp(column).toInstant();
    }

    private static Instant nullableInstant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static void setInstant(PreparedStatement statement, int index, Instant value) throws SQLException {
        if (value == null) statement.setNull(index, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
        else statement.setTimestamp(index, Timestamp.from(value));
    }

    private static void requireText(String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(field + " must contain 1.." + max + " characters");
        }
    }

    private static void requireFingerprint(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("requestFingerprint must be a lowercase SHA-256 hex digest");
        }
    }

    private static void rollback(Connection connection, Exception failure) {
        try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
    }
}
