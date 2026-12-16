package tech.kayys.numou.accounting.domain.ap;

import java.util.Objects;

/**
 * Opaque reference to a payee owned by an identity/party capability.
 * Payables deliberately does not own payee master data or bank credentials.
 */
public record PayeeReference(String namespace, String value) {
    public PayeeReference {
        namespace = required(namespace, "namespace");
        value = required(value, "value");
    }

    private static String required(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }
}
