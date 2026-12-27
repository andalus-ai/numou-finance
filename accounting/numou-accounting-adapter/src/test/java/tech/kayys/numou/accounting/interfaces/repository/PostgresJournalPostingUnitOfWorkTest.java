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
import tech.kayys.numou.accounting.domain.reversal.ReversalApproval;
import tech.kayys.numou.accounting.domain.reversal.ReversalApprovalId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.accounting.domain.valueobject.AccountStatus;
import tech.kayys.numou.accounting.domain.valueobject.AccountType;
import tech.kayys.numou.foundation.domain.valueobject.Currency;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
        assertEquals(1, countOutboxEvents(tenant, ledger, "JournalEntryReversed"));
        assertEquals(1, countReversals(tenant, ledger, original.id()));
    }

    @Test
    void reversalOutboxFailureRollsBackAllWrites() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-reversal-rollback");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-before-reversal-rollback").await().indefinitely();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        insertOpenPeriod(tenant, ledger, date);
        JournalEntry reversal = createReversal(original, date, "admin", "Rollback test");
        OutboxEvent invalid = OutboxEvent.of("JournalEntry", reversal.id().value().toString(),
                "JournalEntryReversed", tenant, ledger, "not-json");

        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal, List.of(invalid),
                "reverse-rollback", "b".repeat(64)).await().indefinitely());

        assertEquals(JournalEntry.EntryStatus.POSTED,
                journals.findById(tenant, ledger, original.id()).await().indefinitely().orElseThrow().getStatus());
        assertTrue(journals.findById(tenant, ledger, reversal.id()).await().indefinitely().isEmpty());
        assertEquals(0, countReversals(tenant, ledger, original.id()));
        assertEquals(0, countIdempotency(tenant, ledger, "journal-reversal", "reverse-rollback"));
        assertEquals(0, new BigDecimal("100.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
    }

    @Test
    void reversalWithoutFiscalPeriodIsRejectedAndReservationRollsBack() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-reversal-no-period");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-no-reversal-period").await().indefinitely();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        JournalEntry reversal = createReversal(original, date, "admin", "No fiscal period");

        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal,
                List.of(reversalEvent(tenant, ledger, original.id(), reversal.id())),
                "reverse-no-period", "e".repeat(64)).await().indefinitely());

        assertEquals(JournalEntry.EntryStatus.POSTED,
                journals.findById(tenant, ledger, original.id()).await().indefinitely().orElseThrow().getStatus());
        assertTrue(journals.findById(tenant, ledger, reversal.id()).await().indefinitely().isEmpty());
        assertEquals(0, countIdempotency(tenant, ledger, "journal-reversal", "reverse-no-period"));
        assertEquals(0, countReversals(tenant, ledger, original.id()));
    }

    @Test
    void concurrentDifferentKeysCannotReverseSameOriginalTwice() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-concurrent-reversal");
        LedgerId ledger = LedgerId.of("primary");
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();
        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-concurrent-reversal").await().indefinitely();
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        insertOpenPeriod(tenant, ledger, date);
        JournalEntry first = createReversal(original, date, "admin-a", "Concurrent reversal A");
        JournalEntry second = createReversal(original, date, "admin-b", "Concurrent reversal B");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<JournalEntryId> one = executor.submit((java.util.concurrent.Callable<JournalEntryId>) () -> {
                start.await();
                return unitOfWork.reverse(original, first,
                        List.of(reversalEvent(tenant, ledger, original.id(), first.id())),
                        "reverse-concurrent-a", "c".repeat(64)).await().indefinitely();
            });
            Future<JournalEntryId> two = executor.submit((java.util.concurrent.Callable<JournalEntryId>) () -> {
                start.await();
                return unitOfWork.reverse(original, second,
                        List.of(reversalEvent(tenant, ledger, original.id(), second.id())),
                        "reverse-concurrent-b", "d".repeat(64)).await().indefinitely();
            });
            start.countDown();
            int successes = 0;
            int failures = 0;
            for (Future<JournalEntryId> future : List.of(one, two)) {
                try {
                    assertNotNull(future.get(30, TimeUnit.SECONDS));
                    successes++;
                } catch (java.util.concurrent.ExecutionException expected) {
                    failures++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, failures);
            assertEquals(1, countReversals(tenant, ledger, original.id()));
            assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, cash.id())
                    .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
            assertEquals(0, BigDecimal.ZERO.compareTo(accounts.findById(tenant, ledger, revenue.id())
                    .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        } finally {
            executor.shutdownNow();
        }
    }

    private static JournalEntry createReversal(JournalEntry original, java.time.LocalDate date,
            String actor, String reason) {
        Instant instant = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        JournalEntry reversal = original.createImmutableStornoReversal(
                JournalEntryId.generate(), "REV-" + UUID.randomUUID(), instant, actor, reason);
        reversal.post(actor);
        return reversal;
    }

    private static OutboxEvent reversalEvent(TenantRef tenant, LedgerId ledger,
            JournalEntryId originalId, JournalEntryId reversalId) {
        return OutboxEvent.of("JournalEntry", reversalId.value().toString(), "JournalEntryReversed",
                tenant, ledger, "{\"schemaVersion\":1,\"originalJournalId\":\""
                        + originalId.value() + "\",\"reversalJournalId\":\"" + reversalId.value() + "\"}");
    }

    private void insertOpenPeriod(TenantRef tenant, LedgerId ledger, java.time.LocalDate date) throws Exception {
        try (var connection = dataSource.getConnection();
             var insert = connection.prepareStatement("""
                 INSERT INTO accounting.fiscal_period
                     (id, tenant_id, ledger_id, period_number, period_name, start_date, end_date, status)
                 VALUES (?, ?, ?, 1, 'Reversal period', ?, ?, 'OPEN')
                 """)) {
            insert.setString(1, UUID.randomUUID().toString());
            insert.setString(2, tenant.value());
            insert.setString(3, ledger.value());
            insert.setObject(4, date);
            insert.setObject(5, date);
            insert.executeUpdate();
        }
    }

    private int countReversals(TenantRef tenant, LedgerId ledger, JournalEntryId originalId) throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                 SELECT COUNT(*) FROM accounting.journal_entry
                  WHERE tenant_id = ? AND ledger_id = ? AND reversal_of_entry_id = ?
                 """)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            statement.setString(3, originalId.value().toString());
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    private int countOutboxEvents(TenantRef tenant, LedgerId ledger, String eventType) throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                 SELECT COUNT(*) FROM accounting.outbox_event
                  WHERE tenant_id = ? AND ledger_id = ? AND event_type = ?
                 """)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            statement.setString(3, eventType);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    private int countIdempotency(TenantRef tenant, LedgerId ledger, String sourceType, String sourceId) throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                 SELECT COUNT(*) FROM accounting.journal_posting_idempotency
                  WHERE tenant_id = ? AND ledger_id = ? AND source_type = ? AND source_id = ?
                 """)) {
            statement.setString(1, tenant.value());
            statement.setString(2, ledger.value());
            statement.setString(3, sourceType);
            statement.setString(4, sourceId);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }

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


    @Test
    void approvedReversalConsumesApprovalWithJournalBalancesAndOutboxAtomically() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-approved-reversal");
        LedgerId ledger = LedgerId.of("primary");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        insertOpenPeriod(tenant, ledger, date);
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-approved-reversal").await().indefinitely();

        Instant requestedAt = Instant.now();
        ReversalApproval approval = ReversalApproval.request(
                ReversalApprovalId.generate(), tenant, ledger, original.id(), fingerprintForTest(original),
                date, "Correct misclassification", "maker-1", "reversal-policy-v1",
                requestedAt, requestedAt.plusSeconds(900));
        PostgresReversalApprovalRepository approvals = new PostgresReversalApprovalRepository(dataSource);
        approvals.create(approval, "approval-request-1", "a".repeat(64)).await().indefinitely();
        approval.approve("checker-1", requestedAt.plusSeconds(1));
        var approved = approvals.update(approval, 0, "checker-1", "Independent approval")
                .await().indefinitely();
        assertEquals(1, approved.version());

        JournalEntry reversal = createReversal(original, date, "checker-1", "Approved correction");
        OutboxEvent event = reversalEvent(tenant, ledger, original.id(), reversal.id());
        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal, List.of(event),
                approval.id(), approved.version(), "untrusted-actor", "approved-reversal-wrong-actor",
                reversalFingerprintForTest(reversal)).await().indefinitely());
        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal, List.of(event),
                approval.id(), approved.version() - 1, "checker-1", "approved-reversal-stale-version",
                reversalFingerprintForTest(reversal)).await().indefinitely());
        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal, List.of(event),
                ReversalApprovalId.generate(), approved.version(), "checker-1", "approved-reversal-wrong-scope",
                reversalFingerprintForTest(reversal)).await().indefinitely());

        JournalEntryId result = unitOfWork.reverse(original, reversal, List.of(event), approval.id(),
                approved.version(), "checker-1", "approved-reversal-1", reversalFingerprintForTest(reversal))
                .await().indefinitely();

        assertEquals(reversal.id(), result);
        var consumed = approvals.findById(tenant, ledger, approval.id()).await().indefinitely().orElseThrow();
        assertEquals(ReversalApproval.State.CONSUMED, consumed.approval().state());
        assertEquals(reversal.id(), consumed.approval().consumedByReversalId());
        assertEquals(2, consumed.version());
        assertEquals(JournalEntry.EntryStatus.POSTED,
                journals.findById(tenant, ledger, original.id()).await().indefinitely().orElseThrow().getStatus());
        assertEquals(1, countReversals(tenant, ledger, original.id()));
        assertEquals(1, countOutboxEvents(tenant, ledger, "JournalEntryReversed"));
        assertEquals(0, new BigDecimal("0.00").compareTo(accounts.findById(tenant, ledger, cash.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        assertEquals(0, new BigDecimal("0.00").compareTo(accounts.findById(tenant, ledger, revenue.id())
                .await().indefinitely().orElseThrow().getCurrentBalance().amount()));
        JournalEntryId replay = unitOfWork.reverse(original, reversal, List.of(event), approval.id(),
                approved.version(), "checker-1", "approved-reversal-1", reversalFingerprintForTest(reversal))
                .await().indefinitely();
        assertEquals(reversal.id(), replay);
        assertEquals(1, countOutboxEvents(tenant, ledger, "JournalEntryReversed"),
                "an exact replay must not publish a second reversal event");
        try (var connection = dataSource.getConnection();
             var query = connection.prepareStatement("""
                 SELECT COUNT(*) FROM accounting.reversal_approval_event
                  WHERE tenant_id = ? AND ledger_id = ? AND approval_id = ?
                    AND event_type = 'CONSUMED' AND actor_principal_id = ?
                 """)) {
            query.setString(1, tenant.value());
            query.setString(2, ledger.value());
            query.setObject(3, approval.id().value());
            query.setString(4, "checker-1");
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1));
            }
        }
    }


    @Test
    void concurrentAttemptsConsumeOneApprovalAndPostExactlyOneReversal() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-approved-reversal-concurrent");
        LedgerId ledger = LedgerId.of("primary");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        insertOpenPeriod(tenant, ledger, date);
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-approved-concurrent")
                .await().indefinitely();
        Instant requestedAt = Instant.now();
        ReversalApproval approval = ReversalApproval.request(
                ReversalApprovalId.generate(), tenant, ledger, original.id(), fingerprintForTest(original),
                date, "Concurrent consumption", "maker-concurrent", "reversal-policy-v1",
                requestedAt, requestedAt.plusSeconds(900));
        PostgresReversalApprovalRepository approvals = new PostgresReversalApprovalRepository(dataSource);
        approvals.create(approval, "approval-request-concurrent", "c".repeat(64)).await().indefinitely();
        approval.approve("checker-concurrent", requestedAt.plusSeconds(1));
        var approved = approvals.update(approval, 0, "checker-concurrent", "Independent approval")
                .await().indefinitely();

        JournalEntry firstReversal = createReversal(original, date, "checker-concurrent", "Concurrent correction");
        JournalEntry secondReversal = createReversal(original, date, "checker-concurrent", "Concurrent correction");
        OutboxEvent firstEvent = reversalEvent(tenant, ledger, original.id(), firstReversal.id());
        OutboxEvent secondEvent = reversalEvent(tenant, ledger, original.id(), secondReversal.id());
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<JournalEntryId> first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return unitOfWork.reverse(original, firstReversal, List.of(firstEvent), approval.id(),
                        approved.version(), "checker-concurrent", "approved-reversal-concurrent-1",
                        reversalFingerprintForTest(firstReversal)).await().indefinitely();
            });
            Future<JournalEntryId> second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return unitOfWork.reverse(original, secondReversal, List.of(secondEvent), approval.id(),
                        approved.version(), "checker-concurrent", "approved-reversal-concurrent-2",
                        reversalFingerprintForTest(secondReversal)).await().indefinitely();
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int successes = 0;
            JournalEntryId canonical = null;
            for (Future<JournalEntryId> attempt : List.of(first, second)) {
                try {
                    canonical = attempt.get(20, TimeUnit.SECONDS);
                    successes++;
                } catch (java.util.concurrent.ExecutionException expectedRaceLoss) {
                    assertNotNull(expectedRaceLoss.getCause());
                }
            }
            assertEquals(1, successes, "only one attempt may consume an approval");
            assertNotNull(canonical);
        } finally {
            executor.shutdownNow();
        }

        var consumed = approvals.findById(tenant, ledger, approval.id()).await().indefinitely().orElseThrow();
        assertEquals(ReversalApproval.State.CONSUMED, consumed.approval().state());
        assertEquals(2, consumed.version());
        assertEquals(1, countReversals(tenant, ledger, original.id()));
        assertEquals(1, countOutboxEvents(tenant, ledger, "JournalEntryReversed"));
        assertEquals(1, countIdempotency(tenant, ledger, "journal-reversal", "approved-reversal-concurrent-1")
                + countIdempotency(tenant, ledger, "journal-reversal", "approved-reversal-concurrent-2"));
    }

    @Test
    void approvedReversalRollbackDoesNotConsumeApprovalWhenOutboxFails() throws Exception {
        TenantRef tenant = TenantRef.of("tenant-approved-reversal-rollback");
        LedgerId ledger = LedgerId.of("primary");
        java.time.LocalDate date = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        insertOpenPeriod(tenant, ledger, date);
        Account cash = account(tenant, ledger, AccountType.ASSET, "1000");
        Account revenue = account(tenant, ledger, AccountType.REVENUE, "4000");
        accounts.save(cash).await().indefinitely();
        accounts.save(revenue).await().indefinitely();

        JournalEntry original = postedEntry(tenant, ledger, cash.id(), revenue.id());
        unitOfWork.commit(original, List.of(), "invoice", "invoice-approved-rollback").await().indefinitely();
        Instant requestedAt = Instant.now();
        ReversalApproval approval = ReversalApproval.request(
                ReversalApprovalId.generate(), tenant, ledger, original.id(), fingerprintForTest(original),
                date, "Rollback proof", "maker-2", "reversal-policy-v1",
                requestedAt, requestedAt.plusSeconds(900));
        PostgresReversalApprovalRepository approvals = new PostgresReversalApprovalRepository(dataSource);
        approvals.create(approval, "approval-request-rollback", "b".repeat(64)).await().indefinitely();
        approval.approve("checker-2", requestedAt.plusSeconds(1));
        var approved = approvals.update(approval, 0, "checker-2", "Independent approval")
                .await().indefinitely();

        JournalEntry reversal = createReversal(original, date, "checker-2", "Rollback proof");
        OutboxEvent invalid = OutboxEvent.of("JournalEntry", reversal.id().value().toString(),
                "JournalEntryReversed", tenant, ledger, "not-json");
        assertThrows(RuntimeException.class, () -> unitOfWork.reverse(original, reversal, List.of(invalid),
                approval.id(), approved.version(), "checker-2", "approved-reversal-rollback",
                reversalFingerprintForTest(reversal)).await().indefinitely());

        var stillApproved = approvals.findById(tenant, ledger, approval.id()).await().indefinitely().orElseThrow();
        assertEquals(ReversalApproval.State.APPROVED, stillApproved.approval().state());
        assertEquals(1, stillApproved.version());
        assertTrue(journals.findById(tenant, ledger, reversal.id()).await().indefinitely().isEmpty());
        assertEquals(0, countReversals(tenant, ledger, original.id()));
        assertEquals(0, countIdempotency(tenant, ledger, "journal-reversal", "approved-reversal-rollback"));
    }

    private static String fingerprintForTest(JournalEntry entry) {
        StringBuilder value = new StringBuilder();
        appendFingerprintForTest(value, entry.tenantId().value());
        appendFingerprintForTest(value, entry.ledgerId().value());
        appendFingerprintForTest(value, entry.getDescription());
        appendFingerprintForTest(value, entry.getShariaContractType().name());
        for (JournalEntry.JournalLine line : entry.getLines()) {
            appendFingerprintForTest(value, line.accountId().value().toString());
            appendFingerprintForTest(value, line.debit().amount().toPlainString());
            appendFingerprintForTest(value, line.debit().currency().code());
            appendFingerprintForTest(value, line.credit().amount().toPlainString());
            appendFingerprintForTest(value, line.credit().currency().code());
            appendFingerprintForTest(value, java.util.Objects.toString(line.description(), ""));
            appendFingerprintForTest(value, line.contractType() == null ? "" : line.contractType().name());
            appendFingerprintForTest(value, line.baseDebit().amount().toPlainString());
            appendFingerprintForTest(value, line.baseDebit().currency().code());
            appendFingerprintForTest(value, line.baseCredit().amount().toPlainString());
            appendFingerprintForTest(value, line.baseCredit().currency().code());
            appendFingerprintForTest(value, java.util.Objects.toString(line.dimensions(), ""));
        }
        return sha256ForTest(value.toString());
    }

    private static String reversalFingerprintForTest(JournalEntry reversal) {
        StringBuilder value = new StringBuilder(fingerprintForTest(reversal));
        appendFingerprintForTest(value, reversal.getReversalOfEntryId().value().toString());
        appendFingerprintForTest(value, reversal.getEntryDate().toString());
        appendFingerprintForTest(value, java.util.Objects.toString(reversal.getReversedBy(), ""));
        return sha256ForTest(value.toString());
    }

    private static void appendFingerprintForTest(StringBuilder target, String field) {
        String normalized = java.util.Objects.toString(field, "");
        target.append(normalized.length()).append(':').append(normalized);
    }

    private static String sha256ForTest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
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
