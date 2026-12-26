# PSAK / SAK Compliance Traceability Matrix

**Status:** Initial assessment template — no standard marked compliant  
**Baseline date:** 2026-12-26  
**Owner:** Numou Finance Accounting / Standards Governance

## 1. Assessment rules

A standard is not compliant merely because a related module exists or a test passes. Status applies to a specific requirement, entity class, framework release and reporting period.

| Status | Meaning |
| --- | --- |
| NOT_ASSESSED | No sufficient requirement-level review |
| NOT_APPLICABLE | Applicability reviewed; reason and reviewer recorded |
| GAP | Required capability or evidence absent/incorrect |
| PARTIALLY_IMPLEMENTED | Some requirements implemented; known gaps remain |
| IMPLEMENTED_UNTESTED | Implementation identified; adequate tests not run |
| TESTED | Defined tests passed; professional review may remain |
| REVIEWED | Qualified reviewer examined implementation and evidence |
| APPROVED_FOR_REPORTING | Authorized accounting governance approved for stated entity/framework/period |

Do not use one status to imply compliance across every entity or period. NOT_ASSESSED is never a passing state.

## 2. Required requirement-level fields

The maintained machine-readable register must include:
- requirement_id; framework_id; framework_release_id;
- standard_id; current_identifier; legacy_identifier; standard_version_id; requirement_reference;
- requirement_category (scope, recognition, derecognition, measurement, presentation, disclosure, transition, effective-date);
- applicability_predicate; applicability_decision; not_applicable_reason;
- effective_from; effective_to; early_adoption;
- policy_id; policy_version;
- implementation_module; implementation_component;
- test_specification; test_run_id; test_result;
- evidence_reference; reviewer_role; review_decision; reviewed_at;
- status; gap_description; remediation_issue;
- source_publication; source_fingerprint; last_verified_at.

## 3. Initial standards and framework inventory

This is a prioritization seed, not an exhaustive or authoritative catalogue. Identifiers, titles, versions, effective dates and amendments must be checked against current IAI publications before production use.

| Standard / family | Subject area | Initial relevance | Assessment |
| --- | --- | --- | --- |
| PSAK 201 | Presentation of financial statements; legacy PSAK 1 | Preserve legacy reporting regime | NOT_ASSESSED |
| PSAK 118 | Presentation and disclosure in financial statements | Future presentation regime and transition from PSAK 201 | NOT_ASSESSED |
| PSAK 207 | Statement of cash flows; legacy PSAK 2 | Core reporting | NOT_ASSESSED |
| PSAK 202 | Inventories; legacy PSAK 14 | Inventory-holding entities | NOT_ASSESSED |
| PSAK 208 | Accounting policies, estimates and errors; legacy PSAK 25 | Policy and transition governance | NOT_ASSESSED |
| PSAK 109 | Financial instruments; legacy PSAK 71 | Cash, receivables, loans and investments | NOT_ASSESSED |
| PSAK 107 | Financial instrument disclosures; legacy PSAK 7 | Financial instrument disclosures | NOT_ASSESSED |
| PSAK 115 | Revenue from contracts with customers; legacy PSAK 72 | Revenue-generating entities | NOT_ASSESSED |
| PSAK 116 | Leases; legacy PSAK 73 | Lease counterparties | NOT_ASSESSED |
| PSAK 216 | Property, plant and equipment; legacy PSAK 16 | Asset-owning entities | NOT_ASSESSED |
| PSAK 219 | Employee benefits; legacy PSAK 24 | Employers | NOT_ASSESSED |
| PSAK 221 | Foreign exchange; legacy PSAK 10 | Multi-currency entities | NOT_ASSESSED |
| PSAK 236 | Impairment of assets; legacy PSAK 48 | Asset-owning entities | NOT_ASSESSED |
| PSAK 237 | Provisions and contingencies; legacy PSAK 57 | Entities with provisions/contingencies | NOT_ASSESSED |
| PSAK 238 | Intangible assets; legacy PSAK 19 | Intangible-asset owners | NOT_ASSESSED |
| PSAK 212 | Income taxes; legacy PSAK 46 | Taxable entities | NOT_ASSESSED |
| PSAK 110 | Consolidated financial statements; legacy PSAK 65 | Parent/group reporting | NOT_ASSESSED |
| PSAK 338 | Business combinations under common control; legacy PSAK 38 | Relevant group restructurings | NOT_ASSESSED |
| PSAK 117 | Insurance contracts; legacy PSAK 74 | Insurance entities / applicable contracts | NOT_ASSESSED |
| PSAK 119 | Subsidiaries without public accountability: disclosures | Eligible subsidiaries | NOT_ASSESSED |
| SAK EP | Framework for private entities | Eligible private entities | NOT_ASSESSED |
| SAK EMKM | Framework for micro, small and medium entities | Eligible EMKM entities | NOT_ASSESSED |
| SAK Internasional | International reporting framework | Eligible entities selecting this basis | NOT_ASSESSED |
| Sharia PSAK / ISAK family | Sharia transactions and reporting | Applicable Sharia products/contracts | NOT_ASSESSED |
| ISAK family | Interpretations | As applicable to entity/transaction | NOT_ASSESSED |

