# PSAK and SAK Versioned Compliance Architecture

**Status:** Proposed architecture baseline  
**Date:** 2026-12-26  
**Scope:** Numou Finance Accounting and financial reporting

## 1. Purpose and decision

Numou Finance must support applicable Indonesian financial reporting requirements across historical, current and future reporting periods. Compliance is evaluated against the standards and amendments applicable to the entity and reporting period, not whichever version is newest when a report is generated.

**Architecture decision: one canonical ledger, multiple versioned reporting-framework profiles and policy implementations.** PSAK versions must not create parallel general ledgers.

This document is an engineering architecture, not evidence that Numou currently complies with any PSAK/SAK standard. Normative requirements, titles, effective dates, eligibility and transition rules must be verified against authoritative IAI publications and applicable regulation before production use.

## 2. Non-negotiable principles

1. **One canonical ledger.** Framework-specific recognition and measurement services create journals through the canonical Accounting posting use case.
2. **Frameworks are profiles, not separate engines.** SAK Indonesia, SAK EP, SAK EMKM, SAK Internasional and applicable Sharia standards are selectable reporting bases subject to eligibility.
3. **Immutable standard versions.** Never overwrite an issued standard version or amendment. New publications create new records and explicit relationships.
4. **Deterministic effective-date resolution.** Select requirements using reporting period, entity eligibility, jurisdiction, permitted early-adoption election, transition rules and approved policies.
5. **Historical reproducibility.** Issued reports remain reproducible from ledger snapshot, framework profile, standards snapshot, policy versions, mapping versions, valuation inputs and report build version.
6. **Presentation changes do not rewrite source accounting.** PSAK 201 and PSAK 118 are separate presentation regimes over the same ledger facts.
7. **Fail closed.** Missing standard metadata, policy, applicability decision, transition treatment or disclosure evidence is an unresolved gap, never an implicit pass.
8. **Human governance.** Qualified reviewers approve interpretations, policies, elections and compliance sign-off. Software does not replace professional judgement or external audit.
9. **Respect source licensing.** Store metadata, licensed references and implementation summaries; do not copy copyrighted IAI standard text into source control without rights.

## 3. Reporting framework model

Represent reporting frameworks independently from individual standards:

- SAK Indonesia, including applicable PSAK/ISAK corpus.
- SAK Indonesia for Entitas Privat (SAK EP).
- SAK Indonesia for EMKM.
- SAK Internasional, where the entity is eligible and has selected it.
- Applicable Sharia accounting standards and interpretations, according to transaction and entity applicability.

Framework eligibility, exact release names, effective dates and transition rules are authoritative-data inputs. Do not assume an entity can freely choose any framework.

A framework profile records jurisdiction, reporting basis, entity category and eligibility evidence, reporting currency, annual period, comparative periods, standards catalogue snapshot, approved policies, elections, adoption state and required statements/disclosures.

Where an entity has multiple valid reporting obligations, produce distinct reporting outputs over the canonical books with explicit adjustment and reconciliation layers. Do not duplicate operational postings to create different reports.

## 4. Versioned standards registry

### 4.1 Core records

**Standard**
- Stable internal ID, issuing body, standards family and current identifier/title.
- Legacy identifiers and renumbering aliases.
- Type: PSAK, ISAK, SAK EP section, SAK EMKM section, IFRS/IAS reference, interpretation, amendment.
- Authoritative publication reference and source metadata.

**StandardVersion**
- Immutable version ID and parent Standard ID.
- Publication date, effective-from/effective-to and applicability conditions.
- Early-adoption permission and election requirements.
- Status: issued, effective, superseded, withdrawn or draft. Drafts cannot drive production compliance.
- Source-document fingerprint and official reference.
- Predecessor, successor, amendment and transition relationships.

**Requirement**
- Stable requirement ID within a standard version.
- Category: scope, recognition, derecognition, measurement, presentation, disclosure, transition or effective date.
- Applicability predicate and exclusions.
- Implementation summary and expected evidence.
- Linked policy, calculation, report, control and test.
- Review status and reviewer role.

