package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.application.service.AccountingComplianceEngine;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.model.Account;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

@ApplicationScoped
public final class PostgresJournalPostingUnitOfWork implements JournalPostingUnitOfWork {
    private final DataSource dataSource;
    private final AccountingComplianceEngine complianceEngine;

    @Inject
    public PostgresJournalPostingUnitOfWork(DataSource dataSource, AccountingComplianceEngine complianceEngine) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.complianceEngine = Objects.requireNonNull(complianceEngine);
    }

    @Override
    public Uni<JournalEntryId> commit(JournalEntry entry, List<OutboxEvent> outboxEvents,
                                      String sourceType, String sourceId) {
        Objects.requireNonNull(entry, "postedEntry");
        Objects.requireNonNull(outboxEvents, "outboxEvents");
        if (entry.getStatus() != JournalEntry.EntryStatus.POSTED)
            return Uni.createFrom().failure(new IllegalArgumentException("Only a posted journal can be committed"));
        if ((sourceType == null) != (sourceId == null)
                || (sourceType != null && (sourceType.isBlank() || sourceId.isBlank())))
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "sourceType and sourceId must either both be absent or both be non-blank"));
        for (OutboxEvent event : outboxEvents) {
            if (!entry.tenantId().equals(event.tenantId()) || !entry.ledgerId().equals(event.ledgerId()))
                return Uni.createFrom().failure(new IllegalArgumentException(
                        "Outbox event scope must match the journal tenant and ledger"));
        }
        return Uni.createFrom().item(() -> executeCommit(entry, List.copyOf(outboxEvents), sourceType, sourceId))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<JournalEntryId> reverse(JournalEntryId originalId, JournalEntry reversalEntry,
                                       List<OutboxEvent> outboxEvents, String sourceType, String sourceId) {
        Objects.requireNonNull(originalId, "originalId");
        Objects.requireNonNull(reversalEntry, "reversalEntry");
        Objects.requireNonNull(outboxEvents, "outboxEvents");
        if (reversalEntry.getStatus() != JournalEntry.EntryStatus.POSTED
                || !originalId.equals(reversalEntry.getReversalOfEntryId())) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "A reversal must be POSTED and link to the supplied original journal"));
        }
        if (sourceType == null || sourceType.isBlank() || sourceId == null || sourceId.isBlank())
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "A stable reversal source type and idempotency key are required"));
        for (OutboxEvent event : outboxEvents) {
            if (!reversalEntry.tenantId().equals(event.tenantId())
                    || !reversalEntry.ledgerId().equals(event.ledgerId()))
                return Uni.createFrom().failure(new IllegalArgumentException(
                        "Outbox event scope must match the reversal tenant and ledger"));
        }
        return Uni.createFrom().item(() -> executeReversal(originalId, reversalEntry,
                List.copyOf(outboxEvents), sourceType, sourceId))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private JournalEntryId executeReversal(JournalEntryId originalId, JournalEntry reversal,
                                            List<OutboxEvent> events, String sourceType, String sourceId) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                lockOriginalJournal(connection, reversal, originalId);
                JournalEntryId duplicate = reserveSourceIdentity(connection, reversal, sourceType, sourceId,
                        reversalFingerprint(reversal));
                if (duplicate != null) {
                    connection.commit();
                    return duplicate;
                }
                String existingReversal = findExistingReversal(connection, reversal, originalId);
                if (existingReversal != null)
                    throw new IllegalStateException("Journal already has a full reversal: " + existingReversal);
                lockAndValidateReversalFiscalPeriod(connection, reversal);
                applyLockedAccountBalances(connection, reversal);
                PostgresJournalEntryRepository.saveWithinTransaction(connection, reversal);
                for (OutboxEvent event : events) PostgresOutboxRepository.save(connection, event);
                connection.commit();
                return reversal.id();
            } catch (Exception failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Atomic journal reversal failed", failure);
            } finally {
                try { connection.setAutoCommit(autoCommit); } catch (SQLException ignored) { }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to execute atomic journal reversal transaction", exception);
        }
    }

    /** Lock order for reversal: original journal, idempotency identity, fiscal period, sorted accounts. */
    private static void lockOriginalJournal(Connection connection, JournalEntry reversal,
                                            JournalEntryId originalId) throws SQLException {
        String sql = """
            SELECT status
              FROM accounting.journal_entry
             WHERE id = ? AND tenant_id = ? AND ledger_id = ?
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, originalId.value().toString());
            statement.setString(2, reversal.tenantId().value());
            statement.setString(3, reversal.ledgerId().value());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next())
                    throw new IllegalArgumentException("Original journal not found in tenant/ledger scope");
                if (!"POSTED".equals(rows.getString("status")))
                    throw new IllegalStateException("Only a POSTED original journal can be reversed");
            }
        }
    }

    private static String findExistingReversal(Connection connection, JournalEntry reversal,
                                                JournalEntryId originalId) throws SQLException {
        String sql = """
            SELECT id
              FROM accounting.journal_entry
             WHERE tenant_id = ? AND ledger_id = ? AND reversal_of_entry_id = ?
               AND status = 'POSTED'
             LIMIT 1
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, reversal.tenantId().value());
            statement.setString(2, reversal.ledgerId().value());
            statement.setString(3, originalId.value().toString());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getString("id") : null;
            }
        }
    }

    private static String reversalFingerprint(JournalEntry reversal) {
        StringBuilder value = new StringBuilder(fingerprint(reversal));
        appendFingerprintField(value, reversal.getReversalOfEntryId().value().toString());
        appendFingerprintField(value, reversal.getEntryDate().toString());
        appendFingerprintField(value, Objects.toString(reversal.getReversedBy(), ""));
        return sha256(value.toString());
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private JournalEntryId executeCommit(JournalEntry entry, List<OutboxEvent> events,
                                         String sourceType, String sourceId) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                JournalEntryId duplicate = reserveSourceIdentity(connection, entry, sourceType, sourceId,
                        fingerprint(entry));
                if (duplicate != null) {
                    connection.commit();
                    return duplicate;
                }
                lockAndValidateFiscalPeriod(connection, entry);
                applyLockedAccountBalances(connection, entry);
                PostgresJournalEntryRepository.saveWithinTransaction(connection, entry);
                for (OutboxEvent event : events) PostgresOutboxRepository.save(connection, event);
                connection.commit();
                return entry.id();
            } catch (Exception failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Atomic journal posting failed", failure);
            } finally {
                try { connection.setAutoCommit(autoCommit); } catch (SQLException ignored) { }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to execute atomic journal posting transaction", exception);
        }
    }


    /**
     * Locks the fiscal-period row before account rows. FiscalPeriodRepository.save()
     * uses SELECT ... FOR UPDATE on the same row, so period close and posting
     * serialize on one database lock. Keep this before account locks to establish
     * a single lock order for every journal post.
     */
    private void lockAndValidateFiscalPeriod(Connection connection, JournalEntry entry) throws SQLException {
        LocalDate accountingDate = LocalDate.ofInstant(entry.getEntryDate(), ZoneOffset.UTC);
        String sql = """
            SELECT period_name, status
              FROM accounting.fiscal_period
             WHERE tenant_id = ? AND ledger_id = ?
               AND start_date <= ? AND end_date >= ?
             ORDER BY start_date DESC
             LIMIT 1
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, entry.tenantId().value());
            statement.setString(2, entry.ledgerId().value());
            statement.setObject(3, accountingDate);
            statement.setObject(4, accountingDate);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next() && complianceEngine.getConfiguration().strictPeriodLocking()
                        && !"OPEN".equals(rows.getString("status"))) {
                    throw new IllegalStateException("Cannot post entry into closed or locked fiscal period: "
                            + rows.getString("period_name"));
                }
            }
        }
    }

    /** Reversals require an explicitly selected, existing correction period. */
    private void lockAndValidateReversalFiscalPeriod(Connection connection, JournalEntry entry) throws SQLException {
        LocalDate accountingDate = LocalDate.ofInstant(entry.getEntryDate(), ZoneOffset.UTC);
        String sql = """
            SELECT period_name, status
              FROM accounting.fiscal_period
             WHERE tenant_id = ? AND ledger_id = ?
               AND start_date <= ? AND end_date >= ?
             ORDER BY start_date DESC
             LIMIT 1
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, entry.tenantId().value());
            statement.setString(2, entry.ledgerId().value());
            statement.setObject(3, accountingDate);
            statement.setObject(4, accountingDate);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next())
                    throw new IllegalStateException("No fiscal period exists for reversal accounting date: "
                            + accountingDate);
                if (!"OPEN".equals(rows.getString("status")))
                    throw new IllegalStateException("Cannot reverse into closed or locked fiscal period: "
                            + rows.getString("period_name"));
            }
        }
    }

    private static JournalEntryId reserveSourceIdentity(Connection connection, JournalEntry entry,
            String sourceType, String sourceId, String fingerprint) throws SQLException {
        if (sourceType == null) return null;
        String insert = """
            INSERT INTO accounting.journal_posting_idempotency
                (tenant_id, ledger_id, source_type, source_id, journal_id, request_fingerprint, created_at)
            VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
            ON CONFLICT (tenant_id, ledger_id, source_type, source_id) DO NOTHING
            RETURNING journal_id
            """;
        try (PreparedStatement statement = connection.prepareStatement(insert)) {
            statement.setString(1, entry.tenantId().value());
            statement.setString(2, entry.ledgerId().value());
            statement.setString(3, sourceType);
            statement.setString(4, sourceId);
            statement.setObject(5, entry.id().value()); // journal_posting_idempotency.journal_id is PostgreSQL UUID
            statement.setString(6, fingerprint);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) return null;
            }
        }
        String select = """
            SELECT journal_id, request_fingerprint
              FROM accounting.journal_posting_idempotency
             WHERE tenant_id = ? AND ledger_id = ? AND source_type = ? AND source_id = ?
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(select)) {
            statement.setString(1, entry.tenantId().value());
            statement.setString(2, entry.ledgerId().value());
            statement.setString(3, sourceType);
            statement.setString(4, sourceId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Idempotency reservation disappeared after conflict");
                if (!fingerprint.equals(rows.getString("request_fingerprint")))
                    throw new IllegalStateException("Source identity was already used with a different journal payload");
                return JournalEntryId.of(rows.getString("journal_id"));
            }
        }
    }

    @Override
    public Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry reversal,
            List<OutboxEvent> outboxEvents, String idempotencyKey, String requestFingerprint) {
        Objects.requireNonNull(originalSnapshot, "originalSnapshot");
        Objects.requireNonNull(reversal, "reversal");
        Objects.requireNonNull(outboxEvents, "outboxEvents");
        if (originalSnapshot.getStatus() != JournalEntry.EntryStatus.POSTED || originalSnapshot.isReversal()) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Only an original POSTED journal can be fully reversed"));
        }
        if (reversal.getStatus() != JournalEntry.EntryStatus.POSTED
                || !originalSnapshot.id().equals(reversal.getReversalOfEntryId())
                || !originalSnapshot.tenantId().equals(reversal.tenantId())
                || !originalSnapshot.ledgerId().equals(reversal.ledgerId())) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Reversal journal must be POSTED and linked to the original in the same tenant/ledger"));
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()
                || requestFingerprint == null || !requestFingerprint.matches("[0-9a-f]{64}")) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "A stable idempotency key and SHA-256 request fingerprint are required"));
        }
        for (OutboxEvent event : outboxEvents) {
            if (!reversal.tenantId().equals(event.tenantId()) || !reversal.ledgerId().equals(event.ledgerId())) {
                return Uni.createFrom().failure(new IllegalArgumentException(
                        "Outbox event scope must match the reversal tenant and ledger"));
            }
        }
        return Uni.createFrom().item(() -> executeReverse(originalSnapshot, reversal,
                List.copyOf(outboxEvents), idempotencyKey, requestFingerprint))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }


    @Override
    public Uni<JournalEntryId> reverse(JournalEntry originalSnapshot, JournalEntry reversal,
            List<OutboxEvent> outboxEvents, ReversalApprovalId approvalId, long expectedApprovalVersion,
            String verifiedApproverPrincipalId, String idempotencyKey, String requestFingerprint) {
        Objects.requireNonNull(originalSnapshot, "originalSnapshot");
        Objects.requireNonNull(reversal, "reversal");
        Objects.requireNonNull(outboxEvents, "outboxEvents");
        Objects.requireNonNull(approvalId, "approvalId");
        if (expectedApprovalVersion < 1 || verifiedApproverPrincipalId == null
                || verifiedApproverPrincipalId.isBlank() || idempotencyKey == null || idempotencyKey.isBlank()
                || requestFingerprint == null || !requestFingerprint.matches("[0-9a-f]{64}")) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Approval version, verified approver, idempotency key and SHA-256 fingerprint are required"));
        }
        if (originalSnapshot.getStatus() != JournalEntry.EntryStatus.POSTED || originalSnapshot.isReversal()
                || reversal.getStatus() != JournalEntry.EntryStatus.POSTED
                || !originalSnapshot.id().equals(reversal.getReversalOfEntryId())
                || !originalSnapshot.tenantId().equals(reversal.tenantId())
                || !originalSnapshot.ledgerId().equals(reversal.ledgerId())) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Reversal must link a POSTED original and remain in the same tenant/ledger"));
        }
        if (!requestFingerprint.equals(reversalFingerprint(reversal))) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Request fingerprint does not match the canonical reversal payload"));
        }
        for (OutboxEvent event : outboxEvents) {
            if (!reversal.tenantId().equals(event.tenantId()) || !reversal.ledgerId().equals(event.ledgerId())) {
                return Uni.createFrom().failure(new IllegalArgumentException(
                        "Outbox event scope must match the reversal tenant and ledger"));
            }
        }
        return Uni.createFrom().item(() -> executeApprovedReverse(originalSnapshot, reversal,
                List.copyOf(outboxEvents), approvalId, expectedApprovalVersion,
                verifiedApproverPrincipalId, idempotencyKey, requestFingerprint))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private JournalEntryId executeApprovedReverse(JournalEntry originalSnapshot, JournalEntry reversal,
            List<OutboxEvent> events, ReversalApprovalId approvalId, long expectedApprovalVersion,
            String approverPrincipalId, String idempotencyKey, String requestFingerprint) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                JournalEntryId duplicate = reserveSourceIdentity(connection, reversal,
                        "journal-reversal", idempotencyKey, requestFingerprint);
                if (duplicate != null) {
                    requireApprovalAlreadyConsumed(connection, reversal, approvalId, duplicate,
                            expectedApprovalVersion, approverPrincipalId);
                    connection.commit();
                    return duplicate;
                }

                JournalEntry original = PostgresJournalEntryRepository.findByIdForUpdate(
                        connection, reversal.tenantId(), reversal.ledgerId(), originalSnapshot.id())
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Original journal not found in tenant/ledger scope"));
                if (original.getStatus() != JournalEntry.EntryStatus.POSTED || original.isReversal()) {
                    throw new IllegalStateException("Only an original POSTED journal can be fully reversed");
                }
                String originalFingerprint = fingerprint(original);
                if (!originalFingerprint.equals(fingerprint(originalSnapshot))) {
                    throw new IllegalStateException("Original journal changed after reversal request was prepared");
                }
                if (hasFullReversal(connection, reversal, original.id())) {
                    throw new IllegalStateException("Original journal already has a full reversal");
                }

                lockAndValidateApprovedRequest(connection, reversal, approvalId, expectedApprovalVersion,
                        approverPrincipalId, originalFingerprint);
                lockAndValidateReversalFiscalPeriod(connection, reversal);
                applyLockedAccountBalances(connection, reversal);
                PostgresJournalEntryRepository.saveWithinTransaction(connection, reversal);
                for (OutboxEvent event : events) PostgresOutboxRepository.save(connection, event);
                consumeApproval(connection, reversal, approvalId, expectedApprovalVersion, approverPrincipalId);
                connection.commit();
                return reversal.id();
            } catch (Exception failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Atomic approved journal reversal failed", failure);
            } finally {
                try { connection.setAutoCommit(autoCommit); } catch (SQLException ignored) { }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to execute atomic approved journal reversal transaction", exception);
        }
    }

    private static void lockAndValidateApprovedRequest(Connection connection, JournalEntry reversal,
            ReversalApprovalId approvalId, long expectedVersion, String approver, String originalFingerprint)
            throws SQLException {
        String sql = """
            SELECT state, version, original_journal_id, original_journal_fingerprint,
                   accounting_date, requester_principal_id, approver_principal_id, expires_at
              FROM accounting.reversal_approval
             WHERE tenant_id = ? AND ledger_id = ? AND id = ?
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, reversal.tenantId().value());
            statement.setString(2, reversal.ledgerId().value());
            statement.setObject(3, approvalId.value());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("Approved reversal request not found in tenant/ledger scope");
                if (!"APPROVED".equals(rows.getString("state"))) {
                    throw new IllegalStateException("Only an APPROVED reversal request can be consumed");
                }
                if (rows.getLong("version") != expectedVersion) {
                    throw new IllegalStateException("Reversal approval version changed; reload before retrying");
                }
                if (!reversal.getReversalOfEntryId().value().toString().equals(rows.getString("original_journal_id"))
                        || !originalFingerprint.equals(rows.getString("original_journal_fingerprint").trim())) {
                    throw new IllegalStateException("Approval is bound to a different or changed original journal");
                }
                LocalDate approvedDate = rows.getObject("accounting_date", LocalDate.class);
                LocalDate reversalDate = LocalDate.ofInstant(reversal.getEntryDate(), ZoneOffset.UTC);
                if (!reversalDate.equals(approvedDate)) {
                    throw new IllegalStateException("Reversal accounting date differs from the approved date");
                }
                String requester = rows.getString("requester_principal_id");
                String persistedApprover = rows.getString("approver_principal_id");
                if (requester.equals(approver) || !approver.equals(persistedApprover)) {
                    throw new SecurityException("Verified approver does not match the persisted maker-checker decision");
                }
                Timestamp expiresAt = rows.getTimestamp("expires_at");
                if (expiresAt == null || !Instant.now().isBefore(expiresAt.toInstant())) {
                    throw new IllegalStateException("Reversal approval has expired");
                }
            }
        }
    }

    private static void consumeApproval(Connection connection, JournalEntry reversal,
            ReversalApprovalId approvalId, long expectedVersion, String approver) throws SQLException {
        Instant consumedAt = Instant.now();
        String update = """
            UPDATE accounting.reversal_approval
               SET state = 'CONSUMED', consumed_by_reversal_id = ?, consumed_at = ?,
                   version = version + 1, updated_at = CURRENT_TIMESTAMP
             WHERE tenant_id = ? AND ledger_id = ? AND id = ?
               AND state = 'APPROVED' AND version = ?
            """;
        try (PreparedStatement statement = connection.prepareStatement(update)) {
            statement.setString(1, reversal.id().value().toString());
            statement.setTimestamp(2, Timestamp.from(consumedAt));
            statement.setString(3, reversal.tenantId().value());
            statement.setString(4, reversal.ledgerId().value());
            statement.setObject(5, approvalId.value());
            statement.setLong(6, expectedVersion);
            if (statement.executeUpdate() != 1) {
                throw new IllegalStateException("Reversal approval consumption lost its optimistic-lock race");
            }
        }
        try (PreparedStatement event = connection.prepareStatement("""
                INSERT INTO accounting.reversal_approval_event
                    (tenant_id, ledger_id, approval_id, sequence, event_type, actor_principal_id, occurred_at, details)
                VALUES (?, ?, ?, ?, 'CONSUMED', ?, ?, ?)
                """)) {
            event.setString(1, reversal.tenantId().value());
            event.setString(2, reversal.ledgerId().value());
            event.setObject(3, approvalId.value());
            event.setLong(4, expectedVersion + 1);
            event.setString(5, approver);
            event.setTimestamp(6, Timestamp.from(consumedAt));
            event.setString(7, "Consumed by reversal " + reversal.id().value());
            event.executeUpdate();
        }
    }

    private static void requireApprovalAlreadyConsumed(Connection connection, JournalEntry reversal,
            ReversalApprovalId approvalId, JournalEntryId canonicalReversalId, long expectedVersion,
            String approver) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT state, version, consumed_by_reversal_id, approver_principal_id
                  FROM accounting.reversal_approval
                 WHERE tenant_id = ? AND ledger_id = ? AND id = ?
                 FOR UPDATE
                """)) {
            statement.setString(1, reversal.tenantId().value());
            statement.setString(2, reversal.ledgerId().value());
            statement.setObject(3, approvalId.value());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !"CONSUMED".equals(rows.getString("state"))
                        || !canonicalReversalId.value().toString().equals(rows.getString("consumed_by_reversal_id"))
                        || rows.getLong("version") != expectedVersion + 1
                        || !approver.equals(rows.getString("approver_principal_id"))) {
                    throw new IllegalStateException("Idempotent reversal replay is not backed by the same consumed approval");
                }
            }
        }
    }

    private JournalEntryId executeReverse(JournalEntry originalSnapshot, JournalEntry reversal,
            List<OutboxEvent> events, String idempotencyKey, String requestFingerprint) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                JournalEntryId duplicate = reserveSourceIdentity(connection, reversal,
                        "journal-reversal", idempotencyKey, requestFingerprint);
                if (duplicate != null) {
                    connection.commit();
                    return duplicate;
                }

                JournalEntry original = PostgresJournalEntryRepository.findByIdForUpdate(
                        connection, reversal.tenantId(), reversal.ledgerId(), originalSnapshot.id())
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Original journal not found in tenant/ledger scope"));
                if (original.getStatus() != JournalEntry.EntryStatus.POSTED || original.isReversal()) {
                    throw new IllegalStateException("Only an original POSTED journal can be fully reversed");
                }
                if (!fingerprint(original).equals(fingerprint(originalSnapshot))) {
                    throw new IllegalStateException("Original journal changed after reversal request was prepared");
                }
                if (hasFullReversal(connection, reversal, original.id())) {
                    throw new IllegalStateException("Original journal already has a full reversal");
                }

                lockAndRequireOpenFiscalPeriod(connection, reversal);
                applyLockedAccountBalances(connection, reversal);
                PostgresJournalEntryRepository.saveWithinTransaction(connection, reversal);
                for (OutboxEvent event : events) PostgresOutboxRepository.save(connection, event);
                connection.commit();
                return reversal.id();
            } catch (Exception failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Atomic journal reversal failed", failure);
            } finally {
                try { connection.setAutoCommit(autoCommit); } catch (SQLException ignored) { }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to execute atomic journal reversal transaction", exception);
        }
    }

    private static boolean hasFullReversal(Connection connection, JournalEntry reversal,
            JournalEntryId originalId) throws SQLException {
        String sql = """
            SELECT id FROM accounting.journal_entry
             WHERE tenant_id = ? AND ledger_id = ? AND reversal_of_entry_id = ?
             LIMIT 1
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, reversal.tenantId().value());
            statement.setString(2, reversal.ledgerId().value());
            statement.setString(3, originalId.value().toString());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    private void lockAndRequireOpenFiscalPeriod(Connection connection, JournalEntry reversal) throws SQLException {
        LocalDate accountingDate = LocalDate.ofInstant(reversal.getEntryDate(), ZoneOffset.UTC);
        String sql = """
            SELECT period_name, status
              FROM accounting.fiscal_period
             WHERE tenant_id = ? AND ledger_id = ?
               AND start_date <= ? AND end_date >= ?
             ORDER BY start_date DESC
             LIMIT 1
             FOR UPDATE
            """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, reversal.tenantId().value());
            statement.setString(2, reversal.ledgerId().value());
            statement.setObject(3, accountingDate);
            statement.setObject(4, accountingDate);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new IllegalStateException("No fiscal period covers reversal accounting date " + accountingDate);
                }
                if (!"OPEN".equals(rows.getString("status"))) {
                    throw new IllegalStateException("Cannot reverse into closed or locked fiscal period: "
                            + rows.getString("period_name"));
                }
            }
        }
    }

    private static String fingerprint(JournalEntry entry) {
        StringBuilder value = new StringBuilder();
        appendFingerprintField(value, entry.tenantId().value());
        appendFingerprintField(value, entry.ledgerId().value());
        appendFingerprintField(value, entry.getDescription());
        appendFingerprintField(value, entry.getShariaContractType().name());
        for (JournalEntry.JournalLine line : entry.getLines()) {
            appendFingerprintField(value, line.accountId().value().toString());
            appendFingerprintField(value, line.debit().amount().toPlainString());
            appendFingerprintField(value, line.debit().currency().code());
            appendFingerprintField(value, line.credit().amount().toPlainString());
            appendFingerprintField(value, line.credit().currency().code());
            appendFingerprintField(value, Objects.toString(line.description(), ""));
            appendFingerprintField(value, line.contractType() == null ? "" : line.contractType().name());
            appendFingerprintField(value, line.baseDebit().amount().toPlainString());
            appendFingerprintField(value, line.baseDebit().currency().code());
            appendFingerprintField(value, line.baseCredit().amount().toPlainString());
            appendFingerprintField(value, line.baseCredit().currency().code());
            appendFingerprintField(value, Objects.toString(line.dimensions(), ""));
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static void appendFingerprintField(StringBuilder target, String field) {
        String normalized = Objects.toString(field, "");
        target.append(normalized.length()).append(':').append(normalized);
    }

    private void applyLockedAccountBalances(Connection connection, JournalEntry entry) throws SQLException {
        Map<String, Account> locked = new LinkedHashMap<>();
        List<AccountId> ids = entry.getLines().stream().map(JournalEntry.JournalLine::accountId).distinct()
                .sorted(Comparator.comparing(id -> id.value().toString())).toList();
        for (AccountId id : ids) {
            Account account = PostgresAccountRepository.findByIdForUpdate(connection, entry.tenantId(),
                    entry.ledgerId(), id).orElseThrow(() ->
                    new IllegalArgumentException("Account not found in tenant/ledger scope: " + id));
            complianceEngine.validateAccount(account);
            locked.put(id.value().toString(), account);
        }
        for (JournalEntry.JournalLine line : entry.getLines()) {
            Account account = locked.get(line.accountId().value().toString());
            if (line.debit().isPositive()) account.debit(line.debit());
            if (line.credit().isPositive()) account.credit(line.credit());
        }
        for (Account account : locked.values()) PostgresAccountRepository.save(connection, account);
    }
}
