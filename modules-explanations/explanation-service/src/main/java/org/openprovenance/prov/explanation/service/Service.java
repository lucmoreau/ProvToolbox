package org.openprovenance.prov.explanation.service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * {@code POST /explain}: a record of the store in, its sentences out; and {@code GET /health} (README.md). Only
 * the store calls it: it checks nobody, since it holds nothing. It keeps nothing between two requests, and calls no other
 * program. It listens once the known sentence is made, so an answer of /health means that it is ready.
 */
public final class Service {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String TYPE_JSON = "application/json", TYPE_HTML = "text/html", TYPE_TEXT = "text/plain";

    /** What an answer is, before it is written. */
    private record Answer(int status, String type, byte[] body) {
        static Answer error(int status, String message) {
            return new Answer(status, TYPE_JSON, JSON.writeValueAsBytes(Map.of("error", message)));
        }
    }

    private final Explanations explanations;
    private final String digest, commit;
    private final int maxBody;
    private final Semaphore calls;
    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();

    Service(Explanations explanations, String digest, Settings settings) throws IOException {
        this.explanations = explanations;
        this.digest = digest;
        this.commit = settings.commit();
        this.maxBody = settings.maxBody();
        this.calls = new Semaphore(settings.calls());
        server = HttpServer.create(settings.listen(), 0);
        server.createContext("/", this::handle);
        server.setExecutor(threads);
        server.start();
    }

    InetSocketAddress address() {
        return server.getAddress();
    }

    /** Takes no new request, and lets those under way end, for this many seconds at most. */
    void stop(int seconds) {
        server.stop(seconds);
        threads.shutdown();
    }

    private void handle(HttpExchange exchange) {
        long start = System.nanoTime();
        String path = exchange.getRequestURI().getPath(), method = exchange.getRequestMethod();
        StringBuilder what = new StringBuilder();
        try (exchange) {
            Answer answer;
            if (path.equals("/health")) {
                answer = method.equals("GET") ? health() : notAllowed(exchange, "GET");
            } else if (!path.equals("/explain")) {
                answer = Answer.error(404, "not found");
            } else if (!method.equals("POST")) {
                answer = notAllowed(exchange, "POST");
            } else if (!calls.tryAcquire()) {
                answer = Answer.error(503, "as many explanations as may be are under way");
            } else {
                try {
                    answer = explain(exchange, what);
                } finally {
                    calls.release();
                }
            }
            exchange.getResponseHeaders().set("Content-Type", answer.type);
            exchange.sendResponseHeaders(answer.status, answer.body.length == 0 ? -1 : answer.body.length);
            if (answer.body.length > 0) exchange.getResponseBody().write(answer.body);
            if (!path.equals("/health")) log(what + "-> " + answer.status + " in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        } catch (IOException e) {
            log(what + "the caller went away: " + e.getClass().getSimpleName());
        }
    }

    private Answer health() {
        return new Answer(200, TYPE_JSON, JSON.writeValueAsBytes(Map.of("status", "ok", "descriptor", digest, "commit", commit)));
    }

    private static Answer notAllowed(HttpExchange exchange, String method) {
        exchange.getResponseHeaders().set("Allow", method);
        return Answer.error(405, "only " + method);
    }

    private Answer explain(HttpExchange exchange, StringBuilder what) throws IOException {
        String type = type(exchange.getRequestHeaders().getOrDefault("Accept", List.of()));
        if (type == null) return Answer.error(406, "explanations are written as " + TYPE_JSON + ", " + TYPE_HTML + " or " + TYPE_TEXT);
        byte[] body = exchange.getRequestBody().readNBytes(maxBody + 1);
        if (body.length > maxBody) return Answer.error(413, "more than " + maxBody + " bytes");
        JsonNode request;
        try {
            request = JSON.readTree(body);
        } catch (JacksonException e) {
            return Answer.error(400, "the request is not JSON");      // (the parser's message may quote a value)
        }
        JsonNode template = request.path("template"), records = request.path("records");
        if (!template.isString() || !records.isArray() || !request.path("descriptor").isString()) {
            return Answer.error(400, "a request has a descriptor, a template and records");
        }
        if (!request.get("descriptor").stringValue().equals(digest)) return Answer.error(409, "this program is of another catalogue: " + digest);
        try {
            List<JsonNode> given = new ArrayList<>();
            records.forEach(given::add);
            Map<String, String> sentences = explanations.explain(template.stringValue(), given, type.equals(TYPE_HTML) ? Format.HTML : Format.TEXT);
            what.append(template.stringValue()).append('/').append(request.path("id").asInt(0)).append(' ');      // (a known template: safe in a log)
            if (type.equals(TYPE_JSON)) return new Answer(200, type, JSON.writeValueAsBytes(sentences));
            StringBuilder text = new StringBuilder();
            for (String plan : sentences.keySet()) text.append(sentences.get(plan)).append('\n');
            return new Answer(200, type + ";charset=UTF-8", text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (UnreadableRecord e) {
            return Answer.error(422, e.getMessage());
        } catch (RuntimeException | LinkageError e) {     // (a library that the catalogue needs and that was not given)
            // the message of a builder or of the generator may quote the record: where it happened is enough
            log(what + "failed: " + e.getClass().getName() + (e.getStackTrace().length > 0 ? " at " + e.getStackTrace()[0] : ""));
            return Answer.error(500, "the record could not be explained");
        }
    }

    /** The type that the caller likes best among the three; JSON if it says nothing or takes anything; null if it takes none. */
    static String type(List<String> accept) {
        String best = null;
        double most = 0;
        String all = String.join(",", accept);
        if (all.isBlank()) return TYPE_JSON;
        for (String range : all.toLowerCase(Locale.ROOT).split(",")) {
            String[] parts = range.strip().split("\\s*;\\s*");
            double q = 1;
            for (int i = 1; i < parts.length; i++) {
                if (parts[i].startsWith("q=")) {
                    try {
                        q = Double.parseDouble(parts[i].substring(2));
                    } catch (NumberFormatException e) {
                        q = 0;
                    }
                }
            }
            String type = switch (parts[0]) {
                case TYPE_JSON, "application/*", "*/*" -> TYPE_JSON;
                case TYPE_HTML -> TYPE_HTML;
                case TYPE_TEXT, "text/*" -> TYPE_TEXT;
                default -> null;
            };
            if (type != null && q > most) {
                best = type;
                most = q;
            }
        }
        return best;
    }

    private static void log(String line) {
        System.err.println(line);
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        try {
            // a caller that sends or reads no more is let go: seconds, read by the JDK's server when it is made
            System.setProperty("sun.net.httpserver.maxReqTime", "30");
            System.setProperty("sun.net.httpserver.maxRspTime", "60");
            Settings settings = Settings.of(System.getenv());
            Descriptor descriptor = Descriptor.of(settings.descriptor());
            Records records = new Records(settings.catalogue(), settings.provHost(), settings.provApi(), descriptor.notStored());
            descriptor.check(records);
            Explanations explanations = new Explanations(records, new Sentences(Lexicon.in(settings.lexicon()), settings.libraries(), settings.plans()));
            if (settings.known() != null) explanations.check(settings.known());
            Service service = new Service(explanations, descriptor.digest(), settings);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> service.stop(10)));
            log("explaining " + records.templates().size() + " templates on " + service.address() + ", ready in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        } catch (IllegalArgumentException | IllegalStateException | IOException e) {
            log("not started: " + e.getMessage());
            System.exit(1);
        }
    }
}
