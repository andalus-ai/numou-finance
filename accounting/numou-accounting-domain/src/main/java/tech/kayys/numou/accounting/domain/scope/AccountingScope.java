package tech.kayys.numou.accounting.domain.scope;

import java.util.Objects;

/**
 * Immutable ownership boundary for an accounting record.
 *
 * <p>The tuple is intentionally explicit: tenant, legal/company entity,
 * ledger, and fiscal period. It is a domain value, not an authorization
 * decision. Applications must resolve it from trusted server-side context;
 * callers must never be allowed to select it merely by supplying request
 * fields.</p>
 */
public record AccountingScope(String tenantId, String companyId, String ledgerId, String periodId) {
    public AccountingScope {
        tenantId = required(tenantId, "tenantId");
        companyId = required(companyId, "companyId");
        ledgerId = required(ledgerId, "ledgerId");
        periodId = required(periodId, "periodId");
    }

    private static String required(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
