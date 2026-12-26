package tech.kayys.numou.accounting.application.port;

import io.smallrye.mutiny.Uni;
import java.util.UUID;

/** Atomic persistence boundary for global accounting-standard publication. */
public interface StandardPublicationUnitOfWork {
    Uni<Void> register(Registration registration);
    Uni<Void> transition(Transition transition);

    record Registration(String versionId, String standardId, String identifier, String framework,
            String title, String publishedOn, String effectiveFrom, String effectiveUntilExclusive,
            String earlyAdoptionFrom, String sourceUri, String sourceRevision, String metadataSha256,
            String registeredBy, String authorityEvidenceRef, String metadataJson,
            UUID eventId, UUID outboxId, String auditId) {}

    /** Caller supplies intent only; lifecycle facts are read and locked by the adapter. */
    record Transition(String versionId, String targetEvent, String actorPrincipalId, String reason,
            String authorityEvidenceRef, String eventPayload, UUID eventId, UUID outboxId,
            String auditId) {}
}
