package tech.kayys.numou.accounting.interfaces.authorization;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class DenyByDefaultStandardPublicationAuthorizerTest {

    @Test
    void deniesEveryPublicationPermissionUntilSecurityIntegrationIsConfigured() {
        var authorizer = new DenyByDefaultStandardPublicationAuthorizer();

        assertThrows(SecurityException.class, () -> authorizer
                .requirePermission("untrusted-actor", "accounting.standard.register", "PSAK-118")
                .await().indefinitely());
        assertThrows(SecurityException.class, () -> authorizer
                .requirePermission("untrusted-actor", "accounting.standard.issued", "PSAK-118")
                .await().indefinitely());
    }
}
