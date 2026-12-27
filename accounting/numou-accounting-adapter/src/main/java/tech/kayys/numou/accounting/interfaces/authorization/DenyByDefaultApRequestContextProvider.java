package tech.kayys.numou.accounting.interfaces.authorization;

import jakarta.enterprise.context.ApplicationScoped;
import tech.kayys.numou.accounting.application.ap.ApRequestContext;
import tech.kayys.numou.accounting.application.ap.ApRequestContextProvider;

/**
 * Explicit fail-closed CDI default until the host composes Numou Security's
 * verified-principal context adapter. Never derive actor or tenant from HTTP input.
 */
@ApplicationScoped
public class DenyByDefaultApRequestContextProvider implements ApRequestContextProvider {

    @Override
    public ApRequestContext requireContext() {
        throw new SecurityException(
                "No verified Security principal context is configured for Accounts Payable");
    }
}