The seed does not assert that every row is currently effective, every amendment is incorporated, or every entity is subject to every standard. Verify each publication and effective date from the official source register.

## 4. Initial repository mapping — hypotheses to verify

| Requirement area | Candidate existing ownership | Evidence needed |
| --- | --- | --- |
| Standards registry / aliases | No dedicated registry identified in inspected repository documentation | Source search, model and migrations |
| Framework and version resolver | No verified implementation identified | Effective-date and eligibility tests |
| Accounting policy governance | numou-accounting-governance | Policy lifecycle, approvals, persistence and scope |
| Ledger / journal posting | Accounting Domain + Application | Canonical posting and policy integration tests |
| Financial statement presentation | numou-accounting-report and reporting packages | Statement mapping, comparative and output tests |
| Disclosure management | Report / Compliance / Governance candidates | Requirement checklist, evidence and note generation |
| Compliance evaluation | numou-accounting-compliance | Requirement-level result model and evidence persistence |
| Consolidation | numou-accounting-consolidation | Group reporting framework and elimination disclosures |
| Recognition / measurement | Existing Accounting and specialist capabilities | Standard-specific calculation, policy and journal traceability |
| Transition / adoption | No end-to-end capability verified | Opening adjustments, comparative reconciliations and replay tests |

This mapping is provisional. The Accounting Source Audit records centralization and capability ownership defects; candidate modules must not be assumed to implement PSAK behavior.

## 5. Dual presentation regime acceptance matrix

| Scenario | Required behavior | Test evidence |
| --- | --- | --- |
| Historical period governed by PSAK 201 | Resolve PSAK 201 profile and retain issued-report reproducibility | Golden report fixture + registry snapshot |
| Period governed by PSAK 118 | Resolve PSAK 118 profile only when effective/applicable | Golden report fixture + effective-date test |
| Early adoption permitted and elected | Use PSAK 118 only with documented entity election and approval | Election audit + resolver test |
| Early adoption not elected | Retain applicable PSAK 201 basis | Negative resolver test |
| Transition / comparatives | Apply actual transition provisions and required reconciliations | Comparative statements and reconciliation fixtures |
| Amendment published after report issuance | Existing issued report remains reproducible | Immutable snapshot regression |
| Entities with different valid adoption states | Resolve independently; no global cutover assumption | Multi-entity resolver test |

Exact PSAK 118 effective and transition requirements must be verified from official publications and applicable Indonesian endorsement/regulatory material before finalizing tests.

## 6. Minimum resolver test suite

- Effective-date inclusive/exclusive boundaries.
- Reporting periods crossing a standard effective date.
- Early adoption allowed, elected, approved and recorded.
- Early adoption prohibited or not elected.
- Renumbering alias lookup without semantic version substitution.
- Amendment supersession without mutation of historical versions.
- Multiple amendments with distinct effective dates.
- Entity eligibility changes and historical eligibility evidence.
- Framework release selection and transition requirements.
- Missing/ambiguous source metadata fails closed.
- Historical report reproduction from persisted resolved basis.
- Tenant/entity isolation for policy and adoption elections.
- No standard registry mutation by ordinary tenant users.

## 7. Evidence and release gate

A reporting basis cannot be marked APPROVED_FOR_REPORTING until all applicable mandatory requirements are assessed, blocking gaps are closed, policy elections and transition treatments are approved, disclosures/evidence are present, test evidence is linked to the exact implementation revision, qualified reviewer sign-off is recorded and report output is reproducible from its immutable basis snapshot.

The release gate distinguishes technical test status from accounting-policy approval and external audit opinion. Numou must not represent an internal software status as an auditor's opinion or legal certification.
