package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FinancialReportingResourceTest {

    @Test
    void allPublicReportRoutesFailClosedUntilTrustedScopeIsComposed() {
        FinancialReportingResource resource = new FinancialReportingResource();

        assertNotImplemented(resource.getTrialBalance());
        assertNotImplemented(resource.getBalanceSheet());
        assertNotImplemented(resource.getIncomeStatement());
        assertNotImplemented(resource.getCashFlow());
        assertNotImplemented(resource.getShariaFunds());
    }

    private static void assertNotImplemented(Response response) {
        try (response) {
            assertEquals(Response.Status.NOT_IMPLEMENTED.getStatusCode(), response.getStatus());
        }
    }
}
