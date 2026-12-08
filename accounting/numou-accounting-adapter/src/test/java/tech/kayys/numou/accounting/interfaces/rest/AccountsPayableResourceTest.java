package tech.kayys.numou.accounting.interfaces.rest;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.kayys.numou.accounting.application.ap.ApInvoiceAuthorizationPort;
import tech.kayys.numou.accounting.application.ap.ApInvoiceOperation;
import tech.kayys.numou.accounting.application.ap.ApInvoiceService;
import tech.kayys.numou.accounting.application.ap.ApRequestContext;
import tech.kayys.numou.accounting.application.ap.ApRequestContextProvider;
import tech.kayys.numou.accounting.domain.ap.VendorInvoice;
import tech.kayys.numou.accounting.domain.ap.VendorInvoiceScope;
import tech.kayys.numou.accounting.payables.infrastructure.InMemoryVendorInvoiceRepository;
import tech.kayys.numou.accounting.interfaces.rest.dto.RegisterVendorInvoiceRequest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AccountsPayableResourceTest {

    private AccountsPayableResource resource;
    private List<ApInvoiceOperation> authorizedOperations;
    private List<VendorInvoiceScope> authorizedScopes;

    @BeforeEach
    void setUp() {
        var repo = new InMemoryVendorInvoiceRepository();
        authorizedOperations = new ArrayList<>();
        authorizedScopes = new ArrayList<>();

        ApRequestContextProvider contextProvider =
                () -> new ApRequestContext("tenant-1", "actor-1");
        ApInvoiceAuthorizationPort authorization = (actor, scope, operation) -> {
            assertEquals("tenant-1", actor.tenantId());
            assertEquals("actor-1", actor.actorId());
            authorizedScopes.add(scope);
            authorizedOperations.add(operation);
        };

        resource = new AccountsPayableResource();
        resource.apService = new ApInvoiceService(repo, contextProvider, authorization);
    }

    @Test
    void testRegisterAndPostVendorInvoiceWithinTrustedTenantContext() {
        var line = new RegisterVendorInvoiceRequest.InvoiceLineDto(
                "L1", "6000", "Office Supplies",
                new BigDecimal("100.00"), new BigDecimal("11.00"));
        var req = new RegisterVendorInvoiceRequest(
                "INV-V01", "COMPANY-01", "LEDGER-01", "PERIOD-2026-12",
                "VEND-01", "SUPPLIER-REF-01", "USD", List.of(line));

        Response response = resource.register(req).await().indefinitely();
        assertEquals(201, response.getStatus());
        VendorInvoice registered = (VendorInvoice) response.getEntity();
        assertEquals("INV-V01", registered.id().value());
        assertEquals("tenant-1", registered.scope().tenantId());
        assertEquals("COMPANY-01", registered.scope().companyId());
        assertEquals("LEDGER-01", registered.scope().ledgerId());
        assertEquals("PERIOD-2026-12", registered.scope().periodId());

        Response postResponse = resource.post("INV-V01", "2000", "2150").await().indefinitely();
        assertEquals(200, postResponse.getStatus());
        VendorInvoice posted = (VendorInvoice) postResponse.getEntity();
        assertEquals("POSTED", posted.status().name());

        Response getResponse = resource.getById("INV-V01").await().indefinitely();
        assertEquals(200, getResponse.getStatus());
        VendorInvoice fetched = (VendorInvoice) getResponse.getEntity();
        assertEquals("INV-V01", fetched.id().value());
        assertEquals("POSTED", fetched.status().name());

        assertEquals(List.of(
                ApInvoiceOperation.REGISTER,
                ApInvoiceOperation.POST,
                ApInvoiceOperation.READ
        ), authorizedOperations);
        assertEquals(3, authorizedScopes.size());
        assertTrue(authorizedScopes.stream().allMatch(scope ->
                "tenant-1".equals(scope.tenantId())
                        && "COMPANY-01".equals(scope.companyId())
                        && "LEDGER-01".equals(scope.ledgerId())
                        && "PERIOD-2026-12".equals(scope.periodId())));
    }
}
