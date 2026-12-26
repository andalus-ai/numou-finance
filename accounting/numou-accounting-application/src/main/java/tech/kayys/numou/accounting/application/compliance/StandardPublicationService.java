package tech.kayys.numou.accounting.application.compliance;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.StandardPublicationUnitOfWork;

import java.util.Objects;
import java.util.UUID;

/**
 * Orchestrates publication authorization and atomic persistence.
 * Lifecycle state and separation-of-duties facts are deliberately resolved
 * inside the persistence transaction, never accepted from the caller.
 */
@ApplicationScoped
public final class StandardPublicationService {
    private final StandardPublicationPolicy policy;
    private final StandardPublicationAuthorizer authorizer;
    private final StandardPublicationUnitOfWork unitOfWork;

    @Inject
    public StandardPublicationService(StandardPublicationPolicy policy,
            StandardPublicationAuthorizer authorizer,
            StandardPublicationUnitOfWork unitOfWork) {
        this.policy = Objects.requireNonNull(policy);
        this.authorizer = Objects.requireNonNull(authorizer);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
    }

    public Uni<Void> register(RegisterCommand c) {
        Objects.requireNonNull(c, "command");
        policy.validateRegistration(new StandardPublicationPolicy.Registration(
                c.versionId(), c.standardId(), c.title(), c.sourceUri(), c.sourceRevision(),
                c.metadataSha256(), c.actorPrincipalId(), c.authorityEvidenceRef()));
        return authorizer.requirePermission(c.actorPrincipalId(),
                "accounting.standard.register", c.standardId())
                .chain(() -> unitOfWork.register(new StandardPublicationUnitOfWork.Registration(
                        c.versionId(), c.standardId(), c.identifier(), c.framework(), c.title(),
                        c.publishedOn(), c.effectiveFrom(), c.effectiveUntilExclusive(),
                        c.earlyAdoptionFrom(), c.sourceUri(), c.sourceRevision(), c.metadataSha256(),
                        c.actorPrincipalId(), c.authorityEvidenceRef(), c.metadataJson(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID().toString())));
    }

    public Uni<Void> transition(TransitionCommand c) {
        Objects.requireNonNull(c, "command");
        var target = StandardPublicationPolicy.Event.valueOf(c.targetEvent());
        if (target == StandardPublicationPolicy.Event.REGISTERED) {
            throw new IllegalArgumentException("REGISTERED is created only by release registration");
        }
        return authorizer.requirePermission(c.actorPrincipalId(),
                "accounting.standard." + target.name().toLowerCase(), c.standardId())
                .chain(() -> unitOfWork.transition(new StandardPublicationUnitOfWork.Transition(
                        c.versionId(), target.name(), c.actorPrincipalId(), c.reason(),
                        c.authorityEvidenceRef(), c.eventPayload(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID().toString())));
    }

    public record RegisterCommand(String versionId, String standardId, String identifier,
            String framework, String title, String publishedOn, String effectiveFrom,
            String effectiveUntilExclusive, String earlyAdoptionFrom, String sourceUri,
            String sourceRevision, String metadataSha256, String actorPrincipalId,
            String authorityEvidenceRef, String metadataJson) {}

    /**
     * No current state, sequence, registrant or previous actor is accepted:
     * those values are authoritative only when loaded from persisted history.
     */
    public record TransitionCommand(String versionId, String standardId, String targetEvent,
            String actorPrincipalId, String authorityEvidenceRef, String reason,
            String eventPayload) {}
}