**StandardAlias**
- Legacy number/title and current number/title.
- Relationship type: renumbered, replaced, amended, superseded or related.
- Effective date and authoritative source.
- Renumbering must not be mistaken for a substantive amendment.

**FrameworkRelease**
- Framework and release ID, included standard versions, effective period, eligibility and transition references, publication source and approval.

### 4.2 Version selection

The resolver accepts explicit reporting context and returns an immutable Resolved Reporting Basis containing:
- verified reporting entity and classification;
- framework profile and reporting period;
- selected standard versions and amendments;
- approved early-adoption elections;
- transition rules and comparative basis;
- policy and mapping versions;
- unresolved applicability decisions.

The resolver must be deterministic for identical versioned inputs. Persist its resolution snapshot with every issued reporting package. Never resolve a historical report against the latest registry state.

### 4.3 Amendments and future changes

An amendment is an immutable release event, not an in-place update. It may amend requirements, add disclosures, change effective dates, provide transition relief, permit early adoption or supersede a prior version.

Support overlapping effective dates and different adoption dates by entity. Future-dated amendments may be loaded and tested but must not affect a reporting basis before their effective date unless valid early adoption is explicitly elected.

## 5. Accounting policy and rule execution

Keep policy separate from standard metadata. A versioned Accounting Policy records policy ID/version, entity/framework applicability, linked standard requirements, selected treatment and rationale, elections, effective period, approver, approval time, evidence and calculation/mapping implementation version.

Policy changes must not mutate historical transactions or posted journals. Apply changes prospectively or through controlled transition/adjustment workflows as the applicable standard requires.

Recognition and measurement services call the canonical journal-posting use case. Preserve calculation provenance: source facts, inputs, currency, scale, rounding mode, rate/valuation source, effective time, policy version, standard requirement IDs and generated journal references.

Do not create an unrestricted generic expression engine for accounting logic. Use bounded, typed and testable policy implementations.

## 6. Dual-regime presentation: PSAK 201 and PSAK 118

Represent PSAK 201 and PSAK 118 as separate reporting presentation profiles with effective-date and transition rules.

- Preserve the PSAK 201 profile for periods where it applies.
- Add a PSAK 118 profile for periods where it becomes applicable, including permitted early adoption.
- Support parallel report generation during transition without changing the underlying ledger.
- Version category/subtotal mappings, statement line items, aggregation, disaggregation, management-defined performance measures where required, and related disclosures.
- Preserve comparative information and reconciliations required by the applicable transition provisions.
- Record the profile and policy set used for every issued statement.

Do not assume one global cutover date for every entity. Resolve effective date, eligibility, early adoption and transition treatment from authoritative publications and the entity's approved reporting basis.

## 7. Compliance evaluation and evidence

Evaluate compliance at requirement level, not only standard level.

Allowed states:
- NOT_ASSESSED
- NOT_APPLICABLE (reason and reviewer required)
- GAP
- PARTIALLY_IMPLEMENTED
- IMPLEMENTED_UNTESTED
- TESTED
- REVIEWED
- APPROVED_FOR_REPORTING

Each evaluation records entity, framework, period, standard version, requirement, applicability rationale, implementation component/source revision, test specification/run/result, policy approval, evidence references, reviewer/decision/time, limitations and remediation issue.

A passing unit test is not proof of full standard compliance. Some requirements need entity-specific data, policy judgement, disclosure evidence, legal review or audit evidence. Never count NOT_ASSESSED as passing.

## 8. Logical capability boundaries

Fit these responsibilities into existing Accounting structure. Do not create a module for every noun or duplicate Governance/Compliance/Report capabilities.

