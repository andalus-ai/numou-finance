package tech.kayys.payment.rest.v1;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

@QuarkusTest
@QuarkusTestResource(PostgresPaymentTestResource.class)
@TestProfile(PostgresPaymentTestProfile.class)
class PaymentV1ResourcePostgresHttpTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "33333333-3333-4333-8333-333333333333";

    @Test
    void createReplayAndSemanticKeyReuseConflictAreEnforcedOverHttp() {
        String firstPayment = createPayment(TENANT_A, TENANT_A, "http-idempotency-1", "125.00");
        String replayPayment = createPayment(TENANT_A, TENANT_A, "http-idempotency-1", "125.00");

        org.junit.jupiter.api.Assertions.assertEquals(firstPayment, replayPayment);

        given()
                .header("X-Test-Principal-Tenant", TENANT_A)
                .header("X-Tenant-Id", TENANT_A)
                .header("Idempotency-Key", "http-idempotency-1")
                .contentType("application/json")
                .body(paymentBody("126.00"))
                .when()
                .post("/api/v1/payments")
                .then()
                .statusCode(409)
                .body("code", equalTo("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void tenantScopedKeysAndReadsDoNotCrossTenantBoundaries() {
        String tenantAPayment = createPayment(TENANT_A, TENANT_A, "same-key", "10.00");
        String tenantBPayment = createPayment(TENANT_B, TENANT_B, "same-key", "10.00");
        assertNotEquals(tenantAPayment, tenantBPayment);

        given()
                .header("X-Test-Principal-Tenant", TENANT_B)
                .header("X-Tenant-Id", TENANT_B)
                .when()
                .get("/api/v1/payments/{paymentId}", tenantAPayment)
                .then()
                .statusCode(404)
                .body("code", equalTo("PAYMENT_NOT_FOUND"));

        // The requested tenant header is only a scope assertion, never authority.
        given()
                .header("X-Test-Principal-Tenant", TENANT_B)
                .header("X-Tenant-Id", TENANT_A)
                .when()
                .get("/api/v1/payments/{paymentId}", tenantAPayment)
                .then()
                .statusCode(403)
                .body("code", equalTo("TENANT_FORBIDDEN"));
    }

    @Test
    void refundRequestsAreTenantScopedAndIdempotentOverHttp() {
        String paymentId = createPayment(TENANT_A, TENANT_A, "refund-parent", "100.00");
        String body = """
                {
                  "amount": 25.00,
                  "reason": "customer request"
                }
                """;

        String firstRefund = requestRefund(TENANT_A, paymentId, "refund-http-key", body);
        String replayRefund = requestRefund(TENANT_A, paymentId, "refund-http-key", body);

        org.junit.jupiter.api.Assertions.assertEquals(firstRefund, replayRefund);

        given()
                .header("X-Test-Principal-Tenant", TENANT_A)
                .header("X-Tenant-Id", TENANT_A)
                .header("Idempotency-Key", "refund-http-key")
                .contentType("application/json")
                .body("""
                        {
                          "amount": 30.00,
                          "reason": "different semantic request"
                        }
                        """)
                .when()
                .post("/api/v1/payments/{paymentId}/refunds", paymentId)
                .then()
                .statusCode(409)
                .body("code", equalTo("IDEMPOTENCY_CONFLICT"));
    }

    private static String createPayment(
            String syntheticPrincipalTenant, String assertedTenant, String idempotencyKey, String amount) {
        return given()
                .header("X-Test-Principal-Tenant", syntheticPrincipalTenant)
                .header("X-Tenant-Id", assertedTenant)
                .header("Idempotency-Key", idempotencyKey)
                .contentType("application/json")
                .body(paymentBody(amount))
                .when()
                .post("/api/v1/payments")
                .then()
                .statusCode(201)
                .extract()
                .path("paymentId");
    }

    private static String requestRefund(
            String tenant, String paymentId, String idempotencyKey, String body) {
        return given()
                .header("X-Test-Principal-Tenant", tenant)
                .header("X-Tenant-Id", tenant)
                .header("Idempotency-Key", idempotencyKey)
                .contentType("application/json")
                .body(body)
                .when()
                .post("/api/v1/payments/{paymentId}/refunds", paymentId)
                .then()
                .statusCode(202)
                .extract()
                .path("refundId");
    }

    private static String paymentBody(String amount) {
        return """
                {
                  "callerReference": "order-http-integration",
                  "amount": %s,
                  "currency": "IDR",
                  "description": "PostgreSQL HTTP integration",
                  "metadata": {"suite": "m14"}
                }
                """.formatted(amount);
    }
}
