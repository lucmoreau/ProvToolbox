package org.openprovenance.prov.template.core.test;

import junit.framework.TestCase;
import org.openprovenance.prov.model.DateTimeOption;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.notation.Utility;
import org.openprovenance.prov.template.core.Bindings;
import org.openprovenance.prov.template.core.Instantiater;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** T21: bindings in yaml. */
public class BindingsFormatTest extends TestCase {
    private static Bindings read(String text, String format) {
        return Bindings.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), format);
    }

    /** As one would write it by hand: a key which starts with an at sign has to be quoted in yaml. */
    private static final String BINDINGS1 = """
            # a comment
            var:
              a:
                - "@id": ex:av1
                - "@id": ex:av2
                - "@id": ex:av3
              b: [{"@id": ex:bv1}, {"@id": ex:bv2}]
            vargen: {}
            context:
              ex: http://example.org/
            """;

    public void testSameBindings() throws IOException {
        Bindings json;
        try (InputStream is = new FileInputStream("src/test/resources/bindings/bindings1.json")) {
            json = Bindings.read(is, "json");
        }
        assertEquals(json, read(BINDINGS1, "yaml"));
        assertEquals(json, read(BINDINGS1, "yml"));
        assertEquals(json, Bindings.read(BINDINGS1));
        assertEquals(json, Bindings.read(Files.readString(new File("src/test/resources/bindings/bindings1.json").toPath())));
    }

    /** JSON is yaml too: every bindings file of the tests is read as the same bindings by both. */
    public void testAllTestBindings() throws IOException {
        int count = 0;
        for (File file : new File("src/test/resources/bindings").listFiles((d, n) -> n.endsWith(".json"))) {
            Bindings json;
            try (InputStream is = new FileInputStream(file)) {
                json = Bindings.read(is, "json");
            } catch (RuntimeException e) {
                continue;   // of an earlier version
            }
            assertEquals(file.getName(), json, read(Files.readString(file.toPath()), "yaml"));
            count++;
        }
        assertTrue("files read: " + count, count > 10);
    }

    public void testFormatOf() {
        assertEquals("yaml", Bindings.formatOf("a/b.yaml"));
        assertEquals("yaml", Bindings.formatOf("B.YML"));
        assertEquals("json", Bindings.formatOf("b.json"));
        assertEquals("json", Bindings.formatOf("-"));
        try {
            read("{}", "xml");
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("xml"));
        }
    }

    /** The translator service stores the bindings after the instantiation: it stored them without their variables. */
    public void testInstantiationLeavesTheBindings() throws IOException {
        ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();
        Document template = (Document) new Utility(DateTimeOption.PRESERVE, null)
                .convertSyntaxTreeToJavaBean("src/test/resources/templates2/template1.provn", pf);
        Bindings bindings = Bindings.read(BINDINGS1);
        new Instantiater(pf).instantiate(template, bindings);
        assertEquals(Bindings.read(BINDINGS1).var, bindings.var);
    }
}
