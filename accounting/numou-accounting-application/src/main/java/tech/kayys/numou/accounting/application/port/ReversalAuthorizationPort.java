package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

/**
 * Finance-specific authorization boundary. Implementations must derive the actor from
 * verified server-side Security context and authorize the concrete tenant/ledger/journal.
 * Commands must never provide an authoritative principal ID.
 */
public interface ReversalAuthorizationPort {
    enum Action {
        REQUEST, APPROVE, EXECUTE
    }

    Uni<AuthorizedReversalActor> authorize(
            Action action, TenantRef tenantId, LedgerId ledgerId, JournalEntryId originalJournalId);
}
