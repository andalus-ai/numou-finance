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
 * Test-only host boundary. The test header represents a principal already
 * authenticated by the test harness; it is not part of the production API.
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
        String tenantHeader = headers.getHeaderString("X-Test-Verified-Tenant");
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