| Logical capability | Responsibility | Boundary |
| --- | --- | --- |
| Standards Registry | Standards, releases, aliases, effective dates and applicability metadata | No ledger writes |
| Reporting Basis Resolver | Resolve framework/version set for entity and period | Deterministic domain/application service |
| Accounting Policy Governance | Policy proposals, approvals, elections and evidence | Reuse existing Governance/Compliance where appropriate |
| Recognition & Measurement | Standard-specific calculations and accounting events | Post through canonical Accounting use case |
| Presentation & Disclosure | Versioned statements, line mappings and disclosure checklists | Read models; no source ledger mutation |
| Transition Management | Adoption, comparative reconciliation and opening adjustments | Controlled journal workflow; immutable evidence |
| Compliance Evaluation | Requirement-to-code/test/evidence traceability and exceptions | Reuse existing Compliance capability where appropriate |

Before adding artifacts, inventory existing accounting governance, report, compliance, domain and application packages. Extend or refactor existing ownership rather than creating duplicate engines.

## 9. Persistence, API and security

- Use immutable IDs and optimistic versioning for registry, policy, resolution and evidence records.
- Keep globally curated standards metadata separate from tenant-specific elections, policies, applicability decisions and evidence.
- Use canonical AccountingScope for ledger-scoped records; standards metadata may be globally shared and read-only.
- Expose stable IDs and explicit version fields. A client-supplied standard version is not proof of applicability.
- Publish versioned events for standard publication, policy approval, basis resolution, compliance evaluation and report issuance.
- Events carry schema version, entity/tenant context where applicable, correlation/causation and idempotency metadata.
- Preserve append-only audit history.
- Only designated standards administrators publish registry releases.
- Policy elections and applicability overrides require authorization, reason, evidence and approval.
- Report issuance requires mandatory requirements evaluated and blocking gaps resolved or formally escalated. An exception records risk; it does not waive a mandatory requirement.
- Separate preparer, approver and issuer roles for material decisions.

## 10. Implementation sequence

1. **M2.1 — Standards inventory:** identify framework families, standard IDs, legacy aliases, versions, amendments, effective dates and transition notes; validate against current IAI publications.
2. **M2.2 — Requirement traceability:** decompose applicable standards into atomic requirements and map existing code, tests, reports and evidence.
3. **M2.3 — Registry and resolver:** immutable metadata, alias graph, effective-date resolution and entity eligibility.
4. **M2.4 — Dual presentation profiles:** preserve PSAK 201 and add PSAK 118 as separate profiles; implement period selection and comparative transition.
5. **M2.5 — Policy governance and evidence:** policy versions, elections, approvals and audit.
6. **M2.6 — Recognition/measurement:** standard-specific calculations prioritized by target industries.
7. **M2.7 — Compliance evaluation:** evidence collection, exceptions and report-release gates.
8. **M2.8 — Independent validation:** specialist review, sample statements, external audit feedback and clean consumer build.

## 11. Acceptance criteria

- Historical reports resolve to the exact framework and versions applicable to their reporting basis.
- Renumbering preserves legacy lookup without falsely creating a substantive accounting change.
- Amendments do not mutate prior versions or previously issued reports.
- Different entities can use different eligible frameworks and valid adoption dates.
- PSAK 201 and PSAK 118 reports can be generated for applicable periods from the same canonical ledger with controlled transition/comparative treatment.
- Missing policy, unresolved applicability or mandatory disclosure is a blocking gap.
- Every result traces to requirement, implementation revision, tests, evidence and reviewer.
- Recognition/measurement changes use canonical posting and preserve calculation provenance.
- Tests cover effective-date boundaries, early adoption, supersession, aliases, historical reproducibility and tenant isolation.
- Module existence, test count or a percentage score alone never establishes PSAK compliance.

## 12. Authoritative-source control

The registry owner maintains a source register for current IAI publications and applicable regulatory instruments. Verify official standard text/amendments, effective and early-adoption dates, transition/comparatives, framework eligibility, numbering/legacy aliases and regulatory adoption status.

This architecture is not the authoritative accounting standard. All normative content and requirement interpretations require qualified Indonesian accounting-professional review against applicable official publications before production use.
