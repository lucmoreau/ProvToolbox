package org.openprovenance.prov.explanation.service;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The start: a known sentence, or none at all. A process opens one lexicon in its life, so the bad one has its own. */
public class ExplanationsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** @param a the folder, the size of its database */
    public static void main(String[] a) {
        new Sentences(Lexicon.in(Path.of(a[0]), Long.parseLong(a[1])), List.of(Plead.PLANS), List.of());
        System.out.println("STARTED");
    }

    private static String start(Path lexicon, long size) throws Exception {
        String path = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", path,
                ExplanationsTest.class.getName(), lexicon.toString(), String.valueOf(size)).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        return output;
    }

    @Test public void aTemplateThatIsNotThereAndACompositeOfNothing() throws Exception {
        Explanations explanations = new Explanations(Plead.records(), Plead.sentences());
        assertThrows(UnreadableRecord.class, () -> explanations.explain(Plead.CATALOGUE + ".NoSuch", List.of(), Format.TEXT));
        assertEquals("", explanations.explain(Plead.COMPOSITE, List.of(), Format.TEXT).get("plead-transforming-composite"));
    }

    /** A template without a plan of its name has no sentence, as in the Java service. */
    @Test public void aTemplateWithoutAPlan() throws Exception {
        ObjectNode training = JsonMapper.shared().createObjectNode().put("template", Plead.TRAINING).put("id", 1);
        ObjectNode values = training.putObject("values");
        Records records = Plead.records();
        for (String variable : records.variables().get(Plead.TRAINING)) values.putNull(variable.split(" ")[0]);
        values.put("pipeline", 1).put("training_dataset", 2).put("organization", 3).put("engineer", 4).put("training", 5);
        assertEquals("", String.join("", new Explanations(records, Plead.sentences()).explain(Plead.TRAINING, List.of(training), Format.TEXT).values()));
    }

    /** The template library's own plan, which has the name of no template, asked for by EXPLAINER_PLANS: it explains every record. */
    @Test public void thePlansThatAreNamed() throws Exception {
        Sentences sentences = new Sentences(Plead.lexicon(), List.of(Plead.GENERIC), List.of("plead-generic-responsibility"));
        Map<String, String> made = new Explanations(Plead.records(), sentences).explain(Plead.FILTERING, List.of(Plead.filtering(48744)), Format.TEXT);
        assertEquals(java.util.Set.of("plead-generic-responsibility"), made.keySet());
        String text = made.get("plead-generic-responsibility");
        assertTrue(text, text.contains("engineer (69) filtered a file (14854) into data file (14857)"));
    }

    @Test public void aLibraryThatIsNotThere() throws Exception {
        Lexicon lexicon = Plead.lexicon();
        String message = assertThrows(IllegalStateException.class, () -> new Sentences(lexicon, List.of("plans/none.json"), List.of())).getMessage();
        assertTrue(message, message.contains("no library of plans plans/none.json"));
    }

    @Test public void theCataloguesOwnCheck() throws Exception {
        Explanations explanations = new Explanations(Plead.records(), Plead.sentences());
        ObjectNode known = JsonMapper.shared().createObjectNode().put("template", Plead.FILTERING);
        known.putArray("records").add(Plead.filtering(48744));
        known.putObject("sentences").put("plead-filtering", ServiceTest.SENTENCE);
        Path file = temporary.getRoot().toPath().resolve("known.json");
        explanations.check(Files.writeString(file, known.toString()));
        known.putObject("sentences").put("plead-filtering", "Another sentence.");
        Files.writeString(file, known.toString());
        assertTrue(assertThrows(IllegalStateException.class, () -> explanations.check(file)).getMessage().contains(ServiceTest.SENTENCE));
        for (String wrong : List.of("{}", "# not JSON", "{\"template\": \"x\", \"sentences\": {\"x\": \"y\"}}")) {
            Files.writeString(file, wrong);
            assertThrows(IllegalStateException.class, () -> explanations.check(file));
        }
    }

    @Test public void aSecondProgramOnTheSameReadOnlyCopy() throws Exception {
        Plead.sentences();      // this process has it open
        String output = start(Path.of("target", "lexicon"), Lexicon.SIZE);
        assertTrue(output, output.contains("STARTED"));
        try (var files = Files.list(Path.of("target", "lexicon"))) {
            assertEquals("nothing is written beside the copy", 3, files.count());
        }
    }

    @Test public void aDamagedLexiconStopsTheStart() throws Exception {
        Plead.lexicon();
        Path folder = temporary.getRoot().toPath();
        for (String kind : List.of("script", "properties")) {
            Files.copy(Path.of("target", "lexicon", "lexAccess2013." + kind), folder.resolve("lexAccess2013." + kind));
        }
        Files.write(folder.resolve("lexAccess2013.data"), new byte[1 << 20]);      // the right name and tables, no word in it
        String output = start(folder, 1 << 20);
        assertTrue(output, !output.contains("STARTED") && output.contains("IllegalStateException"));
    }
}
