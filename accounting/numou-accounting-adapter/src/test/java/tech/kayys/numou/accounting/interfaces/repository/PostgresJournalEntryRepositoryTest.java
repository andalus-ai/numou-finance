package tech.kayys.numou.accounting.interfaces.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.domain.dimension.AccountingDimension;
import tech.kayys.numou.accounting.domain.dimension.DimensionValue;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.islamic.ShariaContractType;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.valueobject.Currency;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresJournalEntryRepositoryTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    PostgresJournalEntryRepository repository;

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
        repository = new PostgresJournalEntryRepository(dataSource);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("TRUNCATE TABLE accounting.journal_line, accounting.journal_entry CASCADE");
        }
    }

    @Test
    void persistsAndReconstitutesCompleteTenantScopedAggregate() {
        TenantRef tenant = TenantRef.of("tenant-a");
        LedgerId ledger = LedgerId.of("primary");
        JournalEntry entry = draft(tenant, ledger);

        repository.save(entry).await().indefinitely();

        JournalEntry loaded = repository.findById(tenant, ledger, entry.id())
                .await().indefinitely().orElseThrow();
        assertEquals(entry.id(), loaded.id());
        assertEquals(tenant, loaded.tenantId());
        assertEquals(ledger, loaded.ledgerId());
        assertEquals(entry.getEntryNumber(), loaded.getEntryNumber());
        assertEquals(entry.getStatus(), loaded.getStatus());
        assertEquals(2, loaded.getLines().size());
        assertEquals(0, new BigDecimal("125.50").compareTo(loaded.getLines().getFirst().debit().amount()));
        assertEquals("USD", loaded.getLines().getFirst().debit().currency().code());
        assertEquals(0, new BigDecimal("2000000.00").compareTo(loaded.getLines().getFirst().baseDebit().amount()));
        assertEquals("IDR", loaded.getLines().getFirst().baseDebit().currency().code());
        assertEquals(List.of(DimensionValue.of(AccountingDimension.COST_CENTER, "CC-01", "Operations")),
                loaded.getLines().getFirst().dimensions());
    }

    @Test
    void scopesLookupsByTenantAndLedger() {
        TenantRef tenant = TenantRef.of("tenant-a");
        LedgerId ledger = LedgerId.of("primary");
        JournalEntry entry = draft(tenant, ledger);
        repository.save(entry).await().indefinitely();

        assertTrue(repository.findById(TenantRef.of("tenant-b"), ledger, entry.id())
                .await().indefinitely().isEmpty());
        assertTrue(repository.findById(tenant, LedgerId.of("tax"), entry.id())
                .await().indefinitely().isEmpty());
        assertTrue(repository.findAll(TenantRef.of("tenant-b"), ledger)
                .await().indefinitely().isEmpty());
    }

    @Test
    void permitsDraftToPostedTransitionButRejectsSubsequentOverwrite() {
        TenantRef tenant = TenantRef.of("tenant-a");
        LedgerId ledger = LedgerId.of("primary");
        JournalEntry entry = draft(tenant, ledger);
        repository.save(entry).await().indefinitely();

        entry.post("poster-1");
        repository.save(entry).await().indefinitely();
        JournalEntry loaded = repository.findById(tenant, ledger, entry.id())
                .await().indefinitely().orElseThrow();
        assertEquals(JournalEntry.EntryStatus.POSTED, loaded.getStatus());
        assertEquals("poster-1", loaded.getPostedBy());

        assertThrows(RuntimeException.class, () -> repository.save(loaded).await().indefinitely());
    }

    @Test
    void marksPostedEntryReversedWithoutReplacingItsPostedLines() {
        TenantRef tenant = TenantRef.of("tenant-a");
        LedgerId ledger = LedgerId.of("primary");
        JournalEntry entry = draft(tenant, ledger);
        repository.save(entry).await().indefinitely();
        entry.post("poster-1");
        repository.save(entry).await().indefinitely();

        JournalEntryId reversalId = JournalEntryId.generate();
        entry.markReversed(reversalId, Instant.parse("2026-12-10T01:00:00Z"), "reversal-actor");
        repository.save(entry).await().indefinitely();

        JournalEntry loaded = repository.findById(tenant, ledger, entry.id())
                .await().indefinitely().orElseThrow();
        assertEquals(JournalEntry.EntryStatus.REVERSED, loaded.getStatus());
        assertEquals(reversalId, loaded.getReversalOfEntryId());
        assertEquals("reversal-actor", loaded.getReversedBy());
        assertEquals(2, loaded.getLines().size());
        assertEquals(0, new BigDecimal("125.50").compareTo(loaded.getLines().getFirst().debit().amount()));
    }

    private static JournalEntry draft(TenantRef tenant, LedgerId ledger) {
        JournalEntry entry = new JournalEntry(JournalEntryId.generate(), tenant, ledger,
                "JE-" + UUID.randomUUID(), Instant.parse("2026-12-10T00:00:00Z"), "Integration test journal");
        entry.setShariaContractType(ShariaContractType.MURABAHAH);
        entry.addLine(new JournalEntry.JournalLine(
                AccountId.generate(),
                Money.of(new BigDecimal("125.50"), Currency.of("USD")),
                Money.zero(Currency.of("USD")),
                "Receivable",
                ShariaContractType.MURABAHAH,
                Money.of(new BigDecimal("2000000.00"), Currency.of("IDR")),
                Money.zero(Currency.of("IDR")),
                List.of(DimensionValue.of(AccountingDimension.COST_CENTER, "CC-01", "Operations"))));
        entry.addLine(new JournalEntry.JournalLine(
                AccountId.generate(),
                Money.zero(Currency.of("USD")),
                Money.of(new BigDecimal("125.50"), Currency.of("USD")),
                "Revenue",
                ShariaContractType.MURABAHAH,
                Money.zero(Currency.of("IDR")),
                Money.of(new BigDecimal("2000000.00"), Currency.of("IDR")),
                List.of()));
        return entry;
    }
}
