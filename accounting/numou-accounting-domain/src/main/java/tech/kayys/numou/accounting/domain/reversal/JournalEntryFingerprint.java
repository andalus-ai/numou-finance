package tech.kayys.numou.accounting.domain.reversal;

import tech.kayys.numou.accounting.domain.model.JournalEntry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Canonical SHA-256 fingerprint for journal business meaning.
 *
 * <p>Generated IDs and persistence timestamps are intentionally excluded. Reversal fingerprints
 * additionally bind the original journal, accounting date and reversing principal.</p>
 */
public final class JournalEntryFingerprint {
    private JournalEntryFingerprint() {
    }

    public static String of(JournalEntry entry) {
        Objects.requireNonNull(entry, "entry");
        StringBuilder value = new StringBuilder();
        append(value, entry.tenantId().value());
        append(value, entry.ledgerId().value());
        append(value, entry.getDescription());
        append(value, entry.getShariaContractType().name());
        for (JournalEntry.JournalLine line : entry.getLines()) {
            append(value, line.accountId().value().toString());
            append(value, line.debit().amount().toPlainString());
            append(value, line.debit().currency().code());
            append(value, line.credit().amount().toPlainString());
            append(value, line.credit().currency().code());
            append(value, Objects.toString(line.description(), ""));
            append(value, line.contractType() == null ? "" : line.contractType().name());
            append(value, line.baseDebit().amount().toPlainString());
            append(value, line.baseDebit().currency().code());
            append(value, line.baseCredit().amount().toPlainString());
            append(value, line.baseCredit().currency().code());
            append(value, Objects.toString(line.dimensions(), ""));
        }
        return sha256(value.toString());
    }

    public static String ofReversal(JournalEntry reversal) {
        Objects.requireNonNull(reversal, "reversal");
        if (reversal.getReversalOfEntryId() == null) {
            throw new IllegalArgumentException("reversal must reference its original journal");
        }
        StringBuilder value = new StringBuilder(of(reversal));
        append(value, reversal.getReversalOfEntryId().value().toString());
        append(value, reversal.getEntryDate().toString());
        append(value, Objects.toString(reversal.getReversedBy(), ""));
        return sha256(value.toString());
    }

    private static void append(StringBuilder target, String field) {
        String normalized = Objects.toString(field, "");
        target.append(normalized.length()).append(':').append(normalized);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
