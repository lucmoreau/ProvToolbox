package org.openprovenance.prov.explanation.service;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Each answer of the protocol. */
public class ServiceTest {
    static final String SENTENCE = "Engineer (69) filtered file (14854) into file (14857).";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final String DIGEST = "sha256:0123";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static Service service;
    private static String base;

    private static Settings settings(int calls, int maxBody) {
        return new Settings(new InetSocketAddress("127.0.0.1", 0), Plead.CATALOGUE, Path.of("none"), List.of(), List.of(), null, Path.of("none"), "http://localhost", "http://localhost/provapi", calls, maxBody, "c0ffee");
    }

    private static Explanations explanations() throws Exception {
        return new Explanations(Plead.records(), Plead.sentences());
    }

    @BeforeClass public static void start() throws Exception {
        service = new Service(explanations(), DIGEST, settings(2, 20_000));
        base = "http://127.0.0.1:" + service.address().getPort();
    }

    @AfterClass public static void stop() {
        if (service != null) service.stop(0);
    }

    private static ObjectNode request(JsonNode... records) {
        ObjectNode request = JsonMapper.shared().createObjectNode().put("descriptor", DIGEST).put("template", Plead.FILTERING).put("id", 48744);
        ArrayNode array = request.putArray("records");
        for (JsonNode record : records) array.add(record);
        return request;
    }

    private static HttpResponse<String> post(String body, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/explain")).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) request.headers(headers);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> send(String method, String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(base + path)).method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String type(HttpResponse<String> response) {
        return response.headers().firstValue("Content-Type").orElse("");
    }

    @Test public void theThreeTypes() throws Exception {
        String body = request(Plead.filtering(48744)).toString();
        var json = post(body, "Accept", "application/json", "Accept-PROV-explanation", "default");
        assertEquals(200, json.statusCode());
        assertEquals("application/json", type(json));
        String sentence = JsonMapper.shared().readTree(json.body()).get("plead-filtering").asString();
        assertEquals(SENTENCE, sentence);
        assertEquals("JSON when nothing is asked", json.body(), post(body).body());
        var text = post(body, "Accept", "text/plain");
        assertEquals(sentence + "\n", text.body());
        assertEquals("text/plain;charset=UTF-8", type(text));
        var html = post(body, "Accept", "text/html");
        assertEquals("text/html;charset=UTF-8", type(html));
        assertTrue(html.body(), html.body().contains("14857"));
        assertEquals(406, post(body, "Accept", "image/svg+xml").statusCode());
    }

    @Test public void theTypeThatTheCallerLikesBest() {
        assertEquals("text/html", Service.type(List.of("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")));
        assertEquals("text/plain", Service.type(List.of("application/json;q=0.2, text/plain")));
        assertEquals("application/json", Service.type(List.of("*/*")));
        assertEquals("application/json", Service.type(List.of()));
        assertEquals(null, Service.type(List.of("application/json;q=0")));
    }

    @Test public void noRecordIsNoSentence() throws Exception {
        var response = post(request().toString());
        assertEquals(200, response.statusCode());
        assertEquals("{\"plead-filtering\":\"\"}", response.body());
    }

    @Test public void aCompositeIsTheRecordsThatItGroupsAlsoInPart() throws Exception {
        ObjectNode request = request(Plead.filtering(1), Plead.filtering(2)).put("template", Plead.COMPOSITE).put("partial", true);
        var response = post(request.toString());
        assertEquals(200, response.statusCode());
        assertTrue(response.body(), response.body().contains("plead-transforming-composite"));
    }

    @Test public void anotherCatalogue() throws Exception {
        assertEquals(409, post(request(Plead.filtering(1)).put("descriptor", "sha256:4567").toString()).statusCode());
    }

    @Test public void unreadableRecordsAndNoValueTold() throws Exception {
        ObjectNode wrong = Plead.filtering(1);
        ((ObjectNode) wrong.get("values")).put("file", "SECRET");
        var response = post(request(wrong).toString());
        assertEquals(422, response.statusCode());
        assertTrue(response.body(), response.body().contains("PleadFiltering.file is not an integer") && !response.body().contains("SECRET"));
        assertEquals(422, post(request().put("template", Plead.CATALOGUE + ".NoSuch").toString()).statusCode());
    }

    @Test public void whatIsNotARequest() throws Exception {
        for (String body : List.of("", "{\"descriptor\": \"SECRET", "[]", "{}", "null", request().put("template", 3).toString())) {
            var response = post(body);
            assertEquals(body, 400, response.statusCode());
            assertFalse(response.body(), response.body().contains("SECRET"));
        }
        assertEquals(413, post(" ".repeat(20_001)).statusCode());
    }

    @Test public void otherAddressesAndMethods() throws Exception {
        assertEquals(404, send("GET", "/").statusCode());
        assertEquals(404, send("POST", "/explain/x").statusCode());
        var wrong = send("GET", "/explain");
        assertEquals(405, wrong.statusCode());
        assertEquals("POST", wrong.headers().firstValue("Allow").orElse(""));
        assertEquals(405, send("POST", "/health").statusCode());
        assertEquals(JsonMapper.shared().readTree("{\"status\": \"ok\", \"descriptor\": \"sha256:0123\", \"commit\": \"c0ffee\"}"),
                JsonMapper.shared().readTree(send("GET", "/health").body()));
    }

