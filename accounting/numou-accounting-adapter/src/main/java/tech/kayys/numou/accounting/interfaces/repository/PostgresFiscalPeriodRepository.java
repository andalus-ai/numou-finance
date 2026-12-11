package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.FiscalPeriodRepository;
import tech.kayys.numou.accounting.domain.identifier.FiscalPeriodId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FiscalPeriod;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * PostgreSQL fiscal-period persistence. Scope is mandatory on every read and
 * write. The database exclusion constraint is the final concurrency-safe
 * guard against overlapping periods within a tenant and ledger.
 */
@ApplicationScoped
public final class PostgresFiscalPeriodRepository implements FiscalPeriodRepository {

    private static final String SELECT_COLUMNS = """
            SELECT id, tenant_id, ledger_id, period_number, period_name,
                   start_date, end_date, status
              FROM accounting.fiscal_period
            """;

    private static final String INSERT_OR_UPDATE_STATUS = """
            INSERT INTO accounting.fiscal_period
                (id, tenant_id, ledger_id, period_number, period_name, start_date, end_date, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, updated_at = NOW()
            WHERE fiscal_period.tenant_id = EXCLUDED.tenant_id
              AND fiscal_period.ledger_id = EXCLUDED.ledger_id
              AND fiscal_period.period_number = EXCLUDED.period_number
              AND fiscal_period.period_name = EXCLUDED.period_name
              AND fiscal_period.start_date = EXCLUDED.start_date
              AND fiscal_period.end_date = EXCLUDED.end_date
              AND (fiscal_period.status <> 'LOCKED' OR fiscal_period.status = EXCLUDED.status)
            """;

    private static final String SELECT_FOR_UPDATE = """
            SELECT period_number, period_name, start_date, end_date, status
              FROM accounting.fiscal_period
             WHERE tenant_id = ? AND ledger_id = ? AND id = ?
             FOR UPDATE
            """;

    private final DataSource dataSource;

