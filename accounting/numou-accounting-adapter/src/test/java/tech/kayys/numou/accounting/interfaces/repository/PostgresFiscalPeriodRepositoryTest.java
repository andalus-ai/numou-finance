package tech.kayys.numou.accounting.interfaces.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.domain.identifier.FiscalPeriodId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FiscalPeriod;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresFiscalPeriodRepositoryTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    PostgresFiscalPeriodRepository repository;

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
        repository = new PostgresFiscalPeriodRepository(dataSource);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("TRUNCATE TABLE accounting.fiscal_period CASCADE");
        }
    }

    @Test
    void persistsAndReconstitutesFiscalPeriodAndLifecycle() {
        FiscalPeriod period = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        repository.save(period).await().indefinitely();
        period.close();
        repository.save(period).await().indefinitely();

        FiscalPeriod loaded = repository.findById(period.getTenantId(), period.getLedgerId(), period.id())
                .await().indefinitely().orElseThrow();
        assertEquals(period.id(), loaded.id());
        assertEquals(FiscalPeriod.PeriodStatus.CLOSED, loaded.getStatus());
        assertEquals(LocalDate.parse("2026-01-01"), loaded.getStartDate());
        assertEquals(LocalDate.parse("2026-12-31"), loaded.getEndDate());
    }

    @Test
    void scopesAllQueriesByTenantAndLedger() {
        FiscalPeriod period = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        repository.save(period).await().indefinitely();

        assertTrue(repository.findById(TenantRef.of("tenant-b"), period.getLedgerId(), period.id())
                .await().indefinitely().isEmpty());
        assertTrue(repository.findById(period.getTenantId(), LedgerId.of("tax"), period.id())
                .await().indefinitely().isEmpty());
        assertTrue(repository.findActivePeriod(TenantRef.of("tenant-b"), period.getLedgerId(),
                LocalDate.parse("2026-06-01")).await().indefinitely().isEmpty());
        assertTrue(repository.findAll(TenantRef.of("tenant-b"), period.getLedgerId())
                .await().indefinitely().isEmpty());
    }

    @Test
    void findsPeriodContainingDateWithinItsScope() {
        FiscalPeriod period = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        repository.save(period).await().indefinitely();

        assertTrue(repository.findActivePeriod(period.getTenantId(), period.getLedgerId(),
                LocalDate.parse("2026-06-30")).await().indefinitely().isPresent());
        assertTrue(repository.findActivePeriod(period.getTenantId(), period.getLedgerId(),
                LocalDate.parse("2027-01-01")).await().indefinitely().isEmpty());
    }

    @Test
    void databaseRejectsOverlappingPeriodsInSameTenantAndLedger() {
        FiscalPeriod first = period("tenant-a", "primary", "2026-01-01", "2026-06-30");
        repository.save(first).await().indefinitely();
        FiscalPeriod overlapping = period("tenant-a", "primary", "2026-06-30", "2026-12-31");

        assertThrows(RuntimeException.class, () -> repository.save(overlapping).await().indefinitely());
    }

    @Test
    void permitsOverlappingDatesAcrossDifferentTenantOrLedgerScopes() {
        FiscalPeriod first = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        FiscalPeriod otherTenant = period("tenant-b", "primary", "2026-01-01", "2026-12-31");
        FiscalPeriod otherLedger = period("tenant-a", "tax", "2026-01-01", "2026-12-31");

        repository.save(first).await().indefinitely();
        repository.save(otherTenant).await().indefinitely();
        repository.save(otherLedger).await().indefinitely();

        assertEquals(1, repository.findAll(TenantRef.of("tenant-a"), LedgerId.of("primary"))
                .await().indefinitely().size());
    }

    @Test
    void lockedPeriodCannotBeReopenedOrOverwritten() {
        FiscalPeriod period = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        repository.save(period).await().indefinitely();
        period.lock();
        repository.save(period).await().indefinitely();
        repository.save(period).await().indefinitely();
        FiscalPeriod attemptedReopen = FiscalPeriod.reconstitute(period.id(), period.getTenantId(),
                period.getLedgerId(), period.getPeriodNumber(), period.getPeriodName(),
                period.getStartDate(), period.getEndDate(), FiscalPeriod.PeriodStatus.OPEN);

        assertThrows(RuntimeException.class,
                () -> repository.save(attemptedReopen).await().indefinitely());
        FiscalPeriod loaded = repository.findById(period.getTenantId(), period.getLedgerId(), period.id())
                .await().indefinitely().orElseThrow();
        assertEquals(FiscalPeriod.PeriodStatus.LOCKED, loaded.getStatus());
    }

    @Test
    void fiscalPeriodDefinitionIsImmutableAfterCreation() {
        FiscalPeriod original = period("tenant-a", "primary", "2026-01-01", "2026-12-31");
        repository.save(original).await().indefinitely();
        FiscalPeriod changed = new FiscalPeriod(original.id(), original.getTenantId(), original.getLedgerId(),
                original.getPeriodNumber(), original.getPeriodName(), LocalDate.parse("2026-02-01"),
                LocalDate.parse("2026-12-31"));

        assertThrows(RuntimeException.class, () -> repository.save(changed).await().indefinitely());
    }

    private static FiscalPeriod period(String tenant, String ledger, String start, String end) {
        return new FiscalPeriod(FiscalPeriodId.generate(), TenantRef.of(tenant), LedgerId.of(ledger),
                1, "FY 2026", LocalDate.parse(start), LocalDate.parse(end));
    }
}
