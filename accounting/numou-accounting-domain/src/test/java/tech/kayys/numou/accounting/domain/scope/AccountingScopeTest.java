package tech.kayys.numou.accounting.domain.scope;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccountingScopeTest {

    @Test
    void requiresEveryOwnershipDimension() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> new AccountingScope(null, "company", "ledger", "period")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new AccountingScope("tenant", " ", "ledger", "period")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new AccountingScope("tenant", "company", "", "period")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new AccountingScope("tenant", "company", "ledger", null))
        );
    }

    @Test
    void preservesTheCompleteScopeTuple() {
        var scope = new AccountingScope("tenant-a", "company-a", "ledger-a", "period-a");

        assertEquals("tenant-a", scope.tenantId());
        assertEquals("company-a", scope.companyId());
        assertEquals("ledger-a", scope.ledgerId());
        assertEquals("period-a", scope.periodId());
    }

    @Test
    void scopeEqualityIncludesEveryDimension() {
        var original = new AccountingScope("tenant-a", "company-a", "ledger-a", "period-a");

        assertEquals(original, new AccountingScope("tenant-a", "company-a", "ledger-a", "period-a"));
        assertNotEquals(original, new AccountingScope("tenant-a", "company-b", "ledger-a", "period-a"));
        assertNotEquals(original, new AccountingScope("tenant-a", "company-a", "ledger-b", "period-a"));
        assertNotEquals(original, new AccountingScope("tenant-a", "company-a", "ledger-a", "period-b"));
        assertNotEquals(original, new AccountingScope("tenant-b", "company-a", "ledger-a", "period-a"));
    }
}
