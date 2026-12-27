package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Account REST operations are quarantined until verified principal context,
 * tenant membership, ledger authorization and scoped command execution are
 * composed at the HTTP boundary. Client-provided tenant/ledger values are
 * selectors only and cannot establish an authorization context.
 */
@Path("/api/v1/accounting/accounts")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Chart of Accounts API", description = "Account routes pending verified tenant and ledger authorization")
public class AccountResource {

    @GET
    @Operation(summary = "List accounts (disabled pending verified tenant/ledger authorization)")
    public Response listAccounts() {
        return unavailable();
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Get account (disabled pending verified tenant/ledger authorization)")
    public Response getAccount(@PathParam("id") String id) {
        return unavailable();
    }

    @POST
    @Operation(summary = "Create account (disabled pending verified tenant/ledger authorization)")
    public Response createAccount(String request) {
        return unavailable();
    }

    @PUT
    @Path("/{id}/deactivate")
    @Operation(summary = "Deactivate account (disabled pending verified tenant/ledger authorization)")
    public Response deactivateAccount(@PathParam("id") String id) {
        return unavailable();
    }

    private static Response unavailable() {
        return Response.status(Response.Status.NOT_IMPLEMENTED)
                .entity("Account operations require verified principal context, tenant membership, authorized ledger "
                        + "scope and scope-enforced persistence. Client-supplied tenant or ledger values are not trusted.")
                .build();
    }
}
