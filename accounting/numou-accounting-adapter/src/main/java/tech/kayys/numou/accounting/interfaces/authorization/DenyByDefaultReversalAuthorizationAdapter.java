package tech.kayys.numou.accounting.interfaces.authorization;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.application.port.AuthorizedReversalActor;
import tech.kayys.numou.accounting.application.port.ReversalAuthorizationPort;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

/** Fails closed until Finance composes the published Numou Security SPI. */
@ApplicationScoped
public final class DenyByDefaultReversalAuthorizationAdapter implements ReversalAuthorizationPort {
    @Override
    public Uni<AuthorizedReversalActor> authorize(
            Action action, TenantRef tenantId, LedgerId ledgerId, JournalEntryId originalJournalId) {
        return Uni.createFrom().failure(new SecurityException(
                "Reversal authorization is unavailable; verified Security context is required"));
    }
}
