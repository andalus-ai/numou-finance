# PSAK Registry Domain Implementation

**Status:** Initial domain implementation; not production compliance  
**Branch:** feat/psak-versioned-registry-resolver

## Implemented

The existing `numou-accounting-compliance` capability now contains a first pure-domain implementation:

- `ReportingFramework`: SAK Indonesia, SAK EP, SAK EMKM, SAK Internasional and Sharia reporting framework identifiers.
- `AccountingStandardVersion`: immutable release metadata with publication/effective dates, optional early-adoption date, exclusive end date and release status.
- `StandardIdentifierAlias` and `StandardIdentifierAliasIndex`: time-aware legacy identifier lookup that does not silently substitute a standard version.
- `ReportingBasisRequest`: explicit entity, framework, reporting period, verified eligibility set and early-adoption election.
- `ReportingBasisResolver`: deterministic period-start resolution, duplicate release protection and overlap rejection.
- `ResolvedReportingBasis`: immutable selected-standard snapshot suitable for persistence with an issued report.
- `AccountingStandardsRegistry`: small facade combining alias lookup and basis resolution.

## Deliberate limitations

This is the domain foundation only. It does not yet provide:
- PostgreSQL persistence, migrations, repository ports or publication workflows;
- authoritative, exhaustive PSAK/ISAK/SAK EP/SAK EMKM catalogue data;
- entity-eligibility verification or authorization (the request must be constructed from trusted server-side policy/context);
- requirement-level controls, accounting-policy approvals, disclosures or report issuance gates;
- PSAK 118 transition calculations or actual statement line mapping;
- external audit or professional accounting sign-off.

No standard is marked compliant by this implementation.

## Effective-date semantics

The resolver selects releases by the reporting period start date. A release is applicable when the period begins on/after its effective date and before its exclusive end date. Early adoption is opt-in on the request and requires an explicit early-adoption date on the release. A withdrawn or draft release cannot be selected. A superseded release must have an exclusive end date.

If two releases of the same standard are simultaneously applicable in the same framework, resolution fails rather than selecting one arbitrarily.

## PSAK 201 / PSAK 118

The registry supports separate standard identifiers and releases. The official IAI announcement states PSAK 118 replaces PSAK 201 and is effective for annual periods beginning on 1 January 2027. The catalogue must therefore model the historical PSAK 201 release window and PSAK 118 release window as separately curated records, after reviewers verify all effective-date and transition details from the official publication.

Official reference: https://web.iaiglobal.or.id/Berita-IAI/detail/pengesahan_psak_118_penyajian_dan_pengungkapan_dalam_laporan_keuangan

## Tests added

- PSAK 201 / PSAK 118 period-start selection.
- Explicit early-adoption opt-in.
- Framework eligibility fail-closed behavior.
- Overlapping release rejection.
- Duplicate version ID rejection.
- Time-aware legacy identifier aliasing.

The repository root build and tests must be run in a checkout with the published Numou parent and required dependencies available. This change has not been locally compiled in this environment.
