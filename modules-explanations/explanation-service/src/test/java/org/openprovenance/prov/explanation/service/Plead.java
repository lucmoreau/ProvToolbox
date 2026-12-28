package org.openprovenance.prov.explanation.service;

import org.junit.Assume;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** What the tests share: ProvToolbox's own catalogue plead, plans for two of its templates, and a copy of the lexicon. */
final class Plead {
    static final String LIBRARY = "org.openprovenance.prov.template.library.", CATALOGUE = LIBRARY + "plead";
    static final String FILTERING = "org.openprovenance.prov.template.library.plead.PleadFiltering", VALIDATING = FILTERING.replace("Filtering", "Validating"),
            TRAINING = FILTERING.replace("Filtering", "Training"), COMPOSITE = FILTERING.replace("Filtering", "TransformingComposite");
    /** The plans of the tests, one for a template, and that of the template library, one for them all. */
    static final String PLANS = "plans/plans.json", GENERIC = "xplain/plead/template-library.json";

    private static Sentences sentences;

    private Plead() {}

    static Records records(String... notStored) {
        return new Records(CATALOGUE, "http://localhost", "http://localhost/provapi", Set.of(notStored));
    }

    static ObjectNode filtering(int id) {
        return (ObjectNode) JsonMapper.shared().readTree("""
            {"template": "%s", "id": %d, "values": {"filtered_file": 14857, "filename": "filtered.csv", "file": 14854, "method": 12,
             "organization": 7, "engineer": 69, "filtering": %d, "n_rows": 100, "n_cols": 5, "path": null, "time": "2025-03-07T10:00:00.000Z",
             "start": null, "end": null}}""".formatted(FILTERING, id, id));
    }

    static ObjectNode validating(Object score) {
        ObjectNode record = (ObjectNode) JsonMapper.shared().readTree("""
            {"template": "%s", "id": 3, "values": {"score": 31, "testing_dataset": 32, "organization": 7, "engineer": 69, "validating": 33,
             "path": null, "score_value": null, "time": null, "start": null, "end": null}}""".formatted(VALIDATING));
        ((ObjectNode) record.get("values")).putPOJO("score_value", score);
        return (ObjectNode) JsonMapper.shared().readTree(record.toString());
    }

    /** The tests' own copy, target/lexicon: a running store or service disturbs no test, and no test disturbs one. The archive is
     *  nlg-wrapper's, which its build fetches, or LEXICON_ARCHIVE. Without it the tests of sentences are skipped, and say so. */
    static synchronized Lexicon lexicon() throws IOException, InterruptedException {
        Path copy = Path.of("target", "lexicon");
        if (!Files.exists(copy.resolve("lexAccess2013.properties"))) {
            String archive = System.getenv().getOrDefault("LEXICON_ARCHIVE", "../nlg-wrapper/dictionary");
            Assume.assumeTrue("NO SENTENCE IS TESTED: no lexicon in " + archive + " (LEXICON_ARCHIVE)", Files.exists(Path.of(archive, "lexAccess2013.data.zip")));
            int status = new ProcessBuilder("sh", "ownCopy.sh", archive, copy.toString()).inheritIO().start().waitFor();
            if (status != 0) throw new IllegalStateException("ownCopy.sh failed: " + status);
        }
        return Lexicon.in(copy);
    }

    static synchronized Sentences sentences() throws Exception {
        if (sentences == null) sentences = new Sentences(lexicon(), List.of(PLANS), List.of());
        return sentences;
    }
}
