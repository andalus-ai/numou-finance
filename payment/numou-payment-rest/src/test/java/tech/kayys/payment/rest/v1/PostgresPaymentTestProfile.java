package tech.kayys.payment.rest.v1;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/** Uses the production PostgreSQL/Flyway persistence path without Hibernate schema generation. */
public class PostgresPaymentTestProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "quarkus.datasource.db-kind", "postgresql",
                "quarkus.hibernate-orm.database.generation", "none",
                "quarkus.flyway.migrate-at-start", "true");
    }
}
