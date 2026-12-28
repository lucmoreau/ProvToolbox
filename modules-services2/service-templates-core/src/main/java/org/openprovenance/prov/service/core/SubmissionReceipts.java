package org.openprovenance.prov.service.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The receipts of the records of ONE submission (T59). The enactors generated for a catalogue call back with a record's
 * number and template only, so the receipts are collected per thread, between {@link #begin} and {@link #end}: nothing
 * is left for the next request that the thread serves.
 */
final class SubmissionReceipts {
    /**
     * What the service says of a record it has stored.
     *
     * @param hash      the digests, as the JSON object kept in {@code record_index.hash}
     * @param signature the signed receipt (a JWS), null if the service does not sign
     * @param location  the IRI of the record
     */
    record Receipt(String hash, String signature, String location) {}

    private static final ThreadLocal<List<Receipt>> current = new ThreadLocal<>();

    private SubmissionReceipts() {}

    static void begin() {
        current.set(new ArrayList<>());
    }

    /** Adds the receipt of a record; ignored outside a submission. */
    static void add(Receipt receipt) {
        List<Receipt> receipts = current.get();
        if (receipts != null) receipts.add(receipt);
    }

    static int size() {
        List<Receipt> receipts = current.get();
        return receipts == null ? 0 : receipts.size();
    }

    /** Forgets the receipts added since there were {@code size} of them: their transaction was rolled back. */
    static void rollback(int size) {
        List<Receipt> receipts = current.get();
        if (receipts != null) receipts.subList(size, receipts.size()).clear();
    }

    /**
     * Stores one submitted record, and keeps one receipt for it. A composite calls back for each of its elements, then for
     * itself: the receipt is the composite's, whose hash covers the lines of its elements.
     */
    static <T> T ofOneRecord(Supplier<T> enactment) {
        int size = size();
        T result = enactment.get();
        List<Receipt> receipts = current.get();
        if (receipts != null && receipts.size() > size + 1) receipts.subList(size, receipts.size() - 1).clear();
        return result;
    }

    /** Ends the submission and gives its receipts, one per record, in the order of the records. */
    static List<Receipt> end() {
        List<Receipt> receipts = current.get();
        current.remove();
        return receipts == null ? List.of() : receipts;
    }
}
