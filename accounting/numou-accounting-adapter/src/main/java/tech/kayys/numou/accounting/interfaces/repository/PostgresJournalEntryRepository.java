package tech.kayys.numou.accounting.interfaces.repository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.domain.dimension.DimensionValue;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.islamic.ShariaContractType;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.valueobject.Currency;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Durable, tenant/ledger-scoped journal aggregate persistence.
 *
 * <p>Header and lines are written in one JDBC transaction. Existing posted or
 * reversed entries cannot be overwritten: only a DRAFT row may be updated.
 * The repository deliberately does not publish domain events; transactional
 * outbox coordination belongs to the application posting use case.</p>
 */
@ApplicationScoped
public final class PostgresJournalEntryRepository implements JournalEntryRepository {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<DimensionValue>> DIMENSIONS = new TypeReference<>() {};

    private static final String HEADER_SELECT = """
            SELECT id, tenant_id, ledger_id, entry_number, entry_date, description, status,
                   sharia_contract_type, created_by, submitted_by, approved_by, posted_by,
                   reversal_of_entry_id, reversal_date, reversed_by
              FROM accounting.journal_entry
            """;

    private static final String UPSERT_HEADER = """
            INSERT INTO accounting.journal_entry
                (id, tenant_id, ledger_id, entry_number, entry_date, description, status,
                 sharia_contract_type, created_by, submitted_by, approved_by, posted_by,
                 reversal_of_entry_id, reversal_date, reversed_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                entry_number = EXCLUDED.entry_number,
                entry_date = EXCLUDED.entry_date,
                description = EXCLUDED.description,
                status = EXCLUDED.status,
                sharia_contract_type = EXCLUDED.sharia_contract_type,
                created_by = EXCLUDED.created_by,
                submitted_by = EXCLUDED.submitted_by,
                approved_by = EXCLUDED.approved_by,
                posted_by = EXCLUDED.posted_by,
                reversal_of_entry_id = EXCLUDED.reversal_of_entry_id,
                reversal_date = EXCLUDED.reversal_date,
                reversed_by = EXCLUDED.reversed_by
            WHERE journal_entry.tenant_id = EXCLUDED.tenant_id
              AND journal_entry.ledger_id = EXCLUDED.ledger_id
              AND journal_entry.status = 'DRAFT'
            """;

    private static final String UPDATE_REVERSAL = """
            UPDATE accounting.journal_entry
               SET status = 'REVERSED',
                   reversal_of_entry_id = ?,
                   reversal_date = ?,
                   reversed_by = ?
             WHERE id = ? AND tenant_id = ? AND ledger_id = ? AND status = 'POSTED'
            """;

    private static final String SELECT_STATUS_FOR_UPDATE = """
            SELECT status FROM accounting.journal_entry
             WHERE id = ? AND tenant_id = ? AND ledger_id = ?
             FOR UPDATE
            """;

    private static final String INSERT_LINE = """
            INSERT INTO accounting.journal_line
                (journal_id, tenant_id, ledger_id, account_id, debit_amount, credit_amount,
                 currency, description, sharia_contract, dimensions,
                 base_debit_amount, base_credit_amount, base_currency)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
            """;

    private final DataSource dataSource;

