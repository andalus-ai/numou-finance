package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountResourceTest {

    @Test
    void allAccountRoutesFailClosedUntilTrustedScopeAndAuthorizationAreComposed() {
        AccountResource resource = new AccountResource();

        assertNotImplemented(resource.listAccounts());
        assertNotImplemented(resource.getAccount("00000000-0000-0000-0000-000000000001"));
        assertNotImplemented(resource.createAccount("{}"));
        assertNotImplemented(resource.deactivateAccount("00000000-0000-0000-0000-000000000001"));
    }

    private static void assertNotImplemented(Response response) {
        try (response) {
            assertEquals(Response.Status.NOT_IMPLEMENTED.getStatusCode(), response.getStatus());
        }
    }
}
