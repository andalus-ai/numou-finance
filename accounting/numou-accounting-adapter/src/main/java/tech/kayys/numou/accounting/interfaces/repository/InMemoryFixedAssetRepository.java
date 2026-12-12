package tech.kayys.numou.accounting.interfaces.repository;

import io.quarkus.arc.DefaultBean;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.application.port.FixedAssetRepository;
import tech.kayys.numou.accounting.domain.identifier.FixedAssetId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FixedAsset;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
@DefaultBean
public class InMemoryFixedAssetRepository implements FixedAssetRepository {
    private final Map<ScopedAssetId, FixedAsset> store = new ConcurrentHashMap<>();

    @Override
    public Uni<Optional<FixedAsset>> findById(TenantRef tenantId, LedgerId ledgerId, FixedAssetId id) {
        requireScope(tenantId, ledgerId);
        Objects.requireNonNull(id, "id");
        return Uni.createFrom().item(Optional.ofNullable(store.get(new ScopedAssetId(tenantId, ledgerId, id))));
    }

    @Override
    public Uni<List<FixedAsset>> findAll(TenantRef tenantId, LedgerId ledgerId) {
        requireScope(tenantId, ledgerId);
        return Uni.createFrom().item(store.entrySet().stream()
                .filter(entry -> entry.getKey().tenantId().equals(tenantId)
                        && entry.getKey().ledgerId().equals(ledgerId))
                .map(Map.Entry::getValue)
                .toList());
    }

    @Override
    public Uni<Void> save(FixedAsset asset) {
        Objects.requireNonNull(asset, "asset");
        ScopedAssetId key = new ScopedAssetId(asset.tenantId(), asset.ledgerId(), asset.id());
        synchronized (store) {
            FixedAsset existing = store.get(key);
            long expected = asset.getVersion();
            if (existing == null) {
                if (expected != 0) return Uni.createFrom().failure(
                        new IllegalStateException("New fixed asset must start at version 0"));
            } else if (existing.getVersion() != expected) {
                return Uni.createFrom().failure(new IllegalStateException(
                        "Fixed asset optimistic-lock conflict: expected version "
                                + expected + " but found " + existing.getVersion()));
            }
            asset.markPersisted(expected);
            store.put(key, snapshot(asset));
        }
        return Uni.createFrom().voidItem();
    }

    private static FixedAsset snapshot(FixedAsset asset) {
        return FixedAsset.reconstitute(asset.id(), asset.tenantId(), asset.ledgerId(),
                asset.getAssetNumber(), asset.getName(), asset.getAssetAccountId(),
                asset.getAccumulatedDepreciationAccountId(), asset.getDepreciationExpenseAccountId(),
                asset.getAcquisitionCost(), asset.getSalvageValue(), asset.getUsefulLifeMonths(),
                asset.getDepreciationMethod(), asset.getAcquisitionDate(), asset.getCurrentBookValue(),
                asset.getDepreciatedMonths(), asset.getVersion());
    }

    private static void requireScope(TenantRef tenantId, LedgerId ledgerId) {
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(ledgerId, "ledgerId is required");
    }

    private record ScopedAssetId(TenantRef tenantId, LedgerId ledgerId, FixedAssetId id) {}
}
