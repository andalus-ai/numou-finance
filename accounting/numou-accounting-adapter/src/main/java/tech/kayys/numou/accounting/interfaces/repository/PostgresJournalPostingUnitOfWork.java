package tech.kayys.numou.accounting.interfaces.repository;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.numou.accounting.application.outbox.OutboxEvent;
import tech.kayys.numou.accounting.application.port.JournalPostingUnitOfWork;
import tech.kayys.numou.accounting.application.service.AccountingComplianceEngine;
import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.model.Account;
import tech.kayys.numou.accounting.domain.model.JournalEntry;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Single-connection PostgreSQL commit boundary for journal posting.
 *
 * <p>Account rows are locked and reloaded inside the transaction before balance
 * mutation. Account, journal and outbox writes then share this same connection.</p>
 */
@ApplicationScoped
public final class PostgresJournalPostingUnitOfWork implements JournalPostingUnitOfWork {
    private final DataSource dataSource;
    private final AccountingComplianceEngine complianceEngine;

    @Inject
    public PostgresJournalPostingUnitOfWork(DataSource dataSource, AccountingComplianceEngine complianceEngine) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.complianceEngine = Objects.requireNonNull(complianceEngine, "complianceEngine");
    }

    @Override
    public Uni<Void> commit(JournalEntry entry, List<OutboxEvent> outboxEvents) {
        Objects.requireNonNull(entry, "postedEntry");
        Objects.requireNonNull(outboxEvents, "outboxEvents");
        if (entry.getStatus() != JournalEntry.EntryStatus.POSTED) {
            return Uni.createFrom().failure(new IllegalArgumentException("Only a posted journal can be committed"));
        }
        TenantRef tenant = Objects.requireNonNull(entry.tenantId(), "tenant scope is required");
        LedgerId ledger = Objects.requireNonNull(entry.ledgerId(), "ledger scope is required");
        List<OutboxEvent> events = List.copyOf(outboxEvents);
        for (OutboxEvent event : events) {
            if (!tenant.equals(event.tenantId()) || !ledger.equals(event.ledgerId())) {
                return Uni.createFrom().failure(new IllegalArgumentException(
                        "Outbox event scope must match the journal tenant and ledger"));
            }
        }
        return Uni.createFrom().item(() -> {
            executeCommit(entry, events);
            return (Void) null;
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private void executeCommit(JournalEntry entry, List<OutboxEvent> events) {
        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                applyLockedAccountBalances(connection, entry);
                PostgresJournalEntryRepository.saveWithinTransaction(connection, entry);
                for (OutboxEvent event : events) {
                    PostgresOutboxRepository.save(connection, event);
                }
                connection.commit();
            } catch (Exception failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException("Atomic journal posting failed", failure);
            } finally {
                try {
                    connection.setAutoCommit(previousAutoCommit);
                } catch (SQLException restoreFailure) {
                    // A failed restore must not hide the original commit/rollback outcome.
                }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to execute atomic journal posting transaction", exception);
        }
    }

    private static void applyLockedAccountBalances(Connection connection, JournalEntry entry) throws SQLException {
        Map<String, Account> lockedAccounts = new LinkedHashMap<>();
        List<AccountId> accountIds = entry.getLines().stream()
                .map(JournalEntry.JournalLine::accountId)
                .distinct()
                .sorted(Comparator.comparing(id -> id.value().toString()))
                .toList();

        for (AccountId accountId : accountIds) {
            Account account = PostgresAccountRepository.findByIdForUpdate(
                    connection, entry.tenantId(), entry.ledgerId(), accountId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Account not found in tenant/ledger scope: " + accountId));
            complianceEngine.validateAccount(account);
            lockedAccounts.put(accountId.value().toString(), account);
        }

        for (JournalEntry.JournalLine line : entry.getLines()) {
            Account account = lockedAccounts.get(line.accountId().value().toString());
            if (line.debit().isPositive()) account.debit(line.debit());
            if (line.credit().isPositive()) account.credit(line.credit());
        }
        for (Account account : lockedAccounts.values()) {
            PostgresAccountRepository.save(connection, account);
        }
    }
}
