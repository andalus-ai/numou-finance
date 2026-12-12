package tech.kayys.numou.accounting.interfaces.repository;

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

class InMemoryFixedAssetRepositoryScopeTest {
    private final InMemoryFixedAssetRepository repository = new InMemoryFixedAssetRepository();
    private final TenantRef tenantA = TenantRef.of("tenant-a");
    private final TenantRef tenantB = TenantRef.of("tenant-b");
    private final LedgerId ledger = LedgerId.primary();

    @Test
    void lookupsAreTenantAndLedgerScoped() {
        FixedAsset asset = asset(tenantA, ledger);
        repository.save(asset).await().indefinitely();

        assertEquals(1, asset.getVersion());
        assertTrue(repository.findById(tenantA, ledger, asset.id()).await().indefinitely().isPresent());
        assertTrue(repository.findById(tenantB, ledger, asset.id()).await().indefinitely().isEmpty());
        assertTrue(repository.findAll(tenantB, ledger).await().indefinitely().isEmpty());
    }

    @Test
    void staleRevisionIsRejectedAndStoredSnapshotIsIsolated() {
        FixedAsset asset = asset(tenantA, ledger);
        repository.save(asset).await().indefinitely();
        FixedAsset loaded = repository.findById(tenantA, ledger, asset.id()).await().indefinitely().orElseThrow();
        FixedAsset stale = FixedAsset.reconstitute(asset.id(), tenantA, ledger, asset.getAssetNumber(),
                asset.getName(), asset.getAssetAccountId(), asset.getAccumulatedDepreciationAccountId(),
                asset.getDepreciationExpenseAccountId(), asset.getAcquisitionCost(), asset.getSalvageValue(),
                asset.getUsefulLifeMonths(), asset.getDepreciationMethod(), asset.getAcquisitionDate(),
                asset.getCurrentBookValue(), asset.getDepreciatedMonths(), 0);

        loaded.applyMonthlyDepreciation(loaded.calculateMonthlyDepreciation());
        repository.save(loaded).await().indefinitely();
        assertEquals(2, loaded.getVersion());
        assertThrows(IllegalStateException.class, () -> repository.save(stale).await().indefinitely());
        assertEquals(1, repository.findById(tenantA, ledger, asset.id()).await().indefinitely()
                .orElseThrow().getDepreciatedMonths());
    }

    private static FixedAsset asset(TenantRef tenant, LedgerId ledger) {
        return new FixedAsset(FixedAssetId.generate(), tenant, ledger, "FA-001", "Vehicle",
                AccountId.generate(), AccountId.generate(), AccountId.generate(),
                Money.of(new BigDecimal("1200.00"), "IDR"),
                Money.of(new BigDecimal("200.00"), "IDR"), 10,
                FixedAsset.DepreciationMethod.STRAIGHT_LINE, LocalDate.of(2026, 1, 1));
    }
}
