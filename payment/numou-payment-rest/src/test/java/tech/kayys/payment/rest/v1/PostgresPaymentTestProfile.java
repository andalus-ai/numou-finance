package tech.kayys.payment.rest.v1;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/** Uses PostgreSQL/Flyway and enables the real Numou Security OIDC request filter. */
public class PostgresPaymentTestProfile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "quarkus.datasource.db-kind", "postgresql",
                "quarkus.hibernate-orm.database.generation", "none",
                "quarkus.flyway.migrate-at-start", "true",
                "quarkus.oidc.application-type", "service",
                "quarkus.oidc.client-id", "payment-api",
                "quarkus.oidc.credentials.secret", "payment-test-secret",
                "numou.security.protected-prefixes", "/api/",
                "numou.ratelimit.enabled", "false");
    }
}
