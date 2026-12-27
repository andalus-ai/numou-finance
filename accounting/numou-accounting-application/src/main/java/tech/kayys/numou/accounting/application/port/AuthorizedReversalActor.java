package tech.kayys.numou.accounting.application.port;

import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.util.Objects;

/** Identity and scope returned only by the trusted reversal-authorization boundary. */
public record AuthorizedReversalActor(String principalId, TenantRef tenantId, LedgerId ledgerId) {
    public AuthorizedReversalActor {
        if (principalId == null || principalId.isBlank() || principalId.length() > 256) {
            throw new IllegalArgumentException("principalId must contain 1..256 characters");
        }
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(ledgerId, "ledgerId");
    }
}
