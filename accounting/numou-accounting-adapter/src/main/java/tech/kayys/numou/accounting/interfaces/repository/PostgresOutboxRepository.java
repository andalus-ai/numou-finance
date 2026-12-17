package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.outbox.OutboxRepository;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable PostgreSQL implementation of the accounting outbox port.
 *
 * <p>All blocking JDBC work is moved to the Mutiny worker pool. Event ownership
 * is mandatory because the accounting outbox is tenant- and ledger-scoped.
 * Dispatch leasing/claiming is deliberately not simulated by this adapter:
 * the current port exposes read-and-mark operations only.</p>
 */
@ApplicationScoped
public final class PostgresOutboxRepository implements OutboxRepository {

    private static final String INSERT = """
            INSERT INTO accounting.outbox_event
                (id, aggregate_type, aggregate_id, event_type, tenant_id, ledger_id,
                 payload, created_at, processed_at)
            VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
            ON CONFLICT (id) DO NOTHING
            """;

    private static final String SELECT_UNPROCESSED = """
            SELECT id, aggregate_type, aggregate_id, event_type, tenant_id, ledger_id,
                   payload::text AS payload, created_at, processed_at
              FROM accounting.outbox_event
             WHERE processed_at IS NULL
             ORDER BY created_at, id
             LIMIT ?
            """;

    private final DataSource dataSource;

    @Inject
    public PostgresOutboxRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    static void save(Connection connection, OutboxEvent event) throws SQLException {
        Objects.requireNonNull(event, "event");
        TenantRef tenantId = Objects.requireNonNull(event.tenantId(), "outbox event tenantId is required");
        LedgerId ledgerId = Objects.requireNonNull(event.ledgerId(), "outbox event ledgerId is required");
        Objects.requireNonNull(event.payload(), "outbox event payload is required");
        try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            statement.setObject(1, event.id());
            statement.setString(2, event.aggregateType());
            statement.setString(3, event.aggregateId());
            statement.setString(4, event.eventType());
            statement.setString(5, tenantId.value());
            statement.setString(6, ledgerId.value());
            statement.setString(7, event.payload());
            statement.setTimestamp(8, Timestamp.from(event.createdAt()));
            if (event.processedAt() == null) statement.setTimestamp(9, null);
            else statement.setTimestamp(9, Timestamp.from(event.processedAt()));
            statement.executeUpdate();
        }
    }

    @Override
    public Uni<Void> save(OutboxEvent event) {
        Objects.requireNonNull(event, "event");
        TenantRef tenantId = Objects.requireNonNull(event.tenantId(),
                "outbox event tenantId is required");
        LedgerId ledgerId = Objects.requireNonNull(event.ledgerId(),
                "outbox event ledgerId is required");
        Objects.requireNonNull(event.payload(), "outbox event payload is required");

        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(INSERT)) {
                statement.setObject(1, event.id());
                statement.setString(2, event.aggregateType());
                statement.setString(3, event.aggregateId());
                statement.setString(4, event.eventType());
                statement.setString(5, tenantId.value());
                statement.setString(6, ledgerId.value());
                statement.setString(7, event.payload());
                statement.setTimestamp(8, Timestamp.from(event.createdAt()));
                if (event.processedAt() == null) {
                    statement.setTimestamp(9, null);
                } else {
                    statement.setTimestamp(9, Timestamp.from(event.processedAt()));
                }
                statement.executeUpdate();
                return (Void) null;
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to persist accounting outbox event "
                        + event.id(), exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<List<OutboxEvent>> findUnprocessed(int limit) {
        if (limit <= 0) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("limit must be greater than zero"));
        }

        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(SELECT_UNPROCESSED)) {
                statement.setInt(1, limit);
                try (ResultSet rows = statement.executeQuery()) {
                    List<OutboxEvent> events = new ArrayList<>();
                    while (rows.next()) {
                        Timestamp processedAt = rows.getTimestamp("processed_at");
                        events.add(new OutboxEvent(
                                rows.getObject("id", UUID.class),
                                rows.getString("aggregate_type"),
                                rows.getString("aggregate_id"),
                                rows.getString("event_type"),
                                TenantRef.of(rows.getString("tenant_id")),
                                LedgerId.of(rows.getString("ledger_id")),
                                rows.getString("payload"),
                                rows.getTimestamp("created_at").toInstant(),
                                processedAt == null ? null : processedAt.toInstant()));
                    }
                    return List.copyOf(events);
                }
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to read pending accounting outbox events",
                        exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    @Override
    public Uni<Void> markProcessed(UUID id) {
        Objects.requireNonNull(id, "id");
        return Uni.createFrom().item(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         UPDATE accounting.outbox_event
                            SET processed_at = COALESCE(processed_at, NOW())
                          WHERE id = ?
                         """)) {
                statement.setObject(1, id);
                statement.executeUpdate();
                return (Void) null;
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to mark accounting outbox event processed "
                        + id, exception);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }
}
