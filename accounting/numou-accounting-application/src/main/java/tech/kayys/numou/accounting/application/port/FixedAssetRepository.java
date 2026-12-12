package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.identifier.FixedAssetId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.FixedAsset;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.List;
import java.util.Optional;

public interface FixedAssetRepository {
    Uni<Optional<FixedAsset>> findById(TenantRef tenantId, LedgerId ledgerId, FixedAssetId id);
    Uni<List<FixedAsset>> findAll(TenantRef tenantId, LedgerId ledgerId);

    /**
     * Persist a new asset at version 0 or update an existing asset using its
     * current version as the optimistic-lock token. On success the aggregate
     * revision is advanced exactly once.
     */
    Uni<Void> save(FixedAsset asset);
}
