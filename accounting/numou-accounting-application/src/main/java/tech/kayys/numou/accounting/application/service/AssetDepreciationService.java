package tech.kayys.numou.accounting.application.service;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.application.port.FixedAssetRepository;
import tech.kayys.numou.accounting.application.port.JournalEntryRepository;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FixedAsset;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.valueobject.Money;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class AssetDepreciationService {

    private final FixedAssetRepository fixedAssetRepository;
    private final JournalEntryRepository journalEntryRepository;

    public AssetDepreciationService(FixedAssetRepository fixedAssetRepository, JournalEntryRepository journalEntryRepository) {
        this.fixedAssetRepository = Objects.requireNonNull(fixedAssetRepository);
        this.journalEntryRepository = Objects.requireNonNull(journalEntryRepository);
    }

    /**
     * Runs depreciation only for assets owned by the supplied tenant and ledger.
     * Tenant and ledger are explicit inputs so a scheduled or interactive caller
     * cannot accidentally enumerate assets across accounting boundaries.
     */
    public Uni<List<JournalEntryId>> runMonthlyDepreciation(
            TenantRef tenantId,
            LedgerId ledgerId,
            LocalDate runDate,
            String postedBy
    ) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
        Objects.requireNonNull(runDate, "runDate");
        Objects.requireNonNull(postedBy, "postedBy");

        return fixedAssetRepository.findAll(tenantId, ledgerId)
                .chain(assets -> {
                    List<JournalEntryId> generatedEntries = new ArrayList<>();
                    Uni<Void> runChain = Uni.createFrom().voidItem();

                    for (FixedAsset asset : assets) {
                        Money monthlyDep = asset.calculateMonthlyDepreciation();
                        if (monthlyDep.isZero()) continue;

                        JournalEntryId jeId = JournalEntryId.generate();
                        JournalEntry je = new JournalEntry(
                                jeId,
                                "DEP-" + asset.getAssetNumber() + "-" + runDate,
                                Instant.now(),
                                "Monthly Depreciation for Asset " + asset.getName() + " (" + asset.getAssetNumber() + ")"
                        );

                        je.addLine(asset.getDepreciationExpenseAccountId(), monthlyDep, Money.zero(monthlyDep.currency()), "Depreciation Expense");
                        je.addLine(asset.getAccumulatedDepreciationAccountId(), Money.zero(monthlyDep.currency()), monthlyDep, "Accumulated Depreciation");
                        je.post();

                        asset.applyMonthlyDepreciation(monthlyDep);
                        generatedEntries.add(jeId);

                        runChain = runChain
                                .chain(() -> journalEntryRepository.save(je))
                                .chain(() -> fixedAssetRepository.save(asset));
                    }

                    return runChain.map(v -> generatedEntries);
                });
    }
}
