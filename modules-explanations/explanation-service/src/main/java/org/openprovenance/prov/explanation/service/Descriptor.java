package org.openprovenance.prov.explanation.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The catalogue's descriptor, {@code x.catalogue.json}: the very file that the store was started with. Its digest is in each
 *  request, so that a record is never read with another catalogue than its own. */
public final class Descriptor {
    private final String digest;
    private final JsonNode templates;

    private Descriptor(String digest, JsonNode templates) {
        this.digest = digest;
        this.templates = templates;
    }

    public static Descriptor of(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        JsonNode templates;
        try {
            templates = JsonMapper.shared().readTree(bytes).path("templates");
        } catch (JacksonException e) {
            throw new IllegalStateException(file + " is not a catalogue's descriptor: it is not JSON", e);
        }
        if (!templates.isObject()) throw new IllegalStateException(file + " is not a catalogue's descriptor: it has no templates");
        try {
            return new Descriptor("sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), templates);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public String digest() {
        return digest;
    }

    /** "template.variable" of the values that the store does not keep. */
    public Set<String> notStored() {
        Set<String> names = new HashSet<>();
        for (var template : templates.properties()) {
            for (JsonNode variable : template.getValue().path("variables")) {
                if (!variable.path("stored").asBoolean(true)) names.add(template.getKey() + "." + variable.path("name").asString());
            }
        }
        return names;
    }

    /** @throws IllegalStateException if the builders of this program are of another catalogue than the descriptor */
    public void check(Records records) {
        Map<String, List<String>> described = new HashMap<>();
        for (var template : templates.properties()) {
            List<String> variables = new ArrayList<>();
            for (JsonNode variable : template.getValue().path("variables")) variables.add(variable.path("name").asString() + " " + variable.path("type").asString());
            described.put(template.getKey(), variables);
        }
        Map<String, List<String>> built = records.variables();
        Set<String> all = new HashSet<>(described.keySet());
        all.addAll(built.keySet());
        List<String> different = all.stream().filter(t -> !java.util.Objects.equals(described.get(t), built.get(t))).sorted().toList();
        if (!different.isEmpty()) {
            throw new IllegalStateException("the descriptor is of another catalogue than this program: " + different.size() + " templates differ, first " + different.get(0));
        }
    }
}
