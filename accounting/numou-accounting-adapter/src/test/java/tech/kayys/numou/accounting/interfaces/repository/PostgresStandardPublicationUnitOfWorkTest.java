package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.postgresql.ds.PGSimpleDataSource;
import tech.kayys.numou.accounting.application.port.StandardPublicationUnitOfWork;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class PostgresStandardPublicationUnitOfWorkTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("numou_finance")
            .withUsername("numou")
            .withPassword("numou");

    private DataSource dataSource;
    private PostgresStandardPublicationUnitOfWork unitOfWork;

    @BeforeEach
    void setUp() throws Exception {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        dataSource = source;
        unitOfWork = new PostgresStandardPublicationUnitOfWork(dataSource);
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA IF EXISTS accounting CASCADE");
            s.execute("CREATE SCHEMA accounting");
            s.execute("""
                    CREATE TABLE accounting.accounting_standard_release (
                      version_id VARCHAR(160) PRIMARY KEY, standard_id VARCHAR(160) NOT NULL,
                      identifier VARCHAR(80) NOT NULL, framework VARCHAR(40) NOT NULL,
                      title VARCHAR(500) NOT NULL, published_on DATE NOT NULL, effective_from DATE NOT NULL,
                      effective_until_exclusive DATE, early_adoption_from DATE, source_uri TEXT NOT NULL,
                      source_revision VARCHAR(160) NOT NULL, metadata_sha256 CHAR(64) NOT NULL,
                      registered_by VARCHAR(256) NOT NULL
                    )
                    """);
            s.execute("""
                    CREATE TABLE accounting.accounting_standard_release_event (
                      version_id VARCHAR(160) NOT NULL REFERENCES accounting.accounting_standard_release(version_id),
                      sequence BIGINT NOT NULL, event_type VARCHAR(16) NOT NULL,
                      actor_principal_id VARCHAR(256) NOT NULL, occurred_at TIMESTAMPTZ NOT NULL,
                      reason VARCHAR(1000), PRIMARY KEY(version_id, sequence)
                    )
                    """);
            s.execute("""
                    CREATE TABLE accounting.audit_record (
                      id VARCHAR(64) PRIMARY KEY, action VARCHAR(64) NOT NULL, actor VARCHAR(128) NOT NULL,
                      tenant_id VARCHAR(64) NOT NULL, correlation_id VARCHAR(128),
                      occurred_at TIMESTAMPTZ NOT NULL, target VARCHAR(256) NOT NULL,
                      outcome VARCHAR(32) NOT NULL, details TEXT
                    )
                    """);
            s.execute("""
                    CREATE TABLE accounting.outbox_event (
                      id UUID PRIMARY KEY, aggregate_type VARCHAR(128) NOT NULL,
                      aggregate_id VARCHAR(128) NOT NULL, event_type VARCHAR(256) NOT NULL,
                      tenant_id VARCHAR(64) NOT NULL, ledger_id VARCHAR(64) NOT NULL,
                      payload JSONB NOT NULL, created_at TIMESTAMPTZ NOT NULL
                    )
                    """);
        }
    }

    @Test
    void registrationAndTransitionPersistLifecycleAuditAndGlobalOutboxAtomically() throws Exception {
        register("psak-118-historical");
        transition("psak-118-historical", "ISSUED", "reviewer-a");

        assertEquals(2, count("accounting_standard_release_event"));
        assertEquals(2, count("audit_record"));
        assertEquals(2, count("outbox_event"));
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT tenant_id, ledger_id FROM accounting.outbox_event")) {
            while (rs.next()) {
                assertEquals("system", rs.getString(1));
                assertEquals("reference-data", rs.getString(2));
            }
        }
    }

    @Test
    void rejectsInvalidTransitionWithoutWritingAnySideEffects() throws Exception {
        register("psak-invalid");
        assertThrows(RuntimeException.class,
                () -> transition("psak-invalid", "EFFECTIVE", "reviewer-a"));
        assertCounts(1, 1, 1);
    }

    @Test
    void rejectsRegistrantAsApproverUsingPersistedRegistrant() throws Exception {
        register("psak-separation");
        assertThrows(RuntimeException.class,
                () -> transition("psak-separation", "ISSUED", "registrar"));
        assertCounts(1, 1, 1);
    }

    @Test
    void rollsBackLifecycleAndAuditWhenOutboxInsertFails() throws Exception {
        register("psak-rollback");
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("""
                    CREATE FUNCTION accounting.reject_standard_outbox() RETURNS trigger
                    LANGUAGE plpgsql AS $$
                    BEGIN
                      IF NEW.event_type = 'ACCOUNTING_STANDARD_ISSUED' THEN
                        RAISE EXCEPTION 'simulated outbox failure';
                      END IF;
                      RETURN NEW;
                    END;
                    $$
                    """);
            s.execute("""
                    CREATE TRIGGER reject_standard_outbox BEFORE INSERT ON accounting.outbox_event
                    FOR EACH ROW EXECUTE FUNCTION accounting.reject_standard_outbox()
                    """);
        }

        assertThrows(RuntimeException.class,
                () -> transition("psak-rollback", "ISSUED", "reviewer-a"));
        assertCounts(1, 1, 1);
    }

    @Test
    void concurrentDuplicateTransitionsSerializeAndOnlyOneCanAdvanceLifecycle() throws Exception {
        register("psak-concurrent");
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(
                () -> attemptTransition("psak-concurrent", "reviewer-a"));
        CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(
                () -> attemptTransition("psak-concurrent", "reviewer-b"));

        assertNotEquals(first.get(), second.get(), "exactly one concurrent ISSUED transition must win");
        assertCounts(2, 2, 2);
    }

    private void register(String versionId) {
        unitOfWork.register(new StandardPublicationUnitOfWork.Registration(
                versionId, "PSAK-118", "PSAK 118", "SAK_INDONESIA", "Presentation and Disclosure",
                "2025-05-28", "2027-01-01", null, null,
                "https://www.iaiglobal.or.id/", "IAI-2025-05", "a".repeat(64),
                "registrar", "evidence:iai:psak-118", "{\"versionId\":\"" + versionId + "\"}",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID().toString()))
                .await().indefinitely();
    }

    private void transition(String versionId, String event, String actor) {
        unitOfWork.transition(new StandardPublicationUnitOfWork.Transition(
                versionId, event, actor, "Reviewed against authoritative release",
                "evidence:review:" + versionId, "{\"event\":\"" + event + "\"}",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID().toString()))
                .await().indefinitely();
    }

    private boolean attemptTransition(String versionId, String actor) {
        try {
            transition(versionId, "ISSUED", actor);
            return true;
        } catch (RuntimeException expected) {
            return false;
        }
    }

    private int count(String table) throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM accounting." + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void assertCounts(int lifecycle, int audit, int outbox) throws Exception {
        assertEquals(lifecycle, count("accounting_standard_release_event"));
        assertEquals(audit, count("audit_record"));
        assertEquals(outbox, count("outbox_event"));
    }
}
