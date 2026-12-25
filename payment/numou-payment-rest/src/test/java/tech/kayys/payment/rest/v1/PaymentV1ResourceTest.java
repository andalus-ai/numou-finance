package tech.kayys.payment.rest.v1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import tech.kayys.payment.api.CreatePaymentObligation;
import tech.kayys.payment.api.PaymentApplicationPort;
import tech.kayys.payment.api.PaymentObligation;
import tech.kayys.payment.api.RefundOperation;
import tech.kayys.payment.api.RequestPaymentRefund;

/**
 * Regression tests for the versioned resource's authentication fail-closed
 * behavior. A tenant header alone must never authorize an application call.
 */
class PaymentV1ResourceTest {

    private final PaymentApplicationPort mustNotBeCalled = new PaymentApplicationPort() {
        @Override
        public PaymentObligation createOrGet(CreatePaymentObligation command) {
            return fail("Unauthenticated request reached payment application port");
        }

        @Override
        public Optional<PaymentObligation> find(String tenantId, String paymentId) {
            return fail("Unauthenticated request reached payment application port");
        }

        @Override
        public RefundOperation requestRefund(RequestPaymentRefund command) {
            return fail("Unauthenticated request reached payment application port");
        }
    };

    private final PaymentV1Resource resource =
            new PaymentV1Resource(mustNotBeCalled, Optional::empty);

    @Test
    void createRejectsTenantHeaderWithoutVerifiedPrincipal() {
        var response = resource.create(
                "11111111-1111-4111-8111-111111111111",
                "idempotency-1",
                new PaymentV1Resource.CreatePaymentRequest(
                        "order-1", new BigDecimal("125.00"), "IDR", "test", Map.of()));

        assertEquals(401, response.getStatus());
    }

    @Test
    void lookupRejectsTenantHeaderWithoutVerifiedPrincipal() {
        var response = resource.find(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222");

        assertEquals(401, response.getStatus());
    }

    @Test
    void refundRejectsTenantHeaderWithoutVerifiedPrincipal() {
        var response = resource.refund(
                "11111111-1111-4111-8111-111111111111",
                "refund-idempotency-1",
                "22222222-2222-4222-8222-222222222222",
                new PaymentV1Resource.RefundRequest(new BigDecimal("25.00"), "customer request"));

        assertEquals(401, response.getStatus());
    }
}