    /** Two callers that send half of their request take the two places: the third is told so at once, /health answers, and the
     *  places are given back. */
    @Test public void asManyCallsAsMayBe() throws Exception {
        Service small = new Service(explanations(), DIGEST, settings(2, 20_000));
        int port = small.address().getPort();
        String half = "POST /explain HTTP/1.1\r\nHost: x\r\nContent-Length: 100\r\n\r\n{";
        try (Socket one = new Socket("127.0.0.1", port); Socket two = new Socket("127.0.0.1", port)) {
            for (Socket socket : List.of(one, two)) {
                OutputStream out = socket.getOutputStream();
                out.write(half.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
            URI explain = URI.create("http://127.0.0.1:" + port + "/explain");
            var full = HttpRequest.newBuilder(explain).POST(HttpRequest.BodyPublishers.ofString(request().toString())).build();
            int status = 0;
            for (int i = 0; i < 100 && status != 503; i++) {
                status = HTTP.send(full, HttpResponse.BodyHandlers.ofString()).statusCode();
                Thread.sleep(20);
            }
            assertEquals(503, status);
            assertEquals(200, HTTP.send(HttpRequest.newBuilder(explain.resolve("/health")).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
            one.close();
            for (int i = 0; i < 100 && status != 200; i++) {
                status = HTTP.send(full, HttpResponse.BodyHandlers.ofString()).statusCode();
                Thread.sleep(20);
            }
            assertEquals(200, status);
        } finally {
            small.stop(0);
        }
    }

    @Test public void whatTheStoreDoesNotKeepMayBeAbsent() throws Exception {
        ObjectNode values = (ObjectNode) Plead.filtering(1).get("values");
        values.remove("filename");
        assertEquals(null, Plead.records(Plead.FILTERING + ".filename").values(Plead.FILTERING, values)[2]);
        assertThrows(UnreadableRecord.class, () -> Plead.records().values(Plead.FILTERING, values));
    }

    @Test public void theDescriptorIsThatOfThisCatalogueOrTheStartStops() throws Exception {
        Path folder = temporary.getRoot().toPath();
        Records records = Plead.records();
        ObjectNode file = JsonMapper.shared().createObjectNode(), templates = file.putObject("templates");
        records.variables().forEach((template, variables) -> {
            ArrayNode array = templates.putObject(template).putArray("variables");
            for (String variable : variables) array.addObject().put("name", variable.split(" ")[0]).put("type", variable.split(" ")[1]).put("stored", !variable.startsWith("signature "));
        });
        Path path = Files.writeString(folder.resolve("x.catalogue.json"), file.toString());
        Descriptor descriptor = Descriptor.of(path);
        descriptor.check(records);
        assertTrue(descriptor.digest().matches("sha256:[0-9a-f]{64}"));
        assertEquals(Set.of(Plead.CATALOGUE + ".PleadApproving.signature"), descriptor.notStored());
        assertThrows(IllegalStateException.class, () -> Descriptor.of(Files.writeString(folder.resolve("text"), "# not JSON")));
        assertThrows(IllegalStateException.class, () -> Descriptor.of(Files.writeString(folder.resolve("text"), "{}")));
        ((ObjectNode) templates.get(Plead.FILTERING).get("variables").get(0)).put("name", "other");
        Descriptor other = Descriptor.of(Files.writeString(path, file.toString()));
        assertTrue(assertThrows(IllegalStateException.class, () -> other.check(records)).getMessage().contains(Plead.FILTERING));
    }

    @Test public void theSettings() {
        Map<String, String> env = new HashMap<>(Map.of("EXPLAINER_CATALOGUE", "c", "EXPLAINER_DESCRIPTOR", "d", "EXPLAINER_LIBRARIES", "/a/b.json, c.json", "EXPLAINER_LEXICON", "l", "PROV_HOST", "h", "PROV_API", "a"));
        Settings settings = Settings.of(env);
        assertTrue(settings.listen().getAddress().isLoopbackAddress());
        assertEquals("a library may be named as in the Java service's settings", List.of("a/b.json", "c.json"), settings.libraries());
        assertEquals("the plan of the template's name", List.of(), settings.plans());
        assertEquals(null, settings.known());
        for (String name : List.copyOf(env.keySet())) {
            Map<String, String> without = new HashMap<>(env);
            without.remove(name);
            assertTrue(assertThrows(IllegalArgumentException.class, () -> Settings.of(without)).getMessage().startsWith(name + " is not set"));
        }
        env.put("EXPLAINER_CALLS", "0");
        assertThrows(IllegalArgumentException.class, () -> Settings.of(env));
    }

    /** The service calls nobody. */
    @Test public void itsCodeOpensNoConnection() throws Exception {
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String code = Files.readString(file);
                for (String name : List.of("HttpClient", "openConnection", "new Socket", "SocketChannel", "DriverManager", "java.sql")) {
                    assertFalse(file + ": " + name, code.contains(name));
                }
            }
        }
    }
}
