package tech.kayys.payment.rest.v1;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import org.testcontainers.containers.wait.strategy.Wait;

import java.time.Duration;
import java.util.Map;

/**
 * Starts the real runtime dependencies used by the payment HTTP integration suite:
 * PostgreSQL for persistence and Keycloak for signed OIDC access tokens.
 */
public class PaymentRuntimeTestResource implements QuarkusTestResourceLifecycleManager {

    private PostgreSQLContainer<?> postgres;
    private GenericContainer<?> keycloak;
    private static volatile String issuerUrl;

    @Override
    public Map<String, String> start() {
        postgres = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("numou_payment_http")
                .withUsername("numou")
                .withPassword("numou");
        postgres.start();

        keycloak = new GenericContainer<>(DockerImageName.parse("quay.io/keycloak/keycloak:26.0.7"))
                .withExposedPorts(8080)
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
                .withCopyFileToContainer(
                        MountableFile.forClasspathResource("keycloak/realm-export.json"),
                        "/opt/keycloak/data/import/realm-export.json")
                .withCommand("start-dev", "--import-realm")
                .waitingFor(Wait.forHttp("/realms/numou-payment/.well-known/openid-configuration")
                        .forPort(8080)
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(2)));
        keycloak.start();

        issuerUrl = "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080)
                + "/realms/numou-payment";

        return Map.of(
                "quarkus.datasource.jdbc.url", postgres.getJdbcUrl(),
                "quarkus.datasource.username", postgres.getUsername(),
                "quarkus.datasource.password", postgres.getPassword(),
                "quarkus.oidc.auth-server-url", issuerUrl);
    }

    public static String issuerUrl() {
        if (issuerUrl == null) {
            throw new IllegalStateException("Keycloak test runtime has not been started");
        }
        return issuerUrl;
    }

    @Override
    public void stop() {
        if (keycloak != null) {
            keycloak.stop();
        }
        if (postgres != null) {
            postgres.stop();
        }
        issuerUrl = null;
    }
}
