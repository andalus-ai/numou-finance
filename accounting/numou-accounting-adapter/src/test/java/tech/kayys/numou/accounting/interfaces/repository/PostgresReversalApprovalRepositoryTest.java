package tech.kayys.numou.accounting.interfaces.repository;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresReversalApprovalRepositoryTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    static PostgresReversalApprovalRepository repository;

    @BeforeAll
    static void migrate() {
        dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        org.flywaydb.core.Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("filesystem:src/main/resources/db/migration")
                .schemas("accounting")
                .defaultSchema("accounting")
                .load().migrate();
        repository = new PostgresReversalApprovalRepository(dataSource);
    }

    @Test
    void createIsTenantLedgerScopedAndExactReplayReturnsCanonicalRequest() throws Exception {
        TenantRef tenant = TenantRef.of("approval-" + UUID.randomUUID());
        LedgerId ledger = LedgerId.of("primary");
        JournalEntryId originalId = seedOriginal(tenant, ledger);
        ReversalApproval first = request(tenant, ledger, originalId, "requester-a");
        var created = repository.create(first, "request-1", "a".repeat(64)).await().indefinitely();

        ReversalApproval retry = request(tenant, ledger, originalId, "requester-a");
        var replay = repository.create(retry, "request-1", "a".repeat(64)).await().indefinitely();

        assertEquals(first.id(), created.approval().id());
        assertEquals(first.id(), replay.approval().id());
        assertEquals(0, replay.version());
        assertTrue(repository.findById(TenantRef.of("another-tenant"), ledger, first.id())
                .await().indefinitely().isEmpty());
        assertThrows(RuntimeException.class, () -> repository.create(
                retry, "request-1", "b".repeat(64)).await().indefinitely());
    }

    @Test
    void transitionUsesOptimisticVersionAndAppendsImmutableAuditEvidence() throws Exception {
        TenantRef tenant = TenantRef.of("approval-" + UUID.randomUUID());
        LedgerId ledger = LedgerId.of("primary");
        JournalEntryId originalId = seedOriginal(tenant, ledger);
        ReversalApproval approval = request(tenant, ledger, originalId, "requester-b");
        repository.create(approval, "request-2", "c".repeat(64)).await().indefinitely();

        Instant decidedAt = Instant.parse("2026-12-25T10:00:00Z");
        approval.approve("approver-b", decidedAt);
        var updated = repository.update(approval, 0, "approver-b", "reviewed").await().indefinitely();

        assertEquals(1, updated.version());
        assertEquals(ReversalApproval.State.APPROVED, updated.approval().state());
        assertThrows(RuntimeException.class,
                () -> repository.update(approval, 0, "approver-b", "stale").await().indefinitely());

        try (var connection = dataSource.getConnection();
             var count = connection.prepareStatement("""
                 SELECT COUNT(*) FROM accounting.reversal_approval_event
                  WHERE tenant_id = ? AND ledger_id = ? AND approval_id = ?
                 """)) {
            count.setString(1, tenant.value());
            count.setString(2, ledger.value());
            count.setObject(3, approval.id().value());
            try (var rows = count.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(2, rows.getInt(1));
            }
        }

        assertThrows(java.sql.SQLException.class, () -> {
            try (var connection = dataSource.getConnection();
                 var delete = connection.prepareStatement("""
                     DELETE FROM accounting.reversal_approval_event
                      WHERE tenant_id = ? AND ledger_id = ? AND approval_id = ?
                     """)) {
                delete.setString(1, tenant.value());
                delete.setString(2, ledger.value());
                delete.setObject(3, approval.id().value());
                delete.executeUpdate();
            }
        });
    }

    private static ReversalApproval request(
            TenantRef tenant, LedgerId ledger, JournalEntryId originalId, String requester) {
        Instant requestedAt = Instant.parse("2026-12-25T09:00:00Z");
        return ReversalApproval.request(ReversalApprovalId.generate(), tenant, ledger, originalId,
                "d".repeat(64), LocalDate.of(2026, 12, 25), "Correct an erroneous journal",
                requester, "policy-v1", requestedAt, requestedAt.plusSeconds(3600));
    }

    private static JournalEntryId seedOriginal(TenantRef tenant, LedgerId ledger) throws Exception {
        JournalEntryId id = JournalEntryId.generate();
        try (var connection = dataSource.getConnection();
             var insert = connection.prepareStatement("""
                 INSERT INTO accounting.journal_entry
                    (id, tenant_id, ledger_id, entry_number, entry_date, description, status, created_by)
                 VALUES (?, ?, ?, ?, ?, ?, 'POSTED', 'test')
                 """)) {
            insert.setString(1, id.value().toString());
            insert.setString(2, tenant.value());
            insert.setString(3, ledger.value());
            insert.setString(4, "JE-" + UUID.randomUUID());
            insert.setTimestamp(5, java.sql.Timestamp.from(Instant.parse("2026-12-25T08:00:00Z")));
            insert.setString(6, "approval persistence fixture");
            insert.executeUpdate();
        }
        return id;
    }
}
