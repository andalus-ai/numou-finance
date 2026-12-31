package tech.kayys.payment.rest.v1;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

@QuarkusTest
@QuarkusTestResource(PaymentRuntimeTestResource.class)
@TestProfile(PostgresPaymentTestProfile.class)
class PaymentV1ResourcePostgresHttpTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "33333333-3333-4333-8333-333333333333";

    @Test
    void verifiedOidcPrincipalCreatesPaymentsAndEnforcesIdempotency() {
        String token = PaymentOidcTokens.accessToken(PaymentOidcTokens.TENANT_A_USER);
        String firstPayment = createPayment(token, TENANT_A, "http-idempotency-1", "125.00");
        String replayPayment = createPayment(token, TENANT_A, "http-idempotency-1", "125.00");

        assertEquals(firstPayment, replayPayment);

        given()
                .auth().oauth2(token)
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
    void oidcTenantMembershipAndHeaderAssertionPreventCrossTenantAccess() {
        String tokenA = PaymentOidcTokens.accessToken(PaymentOidcTokens.TENANT_A_USER);
        String tokenB = PaymentOidcTokens.accessToken(PaymentOidcTokens.TENANT_B_USER);
        String tenantAPayment = createPayment(tokenA, TENANT_A, "same-key", "10.00");
        String tenantBPayment = createPayment(tokenB, TENANT_B, "same-key", "10.00");
        assertNotEquals(tenantAPayment, tenantBPayment);

        given()
                .auth().oauth2(tokenB)
                .header("X-Tenant-Id", TENANT_B)
                .when()
                .get("/api/v1/payments/{paymentId}", tenantAPayment)
                .then()
                .statusCode(404)
                .body("code", equalTo("PAYMENT_NOT_FOUND"));

        // The request header cannot switch a signed token's active tenant.
        given()
                .auth().oauth2(tokenB)
                .header("X-Tenant-Id", TENANT_A)
                .when()
                .get("/api/v1/payments/{paymentId}", tenantAPayment)
                .then()
                .statusCode(403)
                .body("code", equalTo("forbidden"));
    }

    @Test
    void signedOidcPrincipalCanRequestAndReplayRefunds() {
        String token = PaymentOidcTokens.accessToken(PaymentOidcTokens.TENANT_A_USER);
        String paymentId = createPayment(token, TENANT_A, "refund-parent", "100.00");
        String body = """
                {
                  "amount": 25.00,
                  "reason": "customer request"
                }
                """;

        String firstRefund = requestRefund(token, TENANT_A, paymentId, "refund-http-key", body);
        String replayRefund = requestRefund(token, TENANT_A, paymentId, "refund-http-key", body);
        assertEquals(firstRefund, replayRefund);

        given()
                .auth().oauth2(token)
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

    @Test
    void missingBearerTokenIsRejectedByTheSecurityRequestFilter() {
        given()
                .header("X-Tenant-Id", TENANT_A)
                .when()
                .get("/api/v1/payments/{paymentId}", "00000000-0000-0000-0000-000000000001")
                .then()
                .statusCode(401)
                .body("code", equalTo("unauthenticated"));
    }

    @Test
    void testOnlyIdentityHeadersCannotCreateAnAuthenticatedPrincipal() {
        given()
                .header("X-Test-Principal-Tenant", TENANT_A)
                .header("X-Tenant-Id", TENANT_A)
                .header("Idempotency-Key", "header-only-attempt")
                .contentType("application/json")
                .body(paymentBody("1.00"))
                .when()
                .post("/api/v1/payments")
                .then()
                .statusCode(401)
                .body("code", equalTo("unauthenticated"));
    }

    private static String createPayment(String token, String assertedTenant, String idempotencyKey, String amount) {
        return given()
                .auth().oauth2(token)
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
            String token, String tenant, String paymentId, String idempotencyKey, String body) {
        return given()
                .auth().oauth2(token)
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
                  "description": "PostgreSQL OIDC integration",
                  "metadata": {"suite": "m15"}
                }
                """.formatted(amount);
    }
}
