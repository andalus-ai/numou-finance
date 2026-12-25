package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Financial report endpoints are quarantined until tenant and ledger scope
 * are resolved from verified request context and an authorization decision.
 * Client-supplied X-Tenant-ID/X-Ledger-ID headers are selectors, not proof.
 */
@Path("/api/v1/accounting/reports")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Financial Reporting API", description = "Report routes pending verified tenant and ledger authorization")
public class FinancialReportingResource {

    @GET
    @Path("/trial-balance")
    @Operation(summary = "Trial balance (disabled pending verified tenant/ledger authorization)")
    public Response getTrialBalance() {
        return unavailable();
    }

    @GET
    @Path("/balance-sheet")
    @Operation(summary = "Balance sheet (disabled pending verified tenant/ledger authorization)")
    public Response getBalanceSheet() {
        return unavailable();
    }

    @GET
    @Path("/income-statement")
    @Operation(summary = "Income statement (disabled pending verified tenant/ledger authorization)")
    public Response getIncomeStatement() {
        return unavailable();
    }

    @GET
    @Path("/cash-flow")
    @Operation(summary = "Cash flow statement (disabled pending verified tenant/ledger authorization)")
    public Response getCashFlow() {
        return unavailable();
    }

    @GET
    @Path("/sharia-funds")
    @Operation(summary = "Sharia funds statement (disabled pending verified tenant/ledger authorization)")
    public Response getShariaFunds() {
        return unavailable();
    }

    private static Response unavailable() {
        return Response.status(Response.Status.NOT_IMPLEMENTED)
                .entity("Financial reporting requires verified principal context, authorized tenant/ledger scope, "
                        + "and scope-enforced report data access. Client-supplied tenant or ledger headers are not trusted.")
                .build();
    }
}