    @Inject
    public PostgresFiscalPeriodRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Uni<Optional<FiscalPeriod>> findById(TenantRef tenantId, LedgerId ledgerId, FiscalPeriodId id) {
        requireScope(tenantId, ledgerId);
        Objects.requireNonNull(id, "id");
        return Uni.createFrom().item(() -> queryOne(
                SELECT_COLUMNS + " WHERE tenant_id = ? AND ledger_id = ? AND id = ?",
                statement -> {
                    statement.setString(1, tenantId.value());
                    statement.setString(2, ledgerId.value());
                    statement.setString(3, id.value().toString());
                })).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<Optional<FiscalPeriod>> findActivePeriod(TenantRef tenantId, LedgerId ledgerId,
            java.time.LocalDate date) {
        requireScope(tenantId, ledgerId);
        Objects.requireNonNull(date, "date");
        return Uni.createFrom().item(() -> queryOne(
                SELECT_COLUMNS + " WHERE tenant_id = ? AND ledger_id = ? AND start_date <= ? AND end_date >= ?"
                        + " ORDER BY start_date DESC LIMIT 1",
                statement -> {
                    statement.setString(1, tenantId.value());
                    statement.setString(2, ledgerId.value());
                    statement.setObject(3, date);
                    statement.setObject(4, date);
                })).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<List<FiscalPeriod>> findAll(TenantRef tenantId, LedgerId ledgerId) {
        requireScope(tenantId, ledgerId);
        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         SELECT_COLUMNS + " WHERE tenant_id = ? AND ledger_id = ? ORDER BY start_date, id")) {
                statement.setString(1, tenantId.value());
                statement.setString(2, ledgerId.value());
                try (ResultSet rows = statement.executeQuery()) {
                    List<FiscalPeriod> periods = new ArrayList<>();
                    while (rows.next()) periods.add(read(rows));
                    return List.copyOf(periods);
                }
            } catch (SQLException exception) {
                throw storageFailure("list fiscal periods", tenantId, ledgerId, exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    @Deprecated(forRemoval = true)
    public Uni<Optional<FiscalPeriod>> findById(FiscalPeriodId id) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped fiscal period lookup is disabled for PostgreSQL persistence"));
    }

    @Override
    @Deprecated(forRemoval = true)
    public Uni<Optional<FiscalPeriod>> findActivePeriod(java.time.LocalDate date) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped active fiscal period lookup is disabled for PostgreSQL persistence"));
    }

    @Override
    @Deprecated(forRemoval = true)
    public Uni<List<FiscalPeriod>> findAll() {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Unscoped fiscal period listing is disabled for PostgreSQL persistence"));
    }

    @Override
    public Uni<Void> save(FiscalPeriod period) {
        Objects.requireNonNull(period, "period");
        requireScope(period.getTenantId(), period.getLedgerId());
        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection()) {
                boolean previousAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    ExistingPeriod existing = findForUpdate(connection, period);
                    if (existing != null) {
                        requireSameDefinition(existing, period);
                        if ("LOCKED".equals(existing.status()) && period.getStatus() != FiscalPeriod.PeriodStatus.LOCKED) {
                            throw new IllegalStateException("Locked fiscal period cannot be changed");
                        }
                    }
                    int affected;
                    try (PreparedStatement statement = connection.prepareStatement(INSERT_OR_UPDATE_STATUS)) {
                        statement.setString(1, period.id().value().toString());
                        statement.setString(2, period.getTenantId().value());
                        statement.setString(3, period.getLedgerId().value());
                        statement.setInt(4, period.getPeriodNumber());
                        statement.setString(5, period.getPeriodName());
                        statement.setObject(6, period.getStartDate());
                        statement.setObject(7, period.getEndDate());
                        statement.setString(8, period.getStatus().name());
                        affected = statement.executeUpdate();
                    }
                    if (affected != 1) {
                        throw new IllegalStateException(
                                "Fiscal period ID is owned by another scope or its definition is immutable: "
                                        + period.id());
                    }
                    connection.commit();
                    return (Void) null;
                } catch (Exception exception) {
                    connection.rollback();
                    if (exception instanceof RuntimeException runtime) throw runtime;
                    throw new IllegalStateException("Unable to persist fiscal period " + period.id(), exception);
                } finally {
                    connection.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException exception) {
                throw storageFailure("save fiscal period " + period.id(),
                        period.getTenantId(), period.getLedgerId(), exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private Optional<FiscalPeriod> queryOne(String sql, StatementBinder binder) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? Optional.of(read(row)) : Optional.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to load scoped fiscal period", exception);
        }
    }

    private static ExistingPeriod findForUpdate(Connection connection, FiscalPeriod period) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_FOR_UPDATE)) {
            statement.setString(1, period.getTenantId().value());
            statement.setString(2, period.getLedgerId().value());
            statement.setString(3, period.id().value().toString());
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? new ExistingPeriod(row.getInt("period_number"), row.getString("period_name"),
                        row.getObject("start_date", java.time.LocalDate.class),
                        row.getObject("end_date", java.time.LocalDate.class), row.getString("status")) : null;
            }
        }
    }

    private static void requireSameDefinition(ExistingPeriod existing, FiscalPeriod period) {
        if (existing.periodNumber() != period.getPeriodNumber()
                || !existing.periodName().equals(period.getPeriodName())
                || !existing.startDate().equals(period.getStartDate())
                || !existing.endDate().equals(period.getEndDate())) {
            throw new IllegalStateException("Fiscal period definition cannot be changed after creation");
        }
    }

    private static FiscalPeriod read(ResultSet row) throws SQLException {
        return FiscalPeriod.reconstitute(
                FiscalPeriodId.of(row.getString("id")),
                TenantRef.of(row.getString("tenant_id")),
                LedgerId.of(row.getString("ledger_id")),
                row.getInt("period_number"),
                row.getString("period_name"),
                row.getObject("start_date", java.time.LocalDate.class),
                row.getObject("end_date", java.time.LocalDate.class),
                FiscalPeriod.PeriodStatus.valueOf(row.getString("status")));
    }

    private static void requireScope(TenantRef tenantId, LedgerId ledgerId) {
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(ledgerId, "ledgerId is required");
    }

    private static IllegalStateException storageFailure(
            String operation, TenantRef tenantId, LedgerId ledgerId, SQLException cause) {
        return new IllegalStateException("Unable to " + operation + " for tenant "
                + tenantId.value() + " and ledger " + ledgerId.value(), cause);
    }

    @FunctionalInterface
    private interface StatementBinder {
        void bind(PreparedStatement statement) throws SQLException;
    }

    private record ExistingPeriod(int periodNumber, String periodName,
            java.time.LocalDate startDate, java.time.LocalDate endDate, String status) {}
}
