package org.openprovenance.prov.explanation.service;

import org.junit.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** From the store's JSON to a document, and to its sentence. */
public class RecordsTest {
    private static final Records RECORDS = Plead.records();

    private static void refused(String reason, JsonNode... given) {
        String message = assertThrows(UnreadableRecord.class, () -> RECORDS.document(List.of(given))).getMessage();
        assertTrue(message, message.contains(reason));
    }

    @Test public void theWholeCatalogue() {
        assertEquals(7, RECORDS.templates().size());
        assertEquals("plead-filtering", RECORDS.nameOf(Plead.FILTERING));
        assertNull(RECORDS.nameOf(Plead.CATALOGUE + ".NoSuch"));
    }

    /** Each catalogue of ProvToolbox's library but pg, whose dispatcher the Java service cannot make either (its identifiers are
     *  qualified names, and it is tried with numbers), whatever the types of its variables, against the descriptor that a store is given. */
    @Test public void theCataloguesAndTheirDescriptors() throws Exception {
        for (String name : List.of("plead", "ptm", "datatypes", "registry")) {
            Records records = new Records(Plead.LIBRARY + name, "http://localhost", "http://localhost/provapi", Set.of());
            Path file = Files.createTempFile("x", ".catalogue.json");
            try (InputStream descriptor = getClass().getResourceAsStream("/META-INF/resources/webjars/prov-template-library/" + version() + "/schema/prov-template-library-" + name + ".catalogue.json")) {
                Files.write(file, descriptor.readAllBytes());
                Descriptor.of(file).check(records);
                assertEquals(name, !name.equals("plead"), differs(file));
            } finally {
                Files.delete(file);
            }
        }
    }

    private static boolean differs(Path descriptor) throws Exception {
        try {
            Descriptor.of(descriptor).check(RECORDS);
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }

    private static String version() throws Exception {
        var pom = java.util.regex.Pattern.compile("<version>([^<]*)</version>").matcher(Files.readString(Path.of("pom.xml")));
        assertTrue(pom.find());
        return pom.group(1);
    }

    @Test public void aCatalogueThatIsNotThere() {
        String message = assertThrows(IllegalStateException.class, () -> new Records("org.example.none", "h", "a", Set.of())).getMessage();
        assertTrue(message, message.contains("no catalogue org.example.none"));
    }

    @Test public void eachValueInItsVariablesType() throws Exception {
        Object[] values = RECORDS.values(Plead.FILTERING, Plead.filtering(48744).get("values"));
        assertEquals(Plead.FILTERING, values[0]);
        assertEquals(14857, values[1]);
        assertEquals("filtered.csv", values[2]);
        assertNull(values[10]);
        assertEquals(0.75, RECORDS.values(Plead.VALIDATING, Plead.validating(0.75).get("values"))[7]);
        assertEquals("a whole number is one too", 2.0, RECORDS.values(Plead.VALIDATING, Plead.validating(2).get("values"))[7]);
        Records types = new Records(Plead.LIBRARY + "datatypes", "h", "a", Set.of());
        for (String template : types.templates()) {
            ObjectNode given = JsonMapper.shared().createObjectNode();
            List<String> variables = types.variables().get(template);
            for (String variable : variables) {
                String[] nameAndType = variable.split(" ");
                switch (nameAndType[1]) {
                    case "Integer" -> given.put(nameAndType[0], 4);
                    case "Double" -> given.put(nameAndType[0], 1.5);
                    case "Boolean" -> given.put(nameAndType[0], true);
                    default -> given.put(nameAndType[0], "text");
                }
            }
            if (variables.isEmpty()) continue;
            Object[] made = types.values(template, given);
            for (int i = 0; i < variables.size(); i++) assertEquals(template + "." + variables.get(i), variables.get(i).split(" ")[1], made[i + 1].getClass().getSimpleName());
        }
    }

    @Test public void anUnreadableRecordIsAnErrorAndNoValueIsTold() {
        ObjectNode missing = Plead.filtering(1), unknown = Plead.filtering(1), text = Plead.filtering(1), number = Plead.filtering(1), large = Plead.filtering(1);
        ((ObjectNode) missing.get("values")).remove("method");
        ((ObjectNode) unknown.get("values")).put("colour", "SECRET");
        ((ObjectNode) text.get("values")).put("file", "SECRET");
        ((ObjectNode) number.get("values")).put("filename", 4242);
        ((ObjectNode) large.get("values")).put("file", 5_000_000_000L);
        refused("PleadFiltering.method is missing", missing);
        refused("has no variable colour", unknown);
        refused("PleadFiltering.file is not an integer", text);
        refused("PleadFiltering.filename is not a text", number);
        refused("PleadFiltering.file is not an integer", large);
        refused("PleadValidating.score_value is not a number", Plead.validating("SECRET"));
        refused("no template " + Plead.CATALOGUE + ".NoSuch", Plead.filtering(1).put("template", Plead.CATALOGUE + ".NoSuch"));
        refused("the record has no values", Plead.filtering(1).remove(List.of("values")));
        refused("PleadTransformingComposite", Plead.filtering(1).put("template", Plead.COMPOSITE));
        for (ObjectNode record : List.of(text, unknown, number, Plead.validating("SECRET"))) {
            String message = assertThrows(UnreadableRecord.class, () -> RECORDS.document(List.of(record))).getMessage();
            assertFalse(message, message.contains("SECRET") || message.contains("4242"));
        }
    }

    @Test public void aSentence() throws Exception {
        Sentences sentences = Plead.sentences();
        assertEquals(Map.of("plead-filtering", ServiceTest.SENTENCE), sentences.explain(RECORDS.document(List.of(Plead.filtering(48744))), "plead-filtering", Format.TEXT));
        // no record, or one that the caller may not see: the plan, with nothing to say
        assertEquals(Map.of("plead-filtering", ""), sentences.explain(RECORDS.document(List.of()), "plead-filtering", Format.TEXT));
    }

    @Test public void severalRecordsMakeOneDocument() throws Exception {
        int one = RECORDS.document(List.of(Plead.filtering(1))).getStatementOrBundle().size();
        assertTrue(RECORDS.document(List.of(Plead.filtering(1), Plead.filtering(2))).getStatementOrBundle().size() > one);
    }
}
