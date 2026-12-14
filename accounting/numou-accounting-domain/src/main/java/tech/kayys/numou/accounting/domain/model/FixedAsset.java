package tech.kayys.numou.accounting.domain.model;

import tech.kayys.numou.accounting.domain.identifier.AccountId;
import tech.kayys.numou.accounting.domain.identifier.FixedAssetId;
import tech.kayys.numou.accounting.domain.ledger.LedgerId;
import tech.kayys.numou.accounting.domain.multitenancy.TenantRef;
import tech.kayys.numou.foundation.domain.entity.AbstractAggregateRoot;
import tech.kayys.numou.foundation.domain.valueobject.Money;
import tech.kayys.numou.foundation.domain.valueobject.ValueObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;

/** Tenant- and ledger-owned fixed asset with durable depreciation state. */
public final class FixedAsset extends AbstractAggregateRoot<FixedAssetId> {
    public enum DepreciationMethod implements ValueObject {
        STRAIGHT_LINE,
        DECLINING_BALANCE
    }

    private final FixedAssetId id;
    private final TenantRef tenantId;
    private final LedgerId ledgerId;
    private final String assetNumber;
    private final String name;
    private final AccountId assetAccountId;
    private final AccountId accumulatedDepreciationAccountId;
    private final AccountId depreciationExpenseAccountId;
    private final Money acquisitionCost;
    private final Money salvageValue;
    private final int usefulLifeMonths;
    private final DepreciationMethod depreciationMethod;
    private final LocalDate acquisitionDate;
    private Money currentBookValue;
    private int depreciatedMonths;
    private int version;

    public FixedAsset(
            FixedAssetId id,
            TenantRef tenantId,
            LedgerId ledgerId,
            String assetNumber,
            String name,
            AccountId assetAccountId,
            AccountId accumulatedDepreciationAccountId,
            AccountId depreciationExpenseAccountId,
            Money acquisitionCost,
            Money salvageValue,
            int usefulLifeMonths,
            DepreciationMethod depreciationMethod,
            LocalDate acquisitionDate
    ) {
        this(id, tenantId, ledgerId, assetNumber, name, assetAccountId,
                accumulatedDepreciationAccountId, depreciationExpenseAccountId,
                acquisitionCost, salvageValue, usefulLifeMonths, depreciationMethod,
                acquisitionDate, acquisitionCost, 0, 0);
    }

    private FixedAsset(
            FixedAssetId id, TenantRef tenantId, LedgerId ledgerId,
            String assetNumber, String name, AccountId assetAccountId,
            AccountId accumulatedDepreciationAccountId, AccountId depreciationExpenseAccountId,
            Money acquisitionCost, Money salvageValue, int usefulLifeMonths,
            DepreciationMethod depreciationMethod, LocalDate acquisitionDate,
            Money currentBookValue, int depreciatedMonths, int version
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.ledgerId = Objects.requireNonNull(ledgerId, "ledgerId");
        this.assetNumber = requireText(assetNumber, "assetNumber");
        this.name = requireText(name, "name");
        this.assetAccountId = Objects.requireNonNull(assetAccountId, "assetAccountId");
        this.accumulatedDepreciationAccountId = Objects.requireNonNull(
                accumulatedDepreciationAccountId, "accumulatedDepreciationAccountId");
        this.depreciationExpenseAccountId = Objects.requireNonNull(
                depreciationExpenseAccountId, "depreciationExpenseAccountId");
        this.acquisitionCost = Objects.requireNonNull(acquisitionCost, "acquisitionCost");
        this.salvageValue = Objects.requireNonNull(salvageValue, "salvageValue");
        this.usefulLifeMonths = usefulLifeMonths;
        this.depreciationMethod = Objects.requireNonNull(depreciationMethod, "depreciationMethod");
        this.acquisitionDate = Objects.requireNonNull(acquisitionDate, "acquisitionDate");
        this.currentBookValue = Objects.requireNonNull(currentBookValue, "currentBookValue");
        this.depreciatedMonths = depreciatedMonths;
        this.version = version;
        validateState();
    }

    public static FixedAsset reconstitute(
            FixedAssetId id, TenantRef tenantId, LedgerId ledgerId,
            String assetNumber, String name, AccountId assetAccountId,
            AccountId accumulatedDepreciationAccountId, AccountId depreciationExpenseAccountId,
            Money acquisitionCost, Money salvageValue, int usefulLifeMonths,
            DepreciationMethod depreciationMethod, LocalDate acquisitionDate,
            Money currentBookValue, int depreciatedMonths, long version
    ) {
        return new FixedAsset(id, tenantId, ledgerId, assetNumber, name, assetAccountId,
                accumulatedDepreciationAccountId, depreciationExpenseAccountId,
                acquisitionCost, salvageValue, usefulLifeMonths, depreciationMethod,
                acquisitionDate, currentBookValue, depreciatedMonths, version);
    }

