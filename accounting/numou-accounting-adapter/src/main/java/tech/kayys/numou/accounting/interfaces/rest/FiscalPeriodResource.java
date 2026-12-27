package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Fiscal-period REST operations are quarantined until verified principal
 * context, tenant/ledger scope, resource authorization and actor attribution
 * are composed. A path identifier alone is not an authorization boundary.
 */
@Path("/api/v1/accounting/periods")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Fiscal Period API", description = "Fiscal-period routes pending verified tenant and ledger authorization")
public class FiscalPeriodResource {

    @GET
    @Operation(summary = "List fiscal periods (disabled pending verified scope)")
    public Response listPeriods() {
        return unavailable();
    }

    @POST
    @Path("/{id}/close")
    @Operation(summary = "Close fiscal period (disabled pending verified authorization)")
    public Response closePeriod(@PathParam("id") String id) {
        return unavailable();
    }

    @POST
    @Path("/{id}/lock")
    @Operation(summary = "Lock fiscal period (disabled pending verified authorization)")
    public Response lockPeriod(@PathParam("id") String id) {
        return unavailable();
    }

    @POST
    @Path("/{id}/reopen")
    @Operation(summary = "Reopen fiscal period (disabled pending verified authorization)")
    public Response reopenPeriod(@PathParam("id") String id) {
        return unavailable();
    }

    @POST
    @Path("/year-end-close")
    @Operation(summary = "Perform year-end close (disabled pending verified authorization)")
    public Response yearEndClose(String request) {
        return unavailable();
    }

    private static Response unavailable() {
        return Response.status(Response.Status.NOT_IMPLEMENTED)
                .entity("Fiscal-period operations require verified principal context, authorized tenant/ledger scope, "
                        + "resource-level authorization and server-derived actor attribution.")
                .build();
    }
}
