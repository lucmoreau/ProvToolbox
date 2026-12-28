package org.openprovenance.prov.explanation.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Records in, sentences out: the whole of the module. */
public final class Explanations {
    private final Records records;
    private final Sentences sentences;

    public Explanations(Records records, Sentences sentences) {
        this.records = records;
        this.sentences = sentences;
    }

    /** By plan, the sentences of a record: of its own, or of those that a composite groups; an empty text for no record.
     *  @throws UnreadableRecord also for an unknown template */
    public Map<String, String> explain(String template, List<JsonNode> given, Format format) throws UnreadableRecord {
        String name = records.nameOf(template);
        if (name == null) throw new UnreadableRecord("no template " + template + " in this catalogue");
        return sentences.explain(records.document(given), name, format);
    }

    /** The catalogue's own check: a record and the sentences that it must give, in text, word for word.
     *  @param known {@code {"template": …, "records": [{"template", "id", "values"}, …], "sentences": {plan: text}}}
     *  @throws IllegalStateException if other sentences are made: the plans are not those of the catalogue */
    public void check(Path known) throws IOException {
        try {
            JsonNode file = JsonMapper.shared().readTree(Files.readAllBytes(known));
            Map<String, String> expected = new TreeMap<>();
            file.path("sentences").properties().forEach(e -> expected.put(e.getKey(), e.getValue().asString()));
            if (expected.isEmpty() || !file.path("template").isString()) throw new IllegalStateException(known + " has a template, records and sentences");
            List<JsonNode> given = new ArrayList<>();
            file.path("records").forEach(given::add);
            Map<String, String> made = explain(file.get("template").stringValue(), given, Format.TEXT);
            if (!made.equals(expected)) throw new IllegalStateException("the sentences of " + known + " are not made: expected " + expected + ", made " + made);
        } catch (JacksonException e) {
            throw new IllegalStateException(known + " is not JSON", e);
        } catch (UnreadableRecord e) {
            throw new IllegalStateException(known + ": " + e.getMessage(), e);
        }
    }
}
