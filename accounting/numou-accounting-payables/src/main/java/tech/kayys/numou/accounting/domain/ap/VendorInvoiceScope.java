package tech.kayys.numou.accounting.domain.ap;

import tech.kayys.numou.accounting.domain.scope.AccountingScope;

/**
 * Compatibility name for the accounting ownership scope of a vendor invoice.
 * The shared tuple and its validation are owned by Accounting Domain.
 */
public record VendorInvoiceScope(AccountingScope accountingScope) {
    public VendorInvoiceScope {
        if (accountingScope == null) {
            throw new NullPointerException("accountingScope");
        }
    }

    public VendorInvoiceScope(String tenantId, String companyId, String ledgerId, String periodId) {
        this(new AccountingScope(tenantId, companyId, ledgerId, periodId));
    }

    public String tenantId() { return accountingScope.tenantId(); }
    public String companyId() { return accountingScope.companyId(); }
    public String ledgerId() { return accountingScope.ledgerId(); }
    public String periodId() { return accountingScope.periodId(); }
}
