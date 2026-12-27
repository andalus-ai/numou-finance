package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * AR HTTP operations are temporarily quarantined. The current AR application
 * services and repositories do not enforce verified tenant/ledger scope or
 * operation authorization. Payment application also lacks a demonstrated
 * atomic persistence boundary. Do not expose these operations until those
 * contracts are implemented and composed here.
 */
@Path("/api/v1/accounting/ar/invoices")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Accounts Receivable API", description = "AR routes pending tenant-scoped authorization and atomic payment processing")
public class AccountsReceivableResource {

    @POST
    @Path("/register")
    @Operation(summary = "Register customer invoice (disabled pending trusted scope)")
    public Response register(String request) {
        return unavailable();
    }

    @POST
    @Path("/{id}/post")
    @Operation(summary = "Post customer invoice (disabled pending trusted scope)")
    public Response post(@PathParam("id") String id,
                         @QueryParam("arAccount") String arAccount,
                         @QueryParam("taxAccount") String taxAccount) {
        return unavailable();
    }

    @POST
    @Path("/payments")
    @Operation(summary = "Receive and apply customer payment (disabled pending atomic authorization)")
    public Response receivePayment(String request) {
        return unavailable();
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Get customer invoice (disabled pending tenant-scoped read)")
    public Response getById(@PathParam("id") String id) {
        return unavailable();
    }

    private static Response unavailable() {
        return Response.status(Response.Status.NOT_IMPLEMENTED)
                .entity("Accounts Receivable operations require verified principal context, tenant/customer/ledger "
                        + "authorization, scope-enforced persistence and an atomic payment application boundary.")
                .build();
    }
}
