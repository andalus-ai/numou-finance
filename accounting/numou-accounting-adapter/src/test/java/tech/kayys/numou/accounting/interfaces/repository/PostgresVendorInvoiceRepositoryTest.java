package tech.kayys.numou.accounting.interfaces.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.accounting.domain.ap.*;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresVendorInvoiceRepositoryTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static PGSimpleDataSource dataSource;
    PostgresVendorInvoiceRepository repository;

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
        repository = new PostgresVendorInvoiceRepository(dataSource);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("TRUNCATE TABLE accounting.ap_vendor_invoice CASCADE");
        }
    }

    @Test
    void persistsAndReconstitutesInvoiceLinesScopeAndStatus() {
        VendorInvoice invoice = invoice("tenant-a", "company-a", "ledger-a", "period-a", "INV-1");
        repository.save(invoice);

        VendorInvoice loaded = repository.find("tenant-a", invoice.id()).orElseThrow();
        assertEquals(invoice.id(), loaded.id());
        assertEquals(invoice.scope(), loaded.scope());
        assertEquals(invoice.vendorId(), loaded.vendorId());
        assertEquals(invoice.lines().size(), loaded.lines().size());
        assertLineAmountsEqual(invoice.lines().get(0), loaded.lines().get(0));
        assertEquals(0, new BigDecimal("120.00").compareTo(loaded.totalAmount()));
        assertTrue(loaded.domainEvents().isEmpty());

        loaded.post("2000-AP", "1300-TAX");
        repository.save(loaded);
        assertEquals(VendorInvoiceStatus.POSTED,
                repository.find("tenant-a", invoice.id()).orElseThrow().status());
    }

    @Test
    void lookup_is_tenant_scoped() {
        VendorInvoice invoice = invoice("tenant-a", "company-a", "ledger-a", "period-a", "INV-2");
        repository.save(invoice);
        assertTrue(repository.find("tenant-b", invoice.id()).isEmpty());
    }

    @Test
    void cannot_overwrite_invoice_from_another_accounting_scope() {
        VendorInvoice invoice = invoice("tenant-a", "company-a", "ledger-a", "period-a", "INV-3");
        repository.save(invoice);
        VendorInvoice forgedScope = VendorInvoice.reconstitute(invoice.id(),
                new VendorInvoiceScope("tenant-a", "company-b", "ledger-a", "period-a"),
                invoice.vendorId(), invoice.vendorRef(), invoice.currency(), invoice.lines(),
                VendorInvoiceStatus.DRAFT);

        assertThrows(IllegalStateException.class, () -> repository.save(forgedScope));
        assertEquals("company-a", repository.find("tenant-a", invoice.id()).orElseThrow().scope().companyId());
    }

    @Test
    void posted_invoice_is_immutable_in_storage() {
        VendorInvoice invoice = invoice("tenant-a", "company-a", "ledger-a", "period-a", "INV-4");
        repository.save(invoice);
        VendorInvoice posted = repository.find("tenant-a", invoice.id()).orElseThrow();
        posted.post("2000-AP", null);
        repository.save(posted);

        VendorInvoice staleDraft = VendorInvoice.reconstitute(invoice.id(), invoice.scope(), invoice.vendorId(),
                invoice.vendorRef(), invoice.currency(), invoice.lines(), VendorInvoiceStatus.DRAFT);
        assertThrows(IllegalStateException.class, () -> repository.save(staleDraft));
        assertEquals(VendorInvoiceStatus.POSTED,
                repository.find("tenant-a", invoice.id()).orElseThrow().status());
    }

    private static void assertLineAmountsEqual(VendorInvoiceLine expected, VendorInvoiceLine actual) {
        assertEquals(expected.accountCode(), actual.accountCode());
        assertEquals(expected.description(), actual.description());
        // PostgreSQL NUMERIC may return a different scale; monetary equality is numeric, not BigDecimal scale equality.
        assertEquals(0, expected.netAmount().compareTo(actual.netAmount()), "net amount");
        assertEquals(0, expected.taxAmount().compareTo(actual.taxAmount()), "tax amount");
    }

    private static VendorInvoice invoice(String tenant, String company, String ledger, String period, String ref) {
        return new VendorInvoice(VendorInvoiceId.generate(),
                new VendorInvoiceScope(tenant, company, ledger, period), VendorId.of("vendor-1"), ref, "IDR",
                List.of(new VendorInvoiceLine("5000", "Goods", new BigDecimal("100.00"),
                        new BigDecimal("20.00"))));
    }
}
