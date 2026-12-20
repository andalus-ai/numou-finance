package tech.kayys.numou.accounting.interfaces.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.service.AccountingComplianceEngine;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.Account;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.valueobject.AccountStatus;
import tech.kayys.numou.accounting.domain.valueobject.AccountType;
import tech.kayys.numou.foundation.domain.valueobject.Currency;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresJournalPostingUnitOfWorkTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    PostgresAccountRepository accounts;
    PostgresJournalEntryRepository journals;
    PostgresJournalPostingUnitOfWork unitOfWork;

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
        accounts = new PostgresAccountRepository(dataSource);
        journals = new PostgresJournalEntryRepository(dataSource);
        unitOfWork = new PostgresJournalPostingUnitOfWork(dataSource, new AccountingComplianceEngine());
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("TRUNCATE TABLE accounting.journal_line, accounting.journal_entry, "
                    + "accounting.outbox_event, accounting.journal_posting_idempotency, accounting.chart_of_accounts CASCADE");
        }
    }

    @Test
    void commitsAccountBalancesJournalAndOutboxTogether() {
        TenantRef tenant = TenantRef.of("tenant-posting");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry entry = postedEntry(tenant, ledger, cash.id(), revenue.id());
        OutboxEvent event = OutboxEvent.of("JournalEntry", entry.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "{\"eventType\":\"JournalEntryPosted\"}");

        assertEquals(entry.id(), unitOfWork.commit(entry, List.of(event), "invoice", "invoice-100").await().indefinitely());
        assertEquals(entry.id(), unitOfWork.commit(entry, List.of(event), "invoice", "invoice-100").await().indefinitely());

        assertEquals(0, new BigDecimal("100.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertEquals(0, new BigDecimal("100.00").compareTo(accounts.findById(tenant, ledger, revenue.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertEquals(JournalEntry.EntryStatus.POSTED, journals.findById(tenant, ledger, entry.id())
                .await().indefinitely().orElseThrow().getStatus());
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM accounting.outbox_event WHERE id = ?")) {
            statement.setObject(1, event.id());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1));
            }
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void duplicateSourceDoesNotApplyBalancesTwice() {
        TenantRef tenant = TenantRef.of("tenant-idempotent");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry first = postedEntry(tenant, ledger, cash.id(), revenue.id());
        JournalEntry replay = postedEntry(tenant, ledger, cash.id(), revenue.id());
        OutboxEvent firstEvent = OutboxEvent.of("JournalEntry", first.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "{\"eventType\":\"JournalEntryPosted\"}");
        OutboxEvent replayEvent = OutboxEvent.of("JournalEntry", replay.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "{\"eventType\":\"JournalEntryPosted\"}");
        JournalEntryId original = unitOfWork.commit(first, List.of(firstEvent), "invoice", "invoice-duplicate")
                .await().indefinitely();
        JournalEntryId duplicate = unitOfWork.commit(replay, List.of(replayEvent), "invoice", "invoice-duplicate")
                .await().indefinitely();
        assertEquals(first.id(), original);
        assertEquals(first.id(), duplicate);
        assertEquals(0, new BigDecimal("100.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertTrue(journals.findById(tenant, ledger, replay.id()).await().indefinitely().isEmpty());
    }

    @Test
    void concurrentDuplicateSourceCommitsOnlyOneJournal() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-concurrent-idempotency");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry first = postedEntry(tenant, ledger, cash.id(), revenue.id());
        JournalEntry second = postedEntry(tenant, ledger, cash.id(), revenue.id());
        OutboxEvent firstEvent = OutboxEvent.of("JournalEntry", first.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "{\"eventType\":\"JournalEntryPosted\"}");
        OutboxEvent secondEvent = OutboxEvent.of("JournalEntry", second.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "{\"eventType\":\"JournalEntryPosted\"}");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<JournalEntryId> one = executor.submit(() -> {
                start.await();
                return unitOfWork.commit(first, List.of(firstEvent), "invoice", "invoice-concurrent")
                        .await().indefinitely();
            });
            Future<JournalEntryId> two = executor.submit(() -> {
                start.await();
                return unitOfWork.commit(second, List.of(secondEvent), "invoice", "invoice-concurrent")
                        .await().indefinitely();
            });
            start.countDown();
            JournalEntryId firstResult = one.get(30, TimeUnit.SECONDS);
            JournalEntryId secondResult = two.get(30, TimeUnit.SECONDS);
            assertEquals(firstResult, secondResult);
            assertEquals(0, new BigDecimal("100.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                    .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
            assertEquals(1, countJournalsForTenant(tenant, ledger));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void reversalIsAtomicImmutableAndIdempotent() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-reversal-atomic");
        LedgerId ledger = LedgerId.of("primary");
        java.time.LocalDate accountingDate = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        createOpenPeriod(tenant, ledger, accountingDate);
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-to-reverse").await().indefinitely();
        assertEquals(JournalEntry.EntryStatus.POSTED,
                journals.findById(tenant, ledger, original.id()).await().indefinitely().orElseThrow().getStatus());

        JournalEntry firstReversal = reversalOf(original, accountingDate, "actor", "correction");
        OutboxEvent event = OutboxEvent.of("JournalEntry", firstReversal.id().value().toString(),
                "JournalEntryReversed", tenant, ledger,
                "{\\"schemaVersion\\":1,\\"eventType\\":\\"JournalEntryReversed\\"}");
        JournalEntryId firstId = unitOfWork.reverse(original.id(), firstReversal, List.of(event),
                "journal-reversal", "reverse-original-1").await().indefinitely();

        JournalEntry retry = reversalOf(original, accountingDate, "actor", "correction");
        OutboxEvent retryEvent = OutboxEvent.of("JournalEntry", retry.id().value().toString(),
                "JournalEntryReversed", tenant, ledger,
                "{\\"schemaVersion\\":1,\\"eventType\\":\\"JournalEntryReversed\\"}");
        JournalEntryId replayId = unitOfWork.reverse(original.id(), retry, List.of(retryEvent),
                "journal-reversal", "reverse-original-1").await().indefinitely();

        assertEquals(firstId, replayId, "same source identity must return the canonical reversal ID");
        assertEquals(JournalEntry.EntryStatus.POSTED,
                journals.findById(tenant, ledger, original.id()).await().indefinitely().orElseThrow().getStatus(),
                "the original posted journal must remain immutable");
        JournalEntry persistedReversal = journals.findById(tenant, ledger, firstId).await().indefinitely().orElseThrow();
        assertEquals(original.id(), persistedReversal.getReversalOfEntryId());
        assertEquals(JournalEntry.EntryStatus.POSTED, persistedReversal.getStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, revenue.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));

        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT COUNT(*) FROM accounting.outbox_event
                      WHERE tenant_id = ? AND ledger_id = ? AND event_type = 'JournalEntryReversed'
                     """)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "replay must not publish another reversal event");
            }
        }

        JournalEntry conflictingKey = reversalOf(original, accountingDate, "actor", "correction");
        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original.id(), conflictingKey, List.of(),
                "journal-reversal", "reverse-original-2").await().indefinitely(),
                "a different key cannot create a second full reversal for the same original");
    }

    private void createOpenPeriod(TenantRef tenant, LedgerId ledger, java.time.LocalDate date) throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                     INSERT INTO accounting.fiscal_period
                         (id, tenant_id, ledger_id, period_number, period_name, start_date, end_date, status)
                     VALUES (?, ?, ?, 1, 'Reversal test period', ?, ?, 'OPEN')
                     """)) {
            statement.setString(1, java.util.UUID.randomUUID().toString());
            statement.setString(2, tenant.value());
            statement.setString(3, ledger.value());
            statement.setObject(4, date.withDayOfMonth(1));
            statement.setObject(5, date.withDayOfMonth(date.lengthOfMonth()));
            statement.executeUpdate();
        }
    }

    private static JournalEntry reversalOf(JournalEntry original, java.time.LocalDate date,
                                           String actor, String reason) {
        JournalEntry reversal = original.createStornoReversal(JournalEntryId.generate(),
                "REV-" + java.util.UUID.randomUUID(), date.atStartOfDay().toInstant(java.time.ZoneOffset.UTC),
                actor, reason);
        reversal.post(actor);
        return reversal;
    }

    private int countJournalsForTenant(TenantRef tenant, LedgerId ledger) throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM accounting.journal_entry WHERE tenant_id = ? AND ledger_id = ?")) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    @Test
    void sameSourceWithDifferentPayloadIsRejected() {
        TenantRef tenant = TenantRef.of("tenant-conflict");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry first = postedEntry(tenant, ledger, cash.id(), revenue.id());
        JournalEntry changed = new JournalEntry(JournalEntryId.generate(), tenant, ledger,
                "JE-CONFLICT", Instant.now(), "Different payload for same source");
        Money amount = Money.of(new BigDecimal("200.00"), Currency.IDR());
        changed.addLine(cash.id(), amount, Money.zero(Currency.IDR()), "Cash debit");
        changed.addLine(revenue.id(), Money.zero(Currency.IDR()), amount, "Revenue credit");
        changed.post("integration-test");
        unitOfWork.commit(first, List.of(), "invoice", "invoice-conflict").await().indefinitely();
        assertThrows(RuntimeException.class, () ->
                unitOfWork.commit(changed, List.of(), "invoice", "invoice-conflict").await().indefinitely());
    }

    @Test
    void outboxFailureRollsBackAccountAndJournalWrites() {
        TenantRef tenant = TenantRef.of("tenant-rollback");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry entry = postedEntry(tenant, ledger, cash.id(), revenue.id());
        OutboxEvent invalidJson = OutboxEvent.of("JournalEntry", entry.id().value().toString(),
                "JournalEntryPosted", tenant, ledger, "not-json");

        assertThrows(RuntimeException.class,
                () -> unitOfWork.commit(entry, List.of(invalidJson), "invoice", "invoice-rollback").await().indefinitely());

        assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, revenue.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertTrue(journals.findById(tenant, ledger, entry.id()).await().indefinitely().isEmpty());
    }


    @Test
    void postingWaitsForConcurrentPeriodCloseAndThenRejectsClosedPeriod() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-period-race");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry entry = postedEntry(tenant, ledger, cash.id(), revenue.id());
        java.time.LocalDate date = java.time.LocalDate.ofInstant(entry.getEntryDate(), java.time.ZoneOffset.UTC);
        String periodId = java.util.UUID.randomUUID().toString();

        try (var connection = dataSource.getConnection();
             var insert = connection.prepareStatement("""
                 INSERT INTO accounting.fiscal_period
                     (id, tenant_id, ledger_id, period_number, period_name, start_date, end_date, status)
                 VALUES (?, ?, ?, 1, 'Race period', ?, ?, 'OPEN')
                 """)) {
            insert.setString(1, periodId);
            insert.setString(2, tenant.value());
            insert.setString(3, ledger.value());
            insert.setObject(4, date);
            insert.setObject(5, date);
            insert.executeUpdate();
        }

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (var closer = dataSource.getConnection()) {
            closer.setAutoCommit(false);
            try (var update = closer.prepareStatement("""
                    UPDATE accounting.fiscal_period SET status = 'CLOSED'
                     WHERE tenant_id = ? AND ledger_id = ? AND id = ?
                    """)) {
                update.setString(1, tenant.value());
                update.setString(2, ledger.value());
                update.setString(3, periodId);
                assertEquals(1, update.executeUpdate());
            }

            CountDownLatch started = new CountDownLatch(1);
            Future<JournalEntryId> posting = executor.submit(() -> {
                started.countDown();
                return unitOfWork.commit(entry, List.of(), "invoice", "period-close-race")
                        .await().indefinitely();
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            // The posting transaction must be blocked on the fiscal-period row lock.
            Thread.sleep(200);
            closer.commit();

            assertThrows(Exception.class, () -> posting.get(10, TimeUnit.SECONDS));
            assertTrue(journals.findById(tenant, ledger, entry.id()).await().indefinitely().isEmpty());
            assertEquals(0, new BigDecimal("0.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                    .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
            try (var connection = dataSource.getConnection();
                 var query = connection.prepareStatement("""
                     SELECT COUNT(*) FROM accounting.journal_posting_idempotency
                      WHERE tenant_id = ? AND ledger_id = ? AND source_type = ? AND source_id = ?
                     """)) {
                query.setString(1, tenant.value());
                query.setString(2, ledger.value());
                query.setString(3, "invoice");
                query.setString(4, "period-close-race");
                try (var rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1), "failed posting must roll back its idempotency reservation");
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static Account account(TenantRef tenant, LedgerId ledger, AccountType type, String code) {
        return Account.reconstitute(AccountId.generate(), tenant, ledger, code, code, null,
                type, AccountStatus.ACTIVE, Money.zero(Currency.IDR()), null, true, true);
    }

    private static JournalEntry postedEntry(
            TenantRef tenant, LedgerId ledger, AccountId debitAccount, AccountId creditAccount) {
        JournalEntry entry = new JournalEntry(JournalEntryId.generate(), tenant, ledger,
                "JE-" + System.nanoTime(), Instant.now(), "Atomic posting integration test");
        Money amount = Money.of(new BigDecimal("100.00"), Currency.IDR());
        entry.addLine(debitAccount, amount, Money.zero(Currency.IDR()), "Cash debit");
        entry.addLine(creditAccount, Money.zero(Currency.IDR()), amount, "Revenue credit");
        entry.post("integration-test");
        return entry;
    }
}
