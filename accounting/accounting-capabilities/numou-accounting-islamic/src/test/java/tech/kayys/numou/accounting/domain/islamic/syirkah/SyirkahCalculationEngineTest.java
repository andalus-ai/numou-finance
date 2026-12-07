package tech.kayys.numou.accounting.domain.islamic.syirkah;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SyirkahCalculationEngineTest {
    private static final LocalDate START = LocalDate.parse("2026-01-01");
    private static final LocalDate END = LocalDate.parse("2026-01-31");
    private final SyirkahCalculationEngine engine = new SyirkahCalculationEngine();

    @Test
    void allocatesProfitByApprovedNisbahAndPreservesTotal() {
        SyirkahContractVersion contract = mudharabah();
        FinancialResult result = result("101.00", "0.00");
        SyirkahCalculationSnapshot snapshot = engine.calculate(
                "calc-profit", contract, result, List.of(),
                LossClassification.notApplicable(), List.of("reconciled-close-1"));

        assertEquals(SyirkahCalculationSnapshot.ResultType.PROFIT, snapshot.resultType());
        assertEquals(new BigDecimal("60.60"), allocation(snapshot, "capital"));
        assertEquals(new BigDecimal("40.40"), allocation(snapshot, "manager"));
        assertEquals(new BigDecimal("101.00"), allocated(snapshot));
        assertEquals(64, snapshot.contentHash().length());
    }

    @Test
    void ordinaryMudharabahLossUsesVerifiedCapitalProviderPositionsOnly() {
        SyirkahContractVersion contract = mudharabah();
        FinancialResult result = result("0.00", "101.00");
        List<CapitalPosition> positions = List.of(
                capital("capital", "1000.00"),
                capital("manager", "0.00"));

        SyirkahCalculationSnapshot snapshot = engine.calculate(
                "calc-loss", contract, result, positions,
                LossClassification.classified(LossCause.ORDINARY_BUSINESS,
                        List.of("loss-evidence-1"), "reviewer",
                        Instant.parse("2026-02-01T10:00:00Z"), "decision-1"),
                List.of("reconciled-close-2"));

        assertEquals(SyirkahCalculationSnapshot.ResultType.LOSS, snapshot.resultType());
        assertEquals(new BigDecimal("101.00"), allocation(snapshot, "capital"));
        assertEquals(new BigDecimal("101.00"), allocated(snapshot));
        assertTrue(snapshot.evidenceIds().containsAll(List.of("loss-evidence-1", "capital-evidence-capital")));
    }

    @Test
    void allegedMisconductNeverAutomaticallyCreatesPartnerDebtOrAllocation() {
        SyirkahCalculationSnapshot snapshot = engine.calculate(
                "calc-review", mudharabah(), result("0.00", "25.00"),
                List.of(capital("capital", "1000.00"), capital("manager", "0.00")),
                LossClassification.classified(LossCause.MISCONDUCT,
                        List.of("investigation-1"), "reviewer",
                        Instant.parse("2026-02-02T10:00:00Z"), "decision-2"),
                List.of("reconciled-close-3"));

        assertEquals(SyirkahCalculationSnapshot.ResultType.RESPONSIBILITY_REVIEW_REQUIRED,
                snapshot.resultType());
        assertTrue(snapshot.allocations().isEmpty());
        assertEquals(new BigDecimal("-25.00"), snapshot.netResult());
    }

    private static SyirkahContractVersion mudharabah() {
        return new SyirkahContractVersion(
                "contract-1", 1, SyirkahType.MUDHARABAH, START, END,
                "USD", 2, LossAllocationMode.CAPITAL_PROVIDER_ONLY,
                "mudharabah-loss-policy", "v1", "policy-approval-1",
                "signed-akad-1", "approver", Instant.parse("2025-12-31T10:00:00Z"),
                List.of(
                        new SyirkahPartyTerms("capital", SyirkahPartyRole.CAPITAL_PROVIDER,
                                ProfitSharingRatio.ofPercent(new BigDecimal("60"))),
                        new SyirkahPartyTerms("manager", SyirkahPartyRole.MANAGING_PARTNER,
                                ProfitSharingRatio.ofPercent(new BigDecimal("40")))));
    }

    private static FinancialResult result(String revenue, String costs) {
        return new FinancialResult(START, END, "USD", 2,
                new BigDecimal(revenue), new BigDecimal(costs),
                new BigDecimal("0.00"), new BigDecimal("0.00"));
    }

    private static CapitalPosition capital(String partyId, String amount) {
        return new CapitalPosition(partyId, new BigDecimal(amount), "USD", 2,
                END, "capital-evidence-" + partyId);
    }

    private static BigDecimal allocation(SyirkahCalculationSnapshot snapshot, String partyId) {
        return snapshot.allocations().stream()
                .filter(a -> a.partyId().equals(partyId))
                .map(PartnerAllocation::amount)
                .findFirst().orElse(BigDecimal.ZERO.setScale(2));
    }

    private static BigDecimal allocated(SyirkahCalculationSnapshot snapshot) {
        return snapshot.allocations().stream().map(PartnerAllocation::amount)
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}
