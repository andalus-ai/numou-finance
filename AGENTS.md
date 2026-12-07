# Numou Finance Contributor and Agent Guidelines

These rules complement the [Numou Core contributor guidelines](https://github.com/andalus-ai/numu/blob/main/AGENTS.md). Treat repository code and tests as the current implementation; architecture targets are not proof of completeness.

## Before changing code

1. Identify the financial invariant and its owning Finance capability.
2. Inspect the relevant public contract, implementation, tests, migrations, Maven parent and consumers.
3. Preserve existing artifact coordinates and public behavior unless a reviewed migration explicitly changes them.
4. Prefer a coherent milestone-sized change with tests and documented acceptance criteria.

## Financial boundaries

- Accounting owns journals, posting, fiscal periods, close and financial statements.
- Payment owns payment execution and provider lifecycle; it does not own accounting or wallet balances.
- Wallet owns account balance policy, holds and immutable movements; it is not a payment-method abstraction.
- Billing owns invoices and billing obligations; revenue recognition remains a distinct accounting policy/process.
- Budget owns plans, commitments, controls and availability; it does not execute procurement or spend.
- Treasury owns liquidity, cash positioning and treasury operations.
- Tax owns tax calculation/filing contracts; tax rules must be effective-dated and jurisdiction-aware.
- Syirkah finance owns financial agreement terms, allocation, profit distribution, loss/liability settlement and accounting integration. Preserve contract revisions and settlement replay safety.
- Source capabilities own source facts (orders, procurement, bookings, delivery, workforce eligibility); Finance consumes stable references and owns the financial consequence.

Do not create a second `Money` value object. Shared neutral Money primitives remain in Numou Core/Foundation.

## Reliability and security

- Scope all tenant-owned reads/writes and uniqueness constraints by tenant where appropriate.
- Enforce authorization at application boundaries; an identifier or tenant context is not authorization.
- Side-effecting commands require durable idempotency and explicit replay semantics.
- Use transactional outbox/inbox patterns where reliable event delivery is required. Do not emit duplicate financial events on a replay that caused no new ledger movement.
- Keep journal posting balanced and immutable after posting; corrections use explicit reversal/adjustment flows.
- Preserve currency, scale, rounding mode and effective-date semantics. Never use binary floating point for money.
- Keep audit actor, source reference, correlation/causation and revision data.
- Do not log credentials, payment secrets or sensitive provider payloads.

## Dependency and packaging rules

- Domain modules must not depend on REST, CDI, JDBC, brokers, cloud SDKs or provider SDKs.
- Application modules depend on domain contracts and ports.
- Infrastructure adapters implement ports and remain optional to consumers.
- Cross-repository consumers use published public contracts, never private packages or shared database tables.
- Avoid cyclic capability dependencies and duplicate ownership.
- The repository root Maven reactor is the canonical local build entry point.
- Do not add dependencies to the root aggregator merely to make them transitively available everywhere.

## Verification

- Add unit tests for domain invariants and state transitions.
- Add adapter/integration tests for persistence, callback verification, transaction boundaries and outbox behavior.
- Test tenant isolation, idempotency, replay, failure/retry and concurrent updates where applicable.
- Run the narrowest module tests, then `mvn -B -ntp verify` from the repository root.
- Report dependency-resolution or environment failures separately from code/test failures. Never claim unrun tests passed.

## Pull requests

Explain ownership, behavior, data/event/API compatibility, security and tenant implications, tests run, and unresolved risks. Do not merge PRs or make destructive changes without explicit user authorization.
