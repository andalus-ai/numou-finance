package tech.kayys.payment.rest.v1;

import io.restassured.response.Response;

import static io.restassured.RestAssured.given;

/** Obtains signed access tokens from the isolated Keycloak realm. */
final class PaymentOidcTokens {
    static final String TENANT_A_USER = "tenant-a";
    static final String TENANT_B_USER = "tenant-b";
    private static final String PASSWORD = "payment-test-password";
    private static final String CLIENT_ID = "payment-api";
    private static final String CLIENT_SECRET = "payment-test-secret";

    private PaymentOidcTokens() { }

    static String accessToken(String username) {
        Response response = given()
                .contentType("application/x-www-form-urlencoded")
                .formParam("grant_type", "password")
                .formParam("client_id", CLIENT_ID)
                .formParam("client_secret", CLIENT_SECRET)
                .formParam("username", username)
                .formParam("password", PASSWORD)
                .when()
                .post(PaymentRuntimeTestResource.issuerUrl() + "/protocol/openid-connect/token");
        response.then().statusCode(200);
        return response.jsonPath().getString("access_token");
    }
}
