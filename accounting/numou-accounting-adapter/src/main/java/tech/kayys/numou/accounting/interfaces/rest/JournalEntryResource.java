package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.UUID;

/**
 * Public journal routes remain unavailable until every operation is composed
 * with verified principal context, ledger authorization and scoped persistence.
 * Trusted internal application callers continue to use the application ports.
 */
@Path("/api/v1/accounting/journal-entries")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Journal Entry API", description = "Journal entry routes pending authorization integration")
public class JournalEntryResource {

    @GET
    @Operation(summary = "List journal entries (disabled pending verified ledger authorization)")
    public Response listEntries() {
        return unavailable("Journal listing requires verified principal context, an authorized ledger scope, "
                + "and tenant/ledger predicates applied in the database before rows are read.");
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Get journal entry (disabled pending verified ledger authorization)")
    public Response getEntry(@PathParam("id") UUID id) {
        return unavailable("Journal detail requires verified principal context, an authorized ledger scope, "
                + "and a tenant/ledger-scoped database lookup.");
    }

    @POST
    @Path("/post")
    @Operation(summary = "Post a journal entry (disabled pending verified ledger authorization)")
    public Response postEntry() {
        return unavailable("Journal posting requires a verified principal, tenant/ledger authorization, "
                + "an explicit scoped command and an authenticated audit actor.");
    }

    @POST
    @Path("/{id}/approve")
    @Operation(summary = "Approve a journal entry (disabled pending maker-checker authorization)")
    public Response approveEntry(@PathParam("id") UUID id) {
        return unavailable("Journal approval requires a verified approver principal, tenant/ledger scope, "
                + "separation-of-duties enforcement and atomic journal/outbox persistence.");
    }

    @POST
    @Path("/{id}/reverse")
    @Operation(summary = "Reverse a journal entry (disabled pending verified authorization)")
    public Response reverseEntry(@PathParam("id") UUID id) {
        return unavailable("Journal reversal requires verified principal context, tenant/ledger scope, "
                + "explicit accounting date, durable idempotency and maker-checker authorization.");
    }

    private static Response unavailable(String message) {
        return Response.status(Response.Status.NOT_IMPLEMENTED).entity(message).build();
    }
}
