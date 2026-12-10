package tech.kayys.numou.accounting.interfaces.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresOutboxRepositoryTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    PostgresOutboxRepository repository;

    @BeforeAll
    static void migrateSchema() {
        dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("filesystem:src/main/resources/db/migration")
                .schemas("accounting")
                .defaultSchema("accounting")
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() throws Exception {
        repository = new PostgresOutboxRepository(dataSource);
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.executeUpdate("TRUNCATE TABLE accounting.outbox_event");
        }
    }

    @Test
    void persistsAndReadsPendingEventWithTenantAndLedgerScope() throws Exception {
        OutboxEvent event = event("tenant-a", "ledger-a", "{\"journalEntryId\":\"je-1\"}");

        repository.save(event).await().indefinitely();

        var pending = repository.findUnprocessed(10).await().indefinitely();
        assertEquals(1, pending.size());
        assertEquals(event.id(), pending.getFirst().id());
        assertEquals(event.tenantId(), pending.getFirst().tenantId());
        assertEquals(event.ledgerId(), pending.getFirst().ledgerId());
        // PostgreSQL jsonb normalizes insignificant whitespace; compare JSON values, not raw text.
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(mapper.readTree(event.payload()), mapper.readTree(pending.getFirst().payload()));
        assertFalse(pending.getFirst().isProcessed());
    }

    @Test
    void markingProcessedIsIdempotentAndRemovesEventFromPendingRead() {
        OutboxEvent event = event("tenant-a", "ledger-a", "{\"event\":\"posted\"}");
        repository.save(event).await().indefinitely();

        repository.markProcessed(event.id()).await().indefinitely();
        repository.markProcessed(event.id()).await().indefinitely();

        assertTrue(repository.findUnprocessed(10).await().indefinitely().isEmpty());
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT processed_at FROM accounting.outbox_event WHERE id = ?")) {
            statement.setObject(1, event.id());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertNotNull(rows.getTimestamp(1));
            }
        } catch (Exception exception) {
            fail("Unable to verify processed timestamp", exception);
        }
    }

    @Test
    void rejectsInvalidBatchSize() {
        assertThrows(IllegalArgumentException.class,
                () -> repository.findUnprocessed(0).await().indefinitely());
    }

    private static OutboxEvent event(String tenant, String ledger, String payload) {
        return OutboxEvent.of("JournalEntry", "je-1", "JournalEntryPosted",
                TenantRef.of(tenant), LedgerId.of(ledger), payload);
    }
}
