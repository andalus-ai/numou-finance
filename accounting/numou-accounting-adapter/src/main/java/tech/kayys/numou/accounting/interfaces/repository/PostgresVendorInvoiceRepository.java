package tech.kayys.numou.accounting.interfaces.repository;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.domain.ap.*;

import javax.sql.DataSource;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable AP invoice persistence. All reads and writes are tenant and accounting-scope qualified. */
@ApplicationScoped
public final class PostgresVendorInvoiceRepository implements VendorInvoiceRepository {
    private final DataSource dataSource;

    @Inject
    public PostgresVendorInvoiceRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Optional<VendorInvoice> find(String tenantId, VendorInvoiceId id) {
        requireText(tenantId, "tenantId");
        Objects.requireNonNull(id, "id");
        String sql = """
                SELECT company_id, ledger_id, period_id, vendor_id, vendor_ref, currency, status
                  FROM accounting.ap_vendor_invoice
                 WHERE tenant_id = ? AND id = ?
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement header = connection.prepareStatement(sql)) {
            header.setString(1, tenantId);
            header.setString(2, id.value());
            try (ResultSet row = header.executeQuery()) {
                if (!row.next()) return Optional.empty();
                VendorInvoiceScope scope = new VendorInvoiceScope(tenantId, row.getString("company_id"),
                        row.getString("ledger_id"), row.getString("period_id"));
                List<VendorInvoiceLine> lines = loadLines(connection, id);
                return Optional.of(VendorInvoice.reconstitute(id, scope, VendorId.of(row.getString("vendor_id")),
                        row.getString("vendor_ref"), row.getString("currency"), lines,
                        VendorInvoiceStatus.valueOf(row.getString("status"))));
            }
        } catch (SQLException exception) {
            throw storageFailure("load AP invoice " + id.value(), tenantId, exception);
        }
    }

    @Override
    public void save(VendorInvoice invoice) {
        Objects.requireNonNull(invoice, "invoice");
        VendorInvoiceScope scope = invoice.scope();
        String upsert = """
                INSERT INTO accounting.ap_vendor_invoice
                    (id, tenant_id, company_id, ledger_id, period_id, vendor_id, vendor_ref, currency,
                     status, total_net, total_tax, total_gross, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                ON CONFLICT (id) DO UPDATE SET
                    vendor_id = EXCLUDED.vendor_id,
                    vendor_ref = EXCLUDED.vendor_ref,
                    currency = EXCLUDED.currency,
                    status = EXCLUDED.status,
                    total_net = EXCLUDED.total_net,
                    total_tax = EXCLUDED.total_tax,
                    total_gross = EXCLUDED.total_gross,
                    updated_at = NOW()
                WHERE ap_vendor_invoice.tenant_id = EXCLUDED.tenant_id
                  AND ap_vendor_invoice.company_id = EXCLUDED.company_id
                  AND ap_vendor_invoice.ledger_id = EXCLUDED.ledger_id
                  AND ap_vendor_invoice.period_id = EXCLUDED.period_id
                  AND ap_vendor_invoice.status = 'DRAFT'
                """;
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                int affected;
                try (PreparedStatement statement = connection.prepareStatement(upsert)) {
                    statement.setString(1, invoice.id().value());
                    statement.setString(2, scope.tenantId());
                    statement.setString(3, scope.companyId());
                    statement.setString(4, scope.ledgerId());
                    statement.setString(5, scope.periodId());
                    statement.setString(6, invoice.vendorId().value());
                    statement.setString(7, invoice.vendorRef());
                    statement.setString(8, invoice.currency());
                    statement.setString(9, invoice.status().name());
                    statement.setBigDecimal(10, invoice.netAmount());
                    statement.setBigDecimal(11, invoice.taxAmount());
                    statement.setBigDecimal(12, invoice.totalAmount());
                    affected = statement.executeUpdate();
                }
                if (affected != 1) {
                    throw new IllegalStateException("AP invoice is owned by another scope or is no longer mutable: "
                            + invoice.id().value());
                }
                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM accounting.ap_vendor_invoice_line WHERE invoice_id = ?")) {
                    delete.setString(1, invoice.id().value());
                    delete.executeUpdate();
                }
                try (PreparedStatement line = connection.prepareStatement("""
                        INSERT INTO accounting.ap_vendor_invoice_line
                            (invoice_id, account_code, description, net_amount, tax_amount)
                        VALUES (?, ?, ?, ?, ?)
                        """)) {
                    for (VendorInvoiceLine item : invoice.lines()) {
                        line.setString(1, invoice.id().value());
                        line.setString(2, item.accountCode());
                        line.setString(3, item.description());
                        line.setBigDecimal(4, item.netAmount());
                        line.setBigDecimal(5, item.taxAmount());
                        line.addBatch();
                    }
                    line.executeBatch();
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                if (exception instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Unable to persist AP invoice " + invoice.id().value(), exception);
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException exception) {
            throw storageFailure("save AP invoice " + invoice.id().value(), scope.tenantId(), exception);
        }
    }

    private static List<VendorInvoiceLine> loadLines(Connection connection, VendorInvoiceId id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT account_code, description, net_amount, tax_amount
                  FROM accounting.ap_vendor_invoice_line
                 WHERE invoice_id = ? ORDER BY id
                """)) {
            statement.setString(1, id.value());
            try (ResultSet rows = statement.executeQuery()) {
                List<VendorInvoiceLine> lines = new ArrayList<>();
                while (rows.next()) lines.add(new VendorInvoiceLine(rows.getString("account_code"),
                        rows.getString("description"), rows.getBigDecimal("net_amount"),
                        rows.getBigDecimal("tax_amount")));
                if (lines.isEmpty()) throw new IllegalStateException("Persisted AP invoice has no lines: " + id.value());
                return List.copyOf(lines);
            }
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
    }

    private static IllegalStateException storageFailure(String operation, String tenantId, SQLException cause) {
        return new IllegalStateException("Unable to " + operation + " for tenant " + tenantId, cause);
    }
}
