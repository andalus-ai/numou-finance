package tech.kayys.payment.adapter.postgres;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import tech.kayys.numou.foundation.domain.tenant.TenantId;
import tech.kayys.numou.security.domain.authorization.Principal;
import tech.kayys.numou.security.domain.identifier.PrincipalId;
import tech.kayys.numou.security.spi.context.VerifiedPrincipalContext;
import tech.kayys.numou.security.spi.port.CurrentPrincipalContextPort;

class NumouSecurityPaymentTenantAuthorizationAdapterTest {

    @Test
    void allowsOnlyTheTenantResolvedBySecurity() {
        UUID tenantUuid = UUID.randomUUID();
        TenantId tenantId = TenantId.of(tenantUuid);
        var context = new VerifiedPrincipalContext(
                Principal.of(PrincipalId.generate(), "payment-test", tenantId),
                tenantId);
        CurrentPrincipalContextPort current = () -> Optional.of(context);

        var authorization = new NumouSecurityPaymentTenantAuthorizationAdapter(current);

        assertThatCode(() -> authorization.authorizeTenant(tenantUuid.toString()))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsADifferentTenant() {
        TenantId verifiedTenant = TenantId.of(UUID.randomUUID());
        var context = new VerifiedPrincipalContext(
                Principal.of(PrincipalId.generate(), "payment-test", verifiedTenant),
                verifiedTenant);
        CurrentPrincipalContextPort current = () -> Optional.of(context);

        var authorization = new NumouSecurityPaymentTenantAuthorizationAdapter(current);

        assertThatThrownBy(() -> authorization.authorizeTenant(UUID.randomUUID().toString()))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void failsClosedWhenNoVerifiedContextExists() {
        CurrentPrincipalContextPort current = Optional::<VerifiedPrincipalContext>empty;

        var authorization = new NumouSecurityPaymentTenantAuthorizationAdapter(current);

        assertThatThrownBy(() -> authorization.authorizeTenant(UUID.randomUUID().toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No verified principal context");
    }

    @Test
    void rejectsMalformedTenantIdentifiers() {
        CurrentPrincipalContextPort current = () -> {
            throw new AssertionError("Security context must not be consulted for malformed tenant IDs");
        };

        var authorization = new NumouSecurityPaymentTenantAuthorizationAdapter(current);

        assertThatThrownBy(() -> authorization.authorizeTenant("not-a-uuid"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("scope is invalid");
    }
}
