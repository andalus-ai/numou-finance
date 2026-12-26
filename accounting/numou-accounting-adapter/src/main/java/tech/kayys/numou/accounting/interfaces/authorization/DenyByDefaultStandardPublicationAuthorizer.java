package tech.kayys.numou.accounting.interfaces.authorization;

import io.smallrye.mutiny.Uni;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.application.compliance.StandardPublicationAuthorizer;

/**
 * Fail-closed CDI default for PSAK publication.
 *
 * <p>Deployments must replace this bean with an adapter backed by Numou
 * Security's verified principal context and the canonical permission/grant
 * service before enabling standard registration or lifecycle transitions.</p>
 */
@ApplicationScoped
@DefaultBean
public class DenyByDefaultStandardPublicationAuthorizer
        implements StandardPublicationAuthorizer {

    @Override
    public Uni<Void> requirePermission(String actorPrincipalId, String permission, String standardId) {
        return Uni.createFrom().failure(new SecurityException(
                "PSAK publication authorization is not configured for this deployment"));
    }
}
