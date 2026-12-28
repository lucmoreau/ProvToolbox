package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.template.compiler.ConfigProcessor;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The schema of a catalogue accepts what the compiler does, and checks each template of the catalogue. */
public class CatalogueSchemaTest extends TestCase {
    static final String SCHEMA = "src/main/resources/schema/template-project-schema.json";
    static final Path DIR = Path.of("target/catalogue-schema");

    /** Whether the schema accepts a catalogue; null when node or ajv is not there. */
    static Boolean valid(Path catalogue) throws Exception {
        String[] r = T36Fixture.run(List.of("node", T37BindingsSchemaTest.VALIDATOR, SCHEMA, catalogue.toString()), new File("."));
        if (r == null || r[1].startsWith("NO-AJV")) {
            System.out.println("node or ajv is not installed: the schema is not run against catalogues");
            return null;
        }
        assertTrue(r[1], r[1].contains("valid"));
        return !r[1].contains("invalid");
    }

    static Path catalogue(String name, String content) throws Exception {
        return Files.writeString(Files.createDirectories(DIR).resolve(name + ".json"), content);
    }

    static String composite() throws Exception {
        return Files.readString(Path.of("src/test/resources/t50/composite.json"));
    }

    public void testCataloguesOfTheTests() throws Exception {
        for (String c : List.of("config1", "t32/catalogue", "t50/composite", "t50/one")) {
            assertFalse(c, Boolean.FALSE.equals(valid(Path.of("src/test/resources/" + c + ".json"))));
        }
    }

    /** Only the first template was checked, and its type could be anything. */
    public void testEachTemplateIsChecked() throws Exception {
        String c = composite(), second = "\"cbindings\": \"src/test/resources/t50/checking.json\"";
        assertTrue(c.contains(second));
        assertFalse(Boolean.TRUE.equals(valid(catalogue("second", c.replace(second, "\"bindings\": \"checking.json\"")))));
        assertFalse(Boolean.TRUE.equals(valid(catalogue("type", c.replaceFirst("\"simple\"", "\"nothing\"")))));
        assertFalse(Boolean.TRUE.equals(valid(catalogue("third", c.replace("\"composite\",\n      \"fully", "\"simple\",\n      \"fully")))));
    }

    public void testOptionalEntries() throws Exception {
        String c = composite().replaceAll("  \"(script|script_dir|jsweet|jsonschema|documentation)\": [^\n]*\n", "").replace("target/t50/composite", DIR + "/out");
        assertFalse(c, c.contains("jsweet") || c.contains("script_dir"));
        Path catalogue = catalogue("optional", c);
        assertFalse(Boolean.FALSE.equals(valid(catalogue)));
        String all = T32Log2ProvTest.join(System.getProperty("jdk.module.path"), System.getProperty("java.class.path"));
        T32Log2ProvTest.java(List.of("-cp", all, ConfigProcessor.class.getName(), catalogue.toString(), ".", ".", ".", "src/test/resources/t50/"));
        assertTrue(Files.exists(DIR.resolve("out/java/composite/composite_l2p/src/main/java/org/example/t50/catalogue/Init.java")));
    }
}
