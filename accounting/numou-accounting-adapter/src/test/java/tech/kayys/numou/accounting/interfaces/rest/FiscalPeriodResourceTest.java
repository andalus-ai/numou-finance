package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FiscalPeriodResourceTest {

    @Test
    void allFiscalPeriodRoutesFailClosedUntilTrustedScopeAndAuthorizationAreComposed() {
        FiscalPeriodResource resource = new FiscalPeriodResource();

        assertNotImplemented(resource.listPeriods());
        assertNotImplemented(resource.closePeriod("period-1"));
        assertNotImplemented(resource.lockPeriod("period-1"));
        assertNotImplemented(resource.reopenPeriod("period-1"));
        assertNotImplemented(resource.yearEndClose("{}"));
    }

    private static void assertNotImplemented(Response response) {
        try (response) {
            assertEquals(Response.Status.NOT_IMPLEMENTED.getStatusCode(), response.getStatus());
        }
    }
}
