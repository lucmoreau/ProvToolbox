package org.openprovenance.prov.service.client;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openprovenance.prov.service.client.ReceiptBook.Receipt;
import org.openprovenance.prov.service.client.ReceiptBook.Verdict;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** T58: receipts kept in a file, and checked against a service, played here by a server that answers what a test says. */
public class ReceiptBookTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private final HttpClient client = HttpClient.newHttpClient();
    /** Path to body; no body is a 404, and an empty one a 500. */
    private final Map<String, String> answers = new HashMap<>();
    private final Map<String, List<String>> headers = new HashMap<>();
    private Map<String, List<String>> asked;
    private HttpServer server;
    private String api;
    private ReceiptBook book;

    @Before
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            asked = exchange.getRequestHeaders();
            String body = answers.get(exchange.getRequestURI().getPath());
            headers.forEach((k, vs) -> vs.forEach(v -> exchange.getResponseHeaders().add(k, v)));
            byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(body == null ? 404 : body.isEmpty() ? 500 : 200, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        api = "http://localhost:" + server.getAddress().getPort() + "/provapi";
        book = new ReceiptBook(Path.of(folder.getRoot().getPath(), "receipts.jsonl"));
    }

    @After
    public void stop() {
        server.stop(0);
    }

    private static String hash(String line) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA3-512").digest(line.getBytes(StandardCharsets.UTF_8)));
    }

    private static String json(String hash) {
        return "{\"SHA3-512\": \"" + hash + "\"}";
    }

    private static String header(String hash) {
        return Base64.getEncoder().encodeToString(json(hash).getBytes(StandardCharsets.UTF_8));
    }

    private List<Receipt> submit(String response, String location, List<String> hashes, List<String> signatures) throws Exception {
        answers.put("/provapi/statements", response);
        headers.putAll(Map.of("Location", List.of(api + location), "PROV-Hash", hashes, "PROV-Signature", signatures));
        HttpResponse<String> answer = client.send(book.ask(HttpRequest.newBuilder(URI.create(api + "/statements"))).build(), HttpResponse.BodyHandlers.ofString());
        headers.clear();
        return book.keep(answer);
    }

    @Test
    public void receiptsAreKept() throws Exception {
        assertEquals(List.of(), book.receipts());
        List<Receipt> two = submit("[{\"isA\": \"a.B\", \"ID\": 1}, {\"isA\": \"a.C\", \"ID\": 7}]", "/template/a.C/7",
                List.of(header("h1"), header("h2")), List.of("s1", "s2"));
        assertEquals(List.of("SHA3-512"), asked.get("Accept-PROV-Hash"));
        assertEquals(List.of("Ed25519"), asked.get("Accept-PROV-Signature"));
        List<Receipt> csv = submit("a.B,8,x\n", "/template/a.B/8", List.of(header("h3")), List.of());

        assertEquals(List.of(api + "/template/a.B/1", api + "/template/a.C/7"), two.stream().map(Receipt::record).toList());
        assertEquals("h2 s2", two.get(1).hash() + " " + two.get(1).signature());
        assertEquals(api + "/template/a.B/8 h3 null", csv.get(0).record() + " " + csv.get(0).hash() + " " + csv.get(0).signature());
        assertEquals(List.of(two.get(0), two.get(1), csv.get(0)), book.receipts());
    }

    @Test
    public void aReceiptForEachRecord() {
        assertThrows(IllegalStateException.class, () -> submit("[{\"isA\": \"a.B\", \"ID\": 1}, {\"isA\": \"a.C\", \"ID\": 7}]", "/template/a.C/7",
                List.of(header("h1")), List.of()));
        assertThrows(IllegalStateException.class, () -> submit("[{\"isA\": \"a.B\", \"ID\": 1}]", "/template/a.B/1", List.of(), List.of()));
        assertThrows(IllegalStateException.class, () -> submit("", "/template/a.B/1", List.of(header("h1")), List.of()));
    }

    private Verdict verdict(String hash) throws Exception {
        return book.check(new Receipt(api + "/template/a.B/1", hash, null, null), client, r -> r.header("Authorization", "Bearer t"));
    }

    @Test
    public void verdicts() throws Exception {
        String line = "1,a.B,\"x, é\"", kept = hash(line), rehash = "/provapi/rehash/template/a.B/1", stored = "/provapi/hash/template/a.B/1";
        answers.put(rehash, "{\"csv\": \"1,a.B,\\\"x, é\\\"\", \"SHA3-512.check\": \"true\"}");
        assertEquals(Verdict.MATCHES, verdict(kept));
        assertEquals(List.of("Bearer t"), asked.get("Authorization"));

        // changed, and its hash with it: the service says that all is well
        answers.put(rehash, "{\"csv\": \"1,a.B,y\", \"SHA3-512\": \"" + kept + "\", \"SHA3-512.check\": \"true\"}");
        answers.put(stored, json(kept));
        assertEquals(Verdict.CHANGED, verdict(kept));

        // the line of an earlier version is no longer taken for that of the record, whatever a service says of it
        answers.put(rehash, "{\"csv\": \"1,a.B,y\", \"SHA3-512.check\": \"false\", \"SHA3-512.check.unescaped\": \"true\"}");
        assertEquals(Verdict.CHANGED, verdict(kept));
        assertEquals(Verdict.CHANGED, verdict("other"));

        answers.remove(rehash); // a composite
        assertEquals(Verdict.SAME_HASH_ONLY, verdict(kept));
        assertEquals(Verdict.CHANGED, verdict("other"));
        answers.put(stored, "{}");
        assertEquals(Verdict.NOT_FOUND, verdict(kept));
        answers.remove(stored);
        assertEquals(Verdict.NOT_FOUND, verdict(kept));

        answers.put(rehash, "");
        assertEquals(Verdict.UNKNOWN, verdict(kept));
        answers.put(rehash, "<html>log in</html>");
        assertEquals(Verdict.UNKNOWN, verdict(kept));
        stop();
        assertEquals(Verdict.UNKNOWN, verdict(kept));
    }
}
