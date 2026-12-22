package org.openprovenance.prov.service.client;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The receipts that a client gets for the records it submits to a template service: a file of its own, against which it
 * can check the records of the store later (T58).
 *
 * <pre>{@code
 * ReceiptBook book = new ReceiptBook(Path.of("receipts.jsonl"));
 * HttpResponse<String> response = client.send(book.ask(request).build(), BodyHandlers.ofString());
 * book.keep(response);
 * ...
 * book.check(client, r -> r).forEach((receipt, verdict) -> System.out.println(verdict + " " + receipt.record()));
 * }</pre>
 *
 * The file has a line of JSON for each record. It is worth no more than the place where it is kept: whoever can change
 * both the store and this file can change a record unseen. For receipts that the service cannot deny, it has to sign them:
 * see {@code RECEIPTS.md} in {@code service-templates-core}. This class keeps the signatures, it does not check them.
 */
public class ReceiptBook {
    /** The digest that the service computes, of {@code <id>,<csv line>}. */
    public static final String DIGEST = "SHA3-512";
    private static final String TEMPLATE = "/template/";

    /**
     * @param record    the IRI of the record
     * @param hash      its digest, in hexadecimal
     * @param signature the receipt signed by the service, null if it does not sign
     * @param received  when the client got it, by its own clock
     */
    public record Receipt(String record, String hash, String signature, String received) {}

    public enum Verdict {
        /** The digest of the record, computed here, is the one that was kept. */
        MATCHES,
        /** The service gives the same digest, but not the line it is computed from: the case of composite records. */
        SAME_HASH_ONLY,
        /** The record is not the one that was submitted. */
        CHANGED,
        /** The service has no such record, or none that this user can see. */
        NOT_FOUND,
        /** The service did not answer, or not with what is needed: nothing can be said. */
        UNKNOWN
    }

    private final Path file;
    private final ObjectMapper om = JsonMapper.builder().build();

    /** @param file where the receipts are kept; created with the first one */
    public ReceiptBook(Path file) {
        this.file = file;
    }

    /** Asks for the hash and the signature of the records of a submission. */
    public HttpRequest.Builder ask(HttpRequest.Builder submission) {
        return submission.header("Accept-PROV-Hash", DIGEST).header("Accept-PROV-Signature", "Ed25519");
    }

    /**
     * Keeps the receipts in the response to a submission. The response has a receipt for each record, in their order, and
     * its body, in JSON, their templates and numbers.
     *
     * @throws IllegalStateException if the response has not a receipt for each record: when there are too many for the
     *                               headers ({@code PROV-Receipts-Omitted}), submit fewer records at a time
     */
    public List<Receipt> keep(HttpResponse<String> response) throws IOException {
        if (response.statusCode() / 100 != 2) throw new IllegalStateException("not a successful submission: " + response.statusCode());
        List<String> hashes = response.headers().allValues("PROV-Hash");
        List<String> signatures = response.headers().allValues("PROV-Signature");
        List<String> records = records(response);
        if (hashes.size() != records.size()) {
            throw new IllegalStateException(hashes.size() + " receipts for " + records.size() + " records"
                    + response.headers().firstValue("PROV-Receipts-Omitted").map(n -> ": the service left them out, there are too many").orElse(""));
        }
        String now = Instant.now().toString();
        List<Receipt> receipts = new ArrayList<>();
        for (int i = 0; i < records.size(); i++) {
            Object hash = om.readValue(Base64.getDecoder().decode(hashes.get(i)), Map.class).get(DIGEST);
            if (hash == null) throw new IllegalStateException("no " + DIGEST + " in the receipt of " + records.get(i));
            receipts.add(new Receipt(records.get(i), hash.toString(), signatures.size() == records.size() ? signatures.get(i) : null, now));
        }
        keep(receipts);
        return receipts;
    }

    private List<String> records(HttpResponse<String> response) {
        String last = response.headers().firstValue("Location").orElseThrow(() -> new IllegalStateException("no Location in the response"));
        if (!last.contains(TEMPLATE)) throw new IllegalStateException("not the address of a record: " + last);
        String service = last.substring(0, last.indexOf(TEMPLATE) + TEMPLATE.length());
        List<?> answers;
        try {
            Object body = om.readValue(response.body(), Object.class);
            answers = body instanceof List<?> list ? list : List.of(body);
        } catch (JacksonException e) {
            return List.of(last); // CSV: the only record is the last one
        }
        return answers.stream().map(a -> service + ((Map<?, ?>) a).get("isA") + "/" + ((Map<?, ?>) a).get("ID")).toList();
    }

    private synchronized void keep(List<Receipt> receipts) throws IOException {
        StringBuilder lines = new StringBuilder();
        for (Receipt receipt : receipts) lines.append(om.writeValueAsString(receipt)).append('\n');
        Files.writeString(file, lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** The receipts kept, in the order in which they were received. */
    public synchronized List<Receipt> receipts() throws IOException {
        List<Receipt> receipts = new ArrayList<>();
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file)) {
                if (!line.isBlank()) receipts.add(om.readValue(line, Receipt.class));
            }
        }
        return receipts;
    }

    /**
     * Checks every record of the book against the store.
     *
     * @param login adds to a request what the service needs to know the user, a bearer token for instance
     */
    public Map<Receipt, Verdict> check(HttpClient client, UnaryOperator<HttpRequest.Builder> login) throws IOException, InterruptedException {
        Map<Receipt, Verdict> verdicts = new LinkedHashMap<>();
        for (Receipt receipt : receipts()) verdicts.put(receipt, check(receipt, client, login));
        return verdicts;
    }

    public Verdict check(Receipt receipt, HttpClient client, UnaryOperator<HttpRequest.Builder> login) throws InterruptedException {
        try {
            HttpResponse<String> response = get("/rehash" + TEMPLATE, receipt, client, login);
            if (response.statusCode() == 200) {
                Map<?, ?> now = om.readValue(response.body(), Map.class);
                if (now.get("csv") instanceof String line && receipt.hash().equals(digest(line))) return Verdict.MATCHES;
                if (!"true".equals(now.get(DIGEST + ".check.unescaped"))) return now.containsKey("csv") ? Verdict.CHANGED : Verdict.UNKNOWN;
                // stored by a service before 2.6.1, from a line that it no longer writes: only its word is left
            } else if (response.statusCode() != 400 && response.statusCode() != 404) {
                return Verdict.UNKNOWN;
            }
            HttpResponse<String> stored = get("/hash" + TEMPLATE, receipt, client, login);
            if (stored.statusCode() == 404 || stored.statusCode() == 400) return Verdict.NOT_FOUND;
            if (stored.statusCode() != 200) return Verdict.UNKNOWN;
            Object hash = om.readValue(stored.body(), Map.class).get(DIGEST);
            return hash == null ? Verdict.NOT_FOUND : receipt.hash().equals(hash) ? Verdict.SAME_HASH_ONLY : Verdict.CHANGED;
        } catch (IOException | JacksonException e) {
            return Verdict.UNKNOWN;
        }
    }

    private static HttpResponse<String> get(String what, Receipt receipt, HttpClient client, UnaryOperator<HttpRequest.Builder> login)
            throws IOException, InterruptedException {
        URI address = URI.create(receipt.record().replaceFirst(TEMPLATE, what));
        HttpRequest.Builder request = HttpRequest.newBuilder(address).header("Accept", "application/json").GET();
        return client.send(login.apply(request).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String digest(String line) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(DIGEST).digest(line.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
