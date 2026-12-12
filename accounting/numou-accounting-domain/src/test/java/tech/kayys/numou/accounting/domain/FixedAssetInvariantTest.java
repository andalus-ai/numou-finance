package tech.kayys.numou.accounting.domain;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.FixedAssetId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FixedAsset;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class FixedAssetInvariantTest {
    private static Money idr(String amount) {
        return Money.of(new BigDecimal(amount), "IDR");
    }

    private static FixedAsset asset() {
        return new FixedAsset(FixedAssetId.generate(), TenantRef.of("tenant-a"), LedgerId.primary(),
                "FA-001", "Vehicle", AccountId.generate(), AccountId.generate(), AccountId.generate(),
                idr("1200.00"), idr("200.00"), 10, FixedAsset.DepreciationMethod.STRAIGHT_LINE,
                LocalDate.of(2026, 1, 1));
    }

    @Test
    void straightLineDepreciationReachesSalvageValueWithoutRoundingDrift() {
        FixedAsset asset = asset();
        for (int i = 0; i < 10; i++) {
            Money monthly = asset.calculateMonthlyDepreciation();
            assertTrue(monthly.amount().signum() > 0);
            asset.applyMonthlyDepreciation(monthly);
        }
        assertEquals(0, idr("200.00").amount().compareTo(asset.getCurrentBookValue().amount()));
        assertEquals(10, asset.getDepreciatedMonths());
        assertEquals(0, asset.calculateMonthlyDepreciation().amount().signum());
    }

    @Test
    void depreciationCannotCrossSalvageValueOrChangeCurrency() {
        FixedAsset asset = asset();
        assertThrows(IllegalArgumentException.class, () -> asset.applyMonthlyDepreciation(idr("1001.00")));
        assertThrows(IllegalArgumentException.class,
                () -> asset.applyMonthlyDepreciation(Money.of(new BigDecimal("10"), "USD")));
        assertThrows(IllegalArgumentException.class, () -> asset.applyMonthlyDepreciation(idr("0")));
    }

    @Test
    void reconstitutionPreservesTenantLedgerDepreciationAndVersion() {
        FixedAsset original = asset();
        original.applyMonthlyDepreciation(original.calculateMonthlyDepreciation());
        FixedAsset restored = FixedAsset.reconstitute(original.id(), original.tenantId(), original.ledgerId(),
                original.getAssetNumber(), original.getName(), original.getAssetAccountId(),
                original.getAccumulatedDepreciationAccountId(), original.getDepreciationExpenseAccountId(),
                original.getAcquisitionCost(), original.getSalvageValue(), original.getUsefulLifeMonths(),
                original.getDepreciationMethod(), original.getAcquisitionDate(), original.getCurrentBookValue(),
                original.getDepreciatedMonths(), 7);

        assertEquals(original.tenantId(), restored.tenantId());
        assertEquals(original.ledgerId(), restored.ledgerId());
        assertEquals(original.getCurrentBookValue(), restored.getCurrentBookValue());
        assertEquals(1, restored.getDepreciatedMonths());
        assertEquals(7, restored.getVersion());
    }
}
