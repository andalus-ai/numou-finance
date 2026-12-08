package tech.kayys.numou.accounting.domain.islamic;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Auditable corporate Zakat assessment using a net-asset base and gold Nisab. */
public record ZakatCalculation(
        boolean nisabMet,
        BigDecimal zakatBase,
        BigDecimal nisabThreshold,
        BigDecimal zakatPayable
) {
    private static final int MONEY_SCALE = 2;
    private static final BigDecimal LUNAR_YEAR_RATE = new BigDecimal("0.025");
    private static final BigDecimal SOLAR_YEAR_RATE = new BigDecimal("0.02577");

    public ZakatCalculation {
        zakatBase = money(zakatBase, "zakatBase");
        nisabThreshold = money(nisabThreshold, "nisabThreshold");
        zakatPayable = money(zakatPayable, "zakatPayable");
        if (nisabThreshold.signum() <= 0) throw new IllegalArgumentException("nisabThreshold must be positive");
        if (zakatBase.signum() < 0 || zakatPayable.signum() < 0) {
            throw new IllegalArgumentException("Zakat base and payable amount must not be negative");
        }
        if (nisabMet != (zakatBase.compareTo(nisabThreshold) >= 0)) {
            throw new IllegalArgumentException("nisabMet must agree with the base and threshold");
        }
        if (!nisabMet && zakatPayable.signum() != 0) {
            throw new IllegalArgumentException("Zakat is not due when the Nisab threshold is not met");
        }
    }

    public static ZakatCalculation calculate(
            BigDecimal currentAssets,
            BigDecimal currentLiabilities,
            BigDecimal nisabThreshold,
            boolean solarCalendar
    ) {
        BigDecimal assets = nonNegative(currentAssets, "currentAssets");
        BigDecimal liabilities = nonNegative(currentLiabilities, "currentLiabilities");
        BigDecimal threshold = money(Objects.requireNonNull(nisabThreshold, "nisabThreshold"), "nisabThreshold");
        if (threshold.signum() <= 0) throw new IllegalArgumentException("nisabThreshold must be positive");

        BigDecimal netAssets = assets.subtract(liabilities).max(BigDecimal.ZERO)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        boolean met = netAssets.compareTo(threshold) >= 0;
        BigDecimal payable = met
                ? netAssets.multiply(solarCalendar ? SOLAR_YEAR_RATE : LUNAR_YEAR_RATE)
                    .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(MONEY_SCALE);
        return new ZakatCalculation(met, netAssets, threshold, payable);
    }

    private static BigDecimal nonNegative(BigDecimal value, String name) {
        BigDecimal amount = money(Objects.requireNonNull(value, name), name);
        if (amount.signum() < 0) throw new IllegalArgumentException(name + " must not be negative");
        return amount;
    }

    private static BigDecimal money(BigDecimal value, String name) {
        try {
            return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(name + " cannot be represented as a monetary amount", ex);
        }
    }
}
