package tech.kayys.numou.accounting.application.compliance;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.port.StandardPublicationUnitOfWork;
import java.util.Objects;
import java.util.UUID;

/** Orchestrates publication policy, permission checks and atomic persistence. */
@ApplicationScoped
public final class StandardPublicationService {
    private final StandardPublicationPolicy policy;
    private final StandardPublicationAuthorizer authorizer;
    private final StandardPublicationUnitOfWork unitOfWork;
    @Inject public StandardPublicationService(StandardPublicationPolicy policy,
        StandardPublicationAuthorizer authorizer,StandardPublicationUnitOfWork unitOfWork) {
        this.policy=Objects.requireNonNull(policy); this.authorizer=Objects.requireNonNull(authorizer);
        this.unitOfWork=Objects.requireNonNull(unitOfWork);
    }
    public Uni<Void> register(RegisterCommand c) {
        Objects.requireNonNull(c,"command");
        policy.validateRegistration(new StandardPublicationPolicy.Registration(c.versionId(),c.standardId(),
            c.title(),c.sourceUri(),c.sourceRevision(),c.metadataSha256(),c.actorPrincipalId(),c.authorityEvidenceRef()));
        return authorizer.requirePermission(c.actorPrincipalId(),"accounting.standard.register",c.standardId())
            .chain(() -> unitOfWork.register(new StandardPublicationUnitOfWork.Registration(c.versionId(),
                c.standardId(),c.identifier(),c.framework(),c.title(),c.publishedOn(),c.effectiveFrom(),
                c.effectiveUntilExclusive(),c.earlyAdoptionFrom(),c.sourceUri(),c.sourceRevision(),
                c.metadataSha256(),c.actorPrincipalId(),c.authorityEvidenceRef(),c.metadataJson(),
                UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID().toString())));
    }
    public Uni<Void> transition(TransitionCommand c) {
        Objects.requireNonNull(c,"command");
        policy.validateTransition(new StandardPublicationPolicy.Transition(
            StandardPublicationPolicy.Event.valueOf(c.currentEvent()),StandardPublicationPolicy.Event.valueOf(c.targetEvent()),
            c.currentSequence(),c.sequence(),c.registeredBy(),c.previousActorPrincipalId(),
            c.actorPrincipalId(),c.authorityEvidenceRef(),c.reason()));
        return authorizer.requirePermission(c.actorPrincipalId(),
            "accounting.standard."+c.targetEvent().toLowerCase(),c.standardId())
            .chain(() -> unitOfWork.transition(new StandardPublicationUnitOfWork.Transition(c.versionId(),
                c.currentSequence(),c.currentEvent(),c.targetEvent(),c.actorPrincipalId(),c.reason(),
                c.authorityEvidenceRef(),c.eventPayload(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID().toString())));
    }
    public record RegisterCommand(String versionId,String standardId,String identifier,String framework,String title,
        String publishedOn,String effectiveFrom,String effectiveUntilExclusive,String earlyAdoptionFrom,
        String sourceUri,String sourceRevision,String metadataSha256,String actorPrincipalId,
        String authorityEvidenceRef,String metadataJson) {}
    public record TransitionCommand(String versionId,String standardId,long currentSequence,long sequence,
        String currentEvent,String targetEvent,String registeredBy,String previousActorPrincipalId,
        String actorPrincipalId,String authorityEvidenceRef,String reason,String eventPayload) {}
}
