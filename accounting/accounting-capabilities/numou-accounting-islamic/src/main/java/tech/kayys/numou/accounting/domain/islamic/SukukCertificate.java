package tech.kayys.numou.accounting.domain.islamic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/** Immutable certificate metadata for a Sharia-compliant Sukuk issuance. */
public record SukukCertificate(
        String certificateId,
        String name,
        ShariaContractType contractType,
        String underlyingAssetReference,
        BigDecimal faceValue,
        BigDecimal profitSharingRatio,
        LocalDate maturityDate
) {
    public SukukCertificate {
        certificateId = requireText(certificateId, "certificateId");
        name = requireText(name, "name");
        Objects.requireNonNull(contractType, "contractType");
        if (!contractType.isShariaContract()) {
            throw new IllegalArgumentException("Sukuk requires a Sharia contract type");
        }
        underlyingAssetReference = requireText(underlyingAssetReference, "underlyingAssetReference");
        Objects.requireNonNull(faceValue, "faceValue");
        if (faceValue.signum() <= 0) {
            throw new IllegalArgumentException("faceValue must be positive");
        }
        Objects.requireNonNull(profitSharingRatio, "profitSharingRatio");
        if (profitSharingRatio.signum() <= 0 || profitSharingRatio.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("profitSharingRatio must be greater than zero and at most one");
        }
        Objects.requireNonNull(maturityDate, "maturityDate");
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }
}
