package tech.kayys.numou.accounting.domain.ap;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.scope.AccountingScope;

import static org.junit.jupiter.api.Assertions.*;

class AccountingScopeCompatibilityTest {

    @Test
    void vendorInvoiceScopeKeepsItsLegacyConstructorAndAccessors() {
        var scope = new VendorInvoiceScope("tenant", "company", "ledger", "period");

        assertEquals("tenant", scope.tenantId());
        assertEquals("company", scope.companyId());
        assertEquals("ledger", scope.ledgerId());
        assertEquals("period", scope.periodId());
        assertEquals(new AccountingScope("tenant", "company", "ledger", "period"), scope.accountingScope());
    }

    @Test
    void payableScopeKeepsItsLegacyConstructorAndAccessors() {
        var scope = new PayableScope("tenant", "company", "ledger", "period");

        assertEquals("tenant", scope.tenantId());
        assertEquals("company", scope.companyId());
        assertEquals("ledger", scope.ledgerId());
        assertEquals("period", scope.periodId());
        assertEquals(new AccountingScope("tenant", "company", "ledger", "period"), scope.accountingScope());
    }
}
