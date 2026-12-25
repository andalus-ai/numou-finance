package tech.kayys.payment.rest.v1;

import java.math.BigDecimal;
import java.util.Map;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tech.kayys.payment.api.*;
import tech.kayys.numou.security.spi.port.CurrentPrincipalContextPort;

@Path("/api/v1/payments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PaymentV1Resource {
    private final PaymentApplicationPort payments;
    private final CurrentPrincipalContextPort principalContext;

    @Inject
    public PaymentV1Resource(PaymentApplicationPort payments, CurrentPrincipalContextPort principalContext) {
        this.payments = payments;
        this.principalContext = principalContext;
    }

    @POST
    public Response create(@HeaderParam("X-Tenant-Id") String tenantId,
                           @HeaderParam("Idempotency-Key") String idempotencyKey,
                           CreatePaymentRequest request) {
        if (!authenticated()) return error(401, "UNAUTHENTICATED", "Verified Numou Security context required");
        if (request == null) return error(400, "INVALID_REQUEST", "Request body is required");
        try {
            PaymentObligation result = payments.createOrGet(new CreatePaymentObligation(
                    tenantId, idempotencyKey, request.callerReference(), request.amount(),
                    request.currency(), request.description(), request.metadata()));
            return Response.status(201).entity(result).build();
        } catch (PaymentApplicationPort.IdempotencyConflictException e) {
            return error(409, "IDEMPOTENCY_CONFLICT", e.getMessage());
        } catch (SecurityException e) {
            return error(403, "TENANT_FORBIDDEN", "Tenant scope is not authorized");
        } catch (PaymentApplicationPort.PaymentOperationRejectedException e) {
            return error(422, "PAYMENT_REJECTED", e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(400, "INVALID_REQUEST", e.getMessage());
        }
    }

    @GET
    @Path("/{paymentId}")
    public Response find(@HeaderParam("X-Tenant-Id") String tenantId,
                         @PathParam("paymentId") String paymentId) {
        if (!authenticated()) return error(401, "UNAUTHENTICATED", "Verified Numou Security context required");
        try {
            return payments.find(tenantId, paymentId)
                    .<Response>map(value -> Response.ok(value).build())
                    .orElseGet(() -> error(404, "PAYMENT_NOT_FOUND", "Payment not found in tenant scope"));
        } catch (SecurityException e) {
            return error(403, "TENANT_FORBIDDEN", "Tenant scope is not authorized");
        } catch (IllegalArgumentException e) {
            return error(400, "INVALID_REQUEST", e.getMessage());
        }
    }

    @POST
    @Path("/{paymentId}/refunds")
    public Response refund(@HeaderParam("X-Tenant-Id") String tenantId,
                           @HeaderParam("Idempotency-Key") String idempotencyKey,
                           @PathParam("paymentId") String paymentId,
                           RefundRequest request) {
        if (!authenticated()) return error(401, "UNAUTHENTICATED", "Verified Numou Security context required");
        if (request == null) return error(400, "INVALID_REQUEST", "Request body is required");
        try {
            RefundOperation result = payments.requestRefund(new RequestPaymentRefund(
                    tenantId, paymentId, idempotencyKey, request.amount(), request.reason()));
            return Response.accepted(result).build();
        } catch (PaymentApplicationPort.IdempotencyConflictException e) {
            return error(409, "IDEMPOTENCY_CONFLICT", e.getMessage());
        } catch (SecurityException e) {
            return error(403, "TENANT_FORBIDDEN", "Tenant scope is not authorized");
        } catch (PaymentApplicationPort.PaymentOperationRejectedException e) {
            return error(422, "PAYMENT_REJECTED", e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(400, "INVALID_REQUEST", e.getMessage());
        }
    }

    private boolean authenticated() {
        try { principalContext.require(); return true; }
        catch (IllegalStateException missing) { return false; }
    }

    private static Response error(int status, String code, String message) {
        return Response.status(status).entity(new ErrorResponse(code, message)).build();
    }

    public record CreatePaymentRequest(String callerReference, BigDecimal amount, String currency,
                                       String description, Map<String, String> metadata) {}
    public record RefundRequest(BigDecimal amount, String reason) {}
    public record ErrorResponse(String code, String message) {}
}
