package tech.kayys.numou.accounting.application.compliance;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandardPublicationPolicyTest {
    private final StandardPublicationPolicy policy = new StandardPublicationPolicy();

    @Test void acceptsRegistrationWithVerifiableProvenance() {
        assertDoesNotThrow(() -> policy.validateRegistration(new StandardPublicationPolicy.Registration(
                "psak-118-v1", "PSAK-118", "Presentation of Financial Statements",
                "https://iaiglobal.or.id/standar-akuntansi-keuangan", "IAI-2025-05",
                "a".repeat(64), "registrar-1", "evidence://iai/approval/118")));
    }

    @Test void rejectsNonHttpsOrMissingProvenance() {
        var invalid = new StandardPublicationPolicy.Registration(
                "v1", "PSAK-118", "Title", "http://example.org/standard",
                "rev-1", "a".repeat(64), "registrar", "evidence-1");
        assertThrows(IllegalArgumentException.class, () -> policy.validateRegistration(invalid));
    }

    @Test void requiresIndependentReviewerForIssuance() {
        var transition = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.REGISTERED, StandardPublicationPolicy.Event.ISSUED,
                1, 2, "registrar", null, "registrar", "evidence-2", "Reviewed");
        assertThrows(SecurityException.class, () -> policy.validateTransition(transition));
    }

    @Test void rejectsReviewerWhoAlsoPerformedPreviousLifecycleAction() {
        var transition = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.ISSUED, StandardPublicationPolicy.Event.EFFECTIVE,
                2, 3, "registrar", "issuer", "issuer", "evidence-3", "Effective date reached");
        assertThrows(SecurityException.class, () -> policy.validateTransition(transition));
    }

    @Test void rejectsSkippedSequenceAndIllegalTransition() {
        var skipped = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.REGISTERED, StandardPublicationPolicy.Event.ISSUED,
                1, 3, "registrar", null, "reviewer", "evidence-2", "Reviewed");
        assertThrows(IllegalStateException.class, () -> policy.validateTransition(skipped));
        var illegal = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.REGISTERED, StandardPublicationPolicy.Event.EFFECTIVE,
                1, 2, "registrar", null, "reviewer", "evidence-2", "Direct publish");
        assertThrows(IllegalStateException.class, () -> policy.validateTransition(illegal));
    }

    @Test void acceptsIndependentSequentialPublication() {
        var issuance = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.REGISTERED, StandardPublicationPolicy.Event.ISSUED,
                1, 2, "registrar", null, "reviewer", "evidence-2", "Approved by standards committee");
        assertDoesNotThrow(() -> policy.validateTransition(issuance));
        var effective = new StandardPublicationPolicy.Transition(
                StandardPublicationPolicy.Event.ISSUED, StandardPublicationPolicy.Event.EFFECTIVE,
                2, 3, "registrar", "reviewer", "publisher", "evidence-3", "Effective date reached");
        assertDoesNotThrow(() -> policy.validateTransition(effective));
    }
}
