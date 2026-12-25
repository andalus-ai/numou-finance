package tech.kayys.payment.adapter.postgres;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.foundation.domain.tenant.TenantId;
import tech.kayys.numou.security.spi.port.CurrentPrincipalContextPort;

import java.util.UUID;

/**
 * Binds payment tenant authorization to Numou Security's already-verified
 * principal/tenant context. This adapter never reads request headers or trusts
 * a tenant identifier as proof of authorization.
 *
 * <p>The payment command's tenant identifier is accepted only as a scope
 * assertion: it must parse as the canonical tenant UUID and equal the tenant
 * resolved by Numou Security for the current execution.</p>
 */
@ApplicationScoped
public class NumouSecurityPaymentTenantAuthorizationAdapter
        implements PaymentTenantAuthorizationPort {

    private final CurrentPrincipalContextPort principalContext;

    @Inject
    public NumouSecurityPaymentTenantAuthorizationAdapter(
            CurrentPrincipalContextPort principalContext) {
        this.principalContext = principalContext;
    }

    @Override
    public void authorizeTenant(String requestedTenantId) {
        final TenantId requested;
        try {
            if (requestedTenantId == null || requestedTenantId.isBlank()) {
                throw new IllegalArgumentException("tenantId must not be blank");
            }
            requested = TenantId.of(UUID.fromString(requestedTenantId));
        } catch (IllegalArgumentException invalidTenantId) {
            throw new SecurityException("Payment tenant scope is invalid", invalidTenantId);
        }

        final var verified = principalContext.require();
        if (!verified.tenantId().equals(requested)) {
            throw new SecurityException("Payment tenant does not match the verified request tenant");
        }
    }
}