    @Inject
    public PostgresJournalEntryRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Uni<Optional<JournalEntry>> findById(TenantRef tenantId, LedgerId ledgerId, JournalEntryId id) {
        requireScope(tenantId, ledgerId);
        Objects.requireNonNull(id, "id");
        return Uni.createFrom().item(() -> queryOne(tenantId, ledgerId, id))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<List<JournalEntry>> findAll(TenantRef tenantId, LedgerId ledgerId) {
        requireScope(tenantId, ledgerId);
        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         HEADER_SELECT + " WHERE tenant_id = ? AND ledger_id = ? ORDER BY entry_date, id")) {
                statement.setString(1, tenantId.value());
                statement.setString(2, ledgerId.value());
                try (ResultSet rows = statement.executeQuery()) {
                    List<JournalEntry> entries = new ArrayList<>();
                    while (rows.next()) entries.add(readAggregate(connection, rows));
                    return List.copyOf(entries);
                }
            } catch (SQLException exception) {
                throw storageFailure("list journal entries", tenantId, ledgerId, exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    @Deprecated(forRemoval = true)
    public Uni<Optional<JournalEntry>> findById(JournalEntryId id) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped journal lookup is disabled for PostgreSQL persistence"));
    }

    @Override
    @Deprecated(forRemoval = true)
    public Uni<List<JournalEntry>> findAll() {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped journal listing is disabled for PostgreSQL persistence"));
    }

    @Override
    public Uni<Void> save(JournalEntry entry) {
        Objects.requireNonNull(entry, "entry");
        requireScope(entry.tenantId(), entry.ledgerId());
        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection()) {
                boolean previousAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    String existingStatus = findStatusForUpdate(connection, entry);
                    if ("POSTED".equals(existingStatus) && entry.getStatus() == JournalEntry.EntryStatus.REVERSED) {
                        updateReversal(connection, entry);
                    } else {
                        int affected = writeHeader(connection, entry);
                        if (affected != 1) {
                            throw new IllegalStateException(
                                    "Journal entry ID is owned by another scope or the entry is immutable: " + entry.id());
                        }
                        if (existingStatus == null || "DRAFT".equals(existingStatus)) {
                            try (PreparedStatement delete = connection.prepareStatement(
                                    "DELETE FROM accounting.journal_line WHERE tenant_id = ? AND ledger_id = ? AND journal_id = ?")) {
                                delete.setString(1, entry.tenantId().value());
                                delete.setString(2, entry.ledgerId().value());
                                delete.setString(3, entry.id().value().toString());
                                delete.executeUpdate();
                            }
                            writeLines(connection, entry);
                        }
                    }
                    connection.commit();
                    return (Void) null;
                } catch (Exception exception) {
                    connection.rollback();
                    if (exception instanceof RuntimeException runtime) throw runtime;
                    throw new IllegalStateException("Unable to persist journal entry " + entry.id(), exception);
                } finally {
                    connection.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException exception) {
                throw storageFailure("save journal entry " + entry.id(), entry.tenantId(), entry.ledgerId(), exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    static void saveWithinTransaction(Connection connection, JournalEntry entry) throws SQLException {
        String existingStatus = findStatusForUpdate(connection, entry);
        if ("POSTED".equals(existingStatus) && entry.getStatus() == JournalEntry.EntryStatus.REVERSED) {
            updateReversal(connection, entry);
            return;
        }
        int affected = writeHeader(connection, entry);
        if (affected != 1) {
            throw new IllegalStateException(
                    "Journal entry ID is owned by another scope or the entry is immutable: " + entry.id());
        }
        if (existingStatus == null || "DRAFT".equals(existingStatus)) {
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM accounting.journal_line WHERE tenant_id = ? AND ledger_id = ? AND journal_id = ?")) {
                delete.setString(1, entry.tenantId().value());
                delete.setString(2, entry.ledgerId().value());
                delete.setString(3, entry.id().value().toString());
                delete.executeUpdate();
            }
            writeLines(connection, entry);
        }
    }

    private Optional<JournalEntry> queryOne(TenantRef tenantId, LedgerId ledgerId, JournalEntryId id) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     HEADER_SELECT + " WHERE tenant_id = ? AND ledger_id = ? AND id = ?")) {
            statement.setString(1, tenantId.value());
            statement.setString(2, ledgerId.value());
            statement.setString(3, id.value().toString());
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? Optional.of(readAggregate(connection, row)) : Optional.empty();
            }
        } catch (SQLException exception) {
            throw storageFailure("load journal entry " + id, tenantId, ledgerId, exception);
        }
    }

    private static JournalEntry readAggregate(Connection connection, ResultSet row) throws SQLException {
        String id = row.getString("id");
        TenantRef tenant = TenantRef.of(row.getString("tenant_id"));
        LedgerId ledger = LedgerId.of(row.getString("ledger_id"));
        List<JournalEntry.JournalLine> lines = readLines(connection, tenant, ledger, id);
        String reversalId = row.getString("reversal_of_entry_id");
        Timestamp reversalDate = row.getTimestamp("reversal_date");
        return JournalEntry.reconstitute(
                JournalEntryId.of(id), tenant, ledger,
                row.getString("entry_number"), row.getTimestamp("entry_date").toInstant(),
                row.getString("description"), JournalEntry.EntryStatus.valueOf(row.getString("status")),
                ShariaContractType.valueOf(Optional.ofNullable(row.getString("sharia_contract_type")).orElse("NONE")),
                row.getString("created_by"), row.getString("submitted_by"), row.getString("approved_by"),
                row.getString("posted_by"), reversalId == null ? null : JournalEntryId.of(reversalId),
                reversalDate == null ? null : reversalDate.toInstant(), row.getString("reversed_by"), lines);
    }

    private static List<JournalEntry.JournalLine> readLines(
            Connection connection, TenantRef tenant, LedgerId ledger, String journalId) throws SQLException {
        String sql = """
                SELECT account_id, debit_amount, credit_amount, currency, description, sharia_contract,
                       dimensions::text AS dimensions, base_debit_amount, base_credit_amount, base_currency
                  FROM accounting.journal_line
                 WHERE tenant_id = ? AND ledger_id = ? AND journal_id = ?
                 ORDER BY id
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            statement.setString(3, journalId);
            try (ResultSet rows = statement.executeQuery()) {
                List<JournalEntry.JournalLine> lines = new ArrayList<>();
                while (rows.next()) {
                    Currency currency = Currency.of(rows.getString("currency"));
                    Currency baseCurrency = Currency.of(rows.getString("base_currency"));
                    String dimensionsJson = rows.getString("dimensions");
                    List<DimensionValue> dimensions = dimensionsJson == null || dimensionsJson.isBlank()
                            ? List.of() : JSON.readValue(dimensionsJson, DIMENSIONS);
                    lines.add(new JournalEntry.JournalLine(
                            AccountId.of(rows.getString("account_id")),
                            Money.of(rows.getBigDecimal("debit_amount"), currency),
                            Money.of(rows.getBigDecimal("credit_amount"), currency),
                            rows.getString("description"),
                            ShariaContractType.valueOf(Optional.ofNullable(rows.getString("sharia_contract"))
                                    .orElse("NONE")),
                            Money.of(rows.getBigDecimal("base_debit_amount"), baseCurrency),
                            Money.of(rows.getBigDecimal("base_credit_amount"), baseCurrency),
                            List.copyOf(dimensions)));
                }
                return List.copyOf(lines);
            }
        }
    }

    static int writeHeader(Connection connection, JournalEntry entry) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(UPSERT_HEADER)) {
            statement.setString(1, entry.id().value().toString());
            statement.setString(2, entry.tenantId().value());
            statement.setString(3, entry.ledgerId().value());
            statement.setString(4, entry.getEntryNumber());
            statement.setTimestamp(5, Timestamp.from(entry.getEntryDate()));
            statement.setString(6, entry.getDescription());
            statement.setString(7, entry.getStatus().name());
            statement.setString(8, entry.getShariaContractType().name());
            statement.setString(9, entry.getCreatedBy());
            statement.setString(10, entry.getSubmittedBy());
            statement.setString(11, entry.getApprovedBy());
            statement.setString(12, entry.getPostedBy());
            if (entry.getReversalOfEntryId() == null) statement.setNull(13, Types.VARCHAR);
            else statement.setString(13, entry.getReversalOfEntryId().value().toString());
            if (entry.getReversalDate() == null) statement.setNull(14, Types.TIMESTAMP_WITH_TIMEZONE);
            else statement.setTimestamp(14, Timestamp.from(entry.getReversalDate()));
            statement.setString(15, entry.getReversedBy());
            return statement.executeUpdate();
        }
    }

    static void writeLines(Connection connection, JournalEntry entry) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT_LINE)) {
            for (JournalEntry.JournalLine line : entry.getLines()) {
                statement.setString(1, entry.id().value().toString());
                statement.setString(2, entry.tenantId().value());
                statement.setString(3, entry.ledgerId().value());
                statement.setString(4, line.accountId().value().toString());
                statement.setBigDecimal(5, line.debit().amount());
                statement.setBigDecimal(6, line.credit().amount());
                statement.setString(7, line.debit().currency().code());
                statement.setString(8, line.description());
                statement.setString(9, line.contractType() == null ? "NONE" : line.contractType().name());
                try {
                    statement.setString(10, JSON.writeValueAsString(
                            line.dimensions() == null ? List.of() : line.dimensions()));
                } catch (tools.jackson.core.JacksonException exception) {
                    throw new SQLException("Unable to serialize journal line dimensions", exception);
                }
                statement.setBigDecimal(11, line.baseDebit().amount());
                statement.setBigDecimal(12, line.baseCredit().amount());
                statement.setString(13, line.baseDebit().currency().code());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    static String findStatusForUpdate(Connection connection, JournalEntry entry) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_STATUS_FOR_UPDATE)) {
            statement.setString(1, entry.id().value().toString());
            statement.setString(2, entry.tenantId().value());
            statement.setString(3, entry.ledgerId().value());
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? row.getString("status") : null;
            }
        }
    }

    static void updateReversal(Connection connection, JournalEntry entry) throws SQLException {
        if (entry.getReversalOfEntryId() == null || entry.getReversalDate() == null
                || entry.getReversedBy() == null || entry.getReversedBy().isBlank()) {
            throw new IllegalStateException("A reversed journal entry requires reversal reference, date and actor");
        }
        try (PreparedStatement statement = connection.prepareStatement(UPDATE_REVERSAL)) {
            statement.setString(1, entry.getReversalOfEntryId().value().toString());
            statement.setTimestamp(2, Timestamp.from(entry.getReversalDate()));
            statement.setString(3, entry.getReversedBy());
            statement.setString(4, entry.id().value().toString());
            statement.setString(5, entry.tenantId().value());
            statement.setString(6, entry.ledgerId().value());
            if (statement.executeUpdate() != 1) {
                throw new IllegalStateException("Posted journal entry could not be transitioned to reversed: "
                        + entry.id());
            }
        }
    }

    private static void requireScope(TenantRef tenant, LedgerId ledger) {
        Objects.requireNonNull(tenant, "tenantId is required");
        Objects.requireNonNull(ledger, "ledgerId is required");
    }

    private static IllegalStateException storageFailure(
            String operation, TenantRef tenant, LedgerId ledger, SQLException cause) {
        return new IllegalStateException("Unable to " + operation + " for tenant "
                + tenant.value() + " and ledger " + ledger.value(), cause);
    }
}
