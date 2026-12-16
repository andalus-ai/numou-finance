package tech.kayys.numou.accounting.domain.ap;

/** Financial lifecycle of an obligation; independent from payment execution status. */
public enum PayableObligationStatus {
    PENDING_APPROVAL,
    OPEN,
    ON_HOLD,
    DISPUTED,
    PARTIALLY_SETTLED,
    SETTLED,
    VOIDED,
    WRITTEN_OFF
}