    @Override public FixedAssetId id() { return id; }
    public FixedAssetId getId() { return id; }
    public TenantRef tenantId() { return tenantId; }
    public TenantRef getTenantId() { return tenantId; }
    public LedgerId ledgerId() { return ledgerId; }
    public LedgerId getLedgerId() { return ledgerId; }
    public String getAssetNumber() { return assetNumber; }
    public String getName() { return name; }
    public AccountId getAssetAccountId() { return assetAccountId; }
    public AccountId getAccumulatedDepreciationAccountId() { return accumulatedDepreciationAccountId; }
    public AccountId getDepreciationExpenseAccountId() { return depreciationExpenseAccountId; }
    public Money getAcquisitionCost() { return acquisitionCost; }
    public Money getSalvageValue() { return salvageValue; }
    public int getUsefulLifeMonths() { return usefulLifeMonths; }
    public DepreciationMethod getDepreciationMethod() { return depreciationMethod; }
    public LocalDate getAcquisitionDate() { return acquisitionDate; }
    public Money getCurrentBookValue() { return currentBookValue; }
    public int getDepreciatedMonths() { return depreciatedMonths; }
    @Override public int getVersion() { return version; }

    public Money calculateMonthlyDepreciation() {
        BigDecimal remaining = currentBookValue.amount().subtract(salvageValue.amount());
        int remainingMonths = usefulLifeMonths - depreciatedMonths;
        if (remainingMonths <= 0 || remaining.signum() <= 0) {
            return Money.zero(acquisitionCost.currency());
        }
        BigDecimal monthly;
        if (depreciationMethod == DepreciationMethod.STRAIGHT_LINE) {
            // Divide the remaining depreciable balance by remaining periods to
            // ensure the final period reaches salvage value despite rounding.
            monthly = remaining.divide(BigDecimal.valueOf(remainingMonths), 2, RoundingMode.HALF_UP);
        } else {
            BigDecimal rate = BigDecimal.valueOf(2)
                    .divide(BigDecimal.valueOf(usefulLifeMonths), 12, RoundingMode.HALF_UP);
            monthly = currentBookValue.amount().multiply(rate).setScale(2, RoundingMode.HALF_UP);
        }
        if (monthly.compareTo(remaining) > 0) monthly = remaining;
        return Money.of(monthly, acquisitionCost.currency());
    }

    public void applyMonthlyDepreciation(Money depreciationAmount) {
        Objects.requireNonNull(depreciationAmount, "depreciationAmount");
        if (!acquisitionCost.currency().equals(depreciationAmount.currency())) {
            throw new IllegalArgumentException("Depreciation currency must match the asset currency");
        }
        if (depreciationAmount.amount().signum() <= 0) {
            throw new IllegalArgumentException("Depreciation amount must be positive");
        }
        if (depreciatedMonths >= usefulLifeMonths) {
            throw new IllegalStateException("Asset has reached the end of its useful life");
        }
        Money remaining = currentBookValue.subtract(salvageValue);
        if (depreciationAmount.amount().compareTo(remaining.amount()) > 0) {
            throw new IllegalArgumentException("Depreciation cannot reduce book value below salvage value");
        }
        currentBookValue = currentBookValue.subtract(depreciationAmount);
        depreciatedMonths++;
    }

    /** Advance the aggregate revision only after the repository commits it. */
    public void markPersisted(int expectedVersion) {
        if (version != expectedVersion) {
            throw new IllegalStateException("Fixed asset revision changed during persistence");
        }
        version = Math.addExact(version, 1);
    }

    private void validateState() {
        if (usefulLifeMonths <= 0) throw new IllegalArgumentException("usefulLifeMonths must be positive");
        if (depreciatedMonths < 0 || depreciatedMonths > usefulLifeMonths) {
            throw new IllegalArgumentException("depreciatedMonths is outside the useful life");
        }
        if (version < 0) throw new IllegalArgumentException("version cannot be negative");
        if (!sameCurrency(acquisitionCost, salvageValue)
                || !sameCurrency(acquisitionCost, currentBookValue)) {
            throw new IllegalArgumentException("Asset monetary values must use one currency");
        }
        if (acquisitionCost.amount().signum() <= 0) {
            throw new IllegalArgumentException("acquisitionCost must be positive");
        }
        if (salvageValue.amount().signum() < 0
                || salvageValue.amount().compareTo(acquisitionCost.amount()) > 0) {
            throw new IllegalArgumentException("salvageValue must be between zero and acquisitionCost");
        }
        if (currentBookValue.amount().compareTo(salvageValue.amount()) < 0
                || currentBookValue.amount().compareTo(acquisitionCost.amount()) > 0) {
            throw new IllegalArgumentException("currentBookValue is outside the asset value range");
        }
        if (depreciatedMonths == 0 && currentBookValue.amount().compareTo(acquisitionCost.amount()) != 0) {
            throw new IllegalArgumentException("Undepreciated asset must retain its acquisition book value");
        }
    }

    private static boolean sameCurrency(Money left, Money right) {
        return left.currency().code().equals(right.currency().code());
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value.trim();
    }
}
