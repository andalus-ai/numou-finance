package tech.kayys.numou.accounting.application.compliance;
import io.smallrye.mutiny.Uni;
/** Authorization boundary backed by authenticated server-side identity and grants. */
public interface StandardPublicationAuthorizer {
    Uni<Void> requirePermission(String actorPrincipalId,String permission,String standardId);
}
