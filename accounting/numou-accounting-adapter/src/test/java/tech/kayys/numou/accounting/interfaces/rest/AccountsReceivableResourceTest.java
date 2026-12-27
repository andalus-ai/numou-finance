package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountsReceivableResourceTest {

    @Test
    void allArRoutesFailClosedUntilTrustedScopeAndAtomicPaymentBoundaryExist() {
        AccountsReceivableResource resource = new AccountsReceivableResource();

        assertNotImplemented(resource.register("{}"));
        assertNotImplemented(resource.post("INV-1", "1200", "2150"));
        assertNotImplemented(resource.receivePayment("{}"));
        assertNotImplemented(resource.getById("INV-1"));
    }

    private static void assertNotImplemented(Response response) {
        try (response) {
            assertEquals(Response.Status.NOT_IMPLEMENTED.getStatusCode(), response.getStatus());
        }
    }
}
