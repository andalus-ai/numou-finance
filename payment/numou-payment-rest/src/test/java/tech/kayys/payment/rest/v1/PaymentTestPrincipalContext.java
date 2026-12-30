package tech.kayys.payment.rest.v1;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.RequestScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import tech.kayys.numou.foundation.domain.tenant.TenantId;
import tech.kayys.numou.security.domain.authorization.Principal;
import tech.kayys.numou.security.domain.identifier.PrincipalId;
import tech.kayys.numou.security.spi.context.VerifiedPrincipalContext;
import tech.kayys.numou.security.spi.port.CurrentPrincipalContextPort;

import java.util.Optional;
import java.util.UUID;

/**
 * Test-only synthetic principal selector. It bypasses real authentication and
 * must never be packaged in or enabled by a production runtime.
 */
@Alternative
@Priority(1)
@RequestScoped
public class PaymentTestPrincipalContext implements CurrentPrincipalContextPort {

    private static final UUID TEST_PRINCIPAL_ID =
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    @Context
    HttpHeaders headers;

    @Override
    public Optional<VerifiedPrincipalContext> current() {
        String tenantHeader = headers.getHeaderString("X-Test-Principal-Tenant");
        if (tenantHeader == null || tenantHeader.isBlank()) {
            return Optional.empty();
        }

        UUID tenantUuid = UUID.fromString(tenantHeader);
        TenantId tenantId = TenantId.of(tenantUuid);
        Principal principal = Principal.of(
                PrincipalId.of(TEST_PRINCIPAL_ID),
                "payment-http-integration-test",
                tenantId);
        return Optional.of(new VerifiedPrincipalContext(principal, tenantId));
    }
}
