package tech.kayys.numou.accounting.interfaces.authorization;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.application.port.ReversalApprovalPolicyPort;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import java.time.LocalDate;

/** Fails closed until a versioned Finance reversal policy is configured. */
@ApplicationScoped
public final class DenyByDefaultReversalApprovalPolicyAdapter implements ReversalApprovalPolicyPort {
    @Override
    public Uni<Policy> resolve(TenantRef tenantId, LedgerId ledgerId, JournalEntry original,
                               LocalDate accountingDate, String requesterPrincipalId) {
        return Uni.createFrom().failure(new IllegalStateException(
                "No versioned reversal approval policy is configured"));
    }
}
