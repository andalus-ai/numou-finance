package tech.kayys.numou.accounting.interfaces.rest;

import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import tech.kayys.numou.accounting.domain.ap.VendorInvoiceId;
import tech.kayys.numou.accounting.interfaces.rest.dto.RegisterVendorInvoiceRequest;

/**
 * Public AP routes remain unavailable until verified Security identity, tenant/ledger
 * authorization and transactional AP persistence are composed end to end.
 *
 * <p>Do not accept tenant or actor identity from request headers or payloads. The
 * application service remains available to trusted internal callers that supply a
 * verified context and an explicit authorization adapter.
 */
@Path("/api/v1/accounting/ap/invoices")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Accounts Payable API", description = "Vendor invoice registration and posting")
public class AccountsPayableResource {

    private static final Response NOT_READY = Response.status(Response.Status.NOT_IMPLEMENTED)
            .entity("Accounts Payable REST is disabled until verified principal context, "
                    + "ledger authorization and transactional persistence are configured.")
            .build();

    @POST
    @Path("/register")
    @Operation(summary = "Register a new vendor invoice")
    public Uni<Response> register(RegisterVendorInvoiceRequest req) {
        return unavailable();
    }

    @POST
    @Path("/{id}/post")
    @Operation(summary = "Post a vendor invoice to AP subledger")
    public Uni<Response> post(@PathParam("id") String id, @QueryParam("apAccount") String apAccount,
                              @QueryParam("taxAccount") String taxAccount) {
        return unavailable();
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Get vendor invoice by ID")
    public Uni<Response> getById(@PathParam("id") String id) {
        return unavailable();
    }

    private static Uni<Response> unavailable() {
        return Uni.createFrom().item(() -> Response.fromResponse(NOT_READY).build());
    }
}
