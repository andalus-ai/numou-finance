package tech.kayys.payment.rest.v1;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import org.junit.jupiter.api.Test;

import io.quarkus.test.junit.QuarkusTest;

/**
 * Exercises the real Quarkus HTTP/CDI composition with no authenticated
 * principal configured. Supplying a tenant header must not bypass Security.
 */
@QuarkusTest
class PaymentV1ResourceHttpTest {

    private static final String TENANT = "11111111-1111-4111-8111-111111111111";
    private static final String PAYMENT = "22222222-2222-4222-8222-222222222222";

    @Test
    void createReturnsUnauthorizedWithoutVerifiedPrincipal() {
        given()
                .header("X-Tenant-Id", TENANT)
                .header("Idempotency-Key", "http-create-1")
                .contentType("application/json")
                .body("""
                        {
                          "callerReference": "order-http-1",
                          "amount": 125.00,
                          "currency": "IDR",
                          "description": "unauthenticated test",
                          "metadata": {}
                        }
                        """)
                .when()
                .post("/api/v1/payments")
                .then()
                .statusCode(401)
                .body("code", equalTo("UNAUTHENTICATED"));
    }

    @Test
    void lookupReturnsUnauthorizedWithoutVerifiedPrincipal() {
        given()
                .header("X-Tenant-Id", TENANT)
                .when()
                .get("/api/v1/payments/{paymentId}", PAYMENT)
                .then()
                .statusCode(401)
                .body("code", equalTo("UNAUTHENTICATED"));
    }

    @Test
    void refundReturnsUnauthorizedWithoutVerifiedPrincipal() {
        given()
                .header("X-Tenant-Id", TENANT)
                .header("Idempotency-Key", "http-refund-1")
                .contentType("application/json")
                .body("""
                        {
                          "amount": 25.00,
                          "reason": "unauthenticated test"
                        }
                        """)
                .when()
                .post("/api/v1/payments/{paymentId}/refunds", PAYMENT)
                .then()
                .statusCode(401)
                .body("code", equalTo("UNAUTHENTICATED"));
    }
}
