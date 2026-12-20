package tech.kayys.numou.accounting.interfaces.rest;

import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import tech.kayys.numou.accounting.application.api.command.PostJournalEntryCommand;
import tech.kayys.numou.accounting.application.cqrs.CommandBus;
import tech.kayys.numou.accounting.domain.identifier.JournalEntryId;

import java.util.UUID;

@Path("/api/v1/accounting/journal-entries")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Journal Entry API", description = "Endpoints for journal entry operations")
public class JournalEntryResource {

    @Inject
    CommandBus commandBus;

    @POST
    @Path("/post")
    @Operation(summary = "Post a journal entry")
    public Uni<Response> postEntry(PostJournalEntryCommand command) {
        return commandBus.<PostJournalEntryCommand, JournalEntryId>dispatch(command)
                .map(id -> Response.status(Response.Status.CREATED).entity(id).build());
    }

    @GET
    @Operation(summary = "List journal entries (temporarily disabled pending verified ledger authorization)")
    public Response listEntries() {
        return unavailable("Journal listing requires verified principal context, an authorized ledger scope, "
                + "and tenant/ledger predicates applied in the database before rows are read.");
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Get journal entry (temporarily disabled pending verified ledger authorization)")
    public Response getEntry(@PathParam("id") UUID id) {
        return unavailable("Journal detail requires verified principal context, an authorized ledger scope, "
                + "and a tenant/ledger-scoped database lookup.");
    }

    @POST
    @Path("/{id}/approve")
    @Operation(summary = "Approve a journal entry (temporarily disabled pending maker-checker authorization)")
    public Response approveEntry(@PathParam("id") UUID id) {
        return unavailable("Journal approval requires a verified approver principal, tenant/ledger scope, "
                + "separation-of-duties enforcement and atomic journal/outbox persistence.");
    }

    @POST
    @Path("/{id}/reverse")
    @Operation(summary = "Reverse a journal entry (temporarily disabled pending verified authorization)")
    public Response reverseEntry(@PathParam("id") UUID id) {
        return unavailable("Journal reversal requires verified principal context, tenant/ledger scope, "
                + "explicit accounting date, durable idempotency and maker-checker authorization.");
    }

    private static Response unavailable(String message) {
        return Response.status(Response.Status.NOT_IMPLEMENTED).entity(message).build();
    }
}
