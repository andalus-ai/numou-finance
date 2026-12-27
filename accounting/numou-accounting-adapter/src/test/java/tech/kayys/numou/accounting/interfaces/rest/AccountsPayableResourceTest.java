package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountsPayableResourceTest {

    @Test
    void allPublicApRoutesFailClosedUntilVerifiedSecurityAndLedgerBoundariesExist() {
        AccountsPayableResource resource = new AccountsPayableResource();

        assertNotImplemented(resource.register(null).await().indefinitely());
        assertNotImplemented(resource.post("invoice-1", "2000", "2150").await().indefinitely());
        assertNotImplemented(resource.getById("invoice-1").await().indefinitely());
    }

    private static void assertNotImplemented(Response response) {
        try (response) {
            assertEquals(Response.Status.NOT_IMPLEMENTED.getStatusCode(), response.getStatus());
        }
    }
}
