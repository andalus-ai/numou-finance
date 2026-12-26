package tech.kayys.numou.accounting.application.compliance;

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure policy for governed publication of accounting-standard releases. */
public final class StandardPublicationPolicy {
    private static final Map<Event, Set<Event>> ALLOWED = Map.of(
            Event.REGISTERED, Set.of(Event.ISSUED),
            Event.ISSUED, Set.of(Event.EFFECTIVE, Event.WITHDRAWN),
            Event.EFFECTIVE, Set.of(Event.SUPERSEDED, Event.WITHDRAWN),
            Event.SUPERSEDED, Set.of(),
            Event.WITHDRAWN, Set.of());

    public void validateRegistration(Registration registration) {
        Objects.requireNonNull(registration, "registration");
        requireText(registration.versionId(), "versionId");
        requireText(registration.standardId(), "standardId");
        requireText(registration.registeredBy(), "registeredBy");
        requireText(registration.sourceRevision(), "sourceRevision");
        requireText(registration.authorityEvidenceRef(), "authorityEvidenceRef");
        requireText(registration.title(), "title");
        URI source;
        try {
            source = URI.create(requireText(registration.sourceUri(), "sourceUri"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("sourceUri must be an absolute HTTPS URI", e);
        }
        if (!"https".equalsIgnoreCase(source.getScheme()) || source.getHost() == null) {
            throw new IllegalArgumentException("sourceUri must be an absolute HTTPS URI");
        }
        if (registration.metadataSha256() == null
                || !registration.metadataSha256().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("metadataSha256 must be a lowercase SHA-256 hex digest");
        }
    }

    public void validateTransition(Transition transition) {
        Objects.requireNonNull(transition, "transition");
        Objects.requireNonNull(transition.currentEvent(), "currentEvent");
        Objects.requireNonNull(transition.targetEvent(), "targetEvent");
        requireText(transition.actorPrincipalId(), "actorPrincipalId");
        requireText(transition.authorityEvidenceRef(), "authorityEvidenceRef");
        requireText(transition.reason(), "reason");
        if (!ALLOWED.get(transition.currentEvent()).contains(transition.targetEvent())) {
            throw new IllegalStateException("Invalid publication transition: "
                    + transition.currentEvent() + " -> " + transition.targetEvent());
        }
        if (transition.sequence() != transition.currentSequence() + 1) {
            throw new IllegalStateException("Lifecycle sequence must be exactly "
                    + (transition.currentSequence() + 1));
        }
        if (transition.actorPrincipalId().equals(transition.registeredBy())) {
            throw new SecurityException("The release registrant cannot approve or publish the release");
        }
        if (transition.previousActorPrincipalId() != null
                && transition.actorPrincipalId().equals(transition.previousActorPrincipalId())) {
            throw new SecurityException("A lifecycle reviewer must be independent from the previous actor");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    public enum Event { REGISTERED, ISSUED, EFFECTIVE, SUPERSEDED, WITHDRAWN }

    public record Registration(String versionId, String standardId, String title,
            String sourceUri, String sourceRevision, String metadataSha256,
            String registeredBy, String authorityEvidenceRef) {}

    public record Transition(Event currentEvent, Event targetEvent, long currentSequence,
            long sequence, String registeredBy, String previousActorPrincipalId,
            String actorPrincipalId, String authorityEvidenceRef, String reason) {}
}
