package tech.kayys.numou.accounting.application.tenant;

import tech.kayys.numou.accounting.domain.scope.AccountingScope;

/**
 * Resolves the complete ownership scope for one accounting operation.
 *
 * <p>Implementations must obtain tenant, company, ledger and fiscal period
 * from a verified server-side execution context and enforce that the caller
 * is authorized for the selected company and ledger. This is not a request
 * DTO mapper: scope values supplied by an untrusted body or query parameter
 * must not be trusted.</p>
 *
 * <p>Implementations must fail closed when any dimension is absent or
 * unauthorized. Background jobs must establish an explicit trusted execution
 * context before invoking application services.</p>
 */
@FunctionalInterface
public interface AccountingScopeProvider {

    AccountingScope requireScope();
}
