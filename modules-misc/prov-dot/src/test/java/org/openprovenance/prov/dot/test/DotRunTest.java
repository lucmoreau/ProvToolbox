package org.openprovenance.prov.dot.test;

import junit.framework.TestCase;
import org.openprovenance.prov.dot.ProvSerialiser;
import org.openprovenance.prov.dot.ProvToDot;
import org.openprovenance.prov.model.DateTimeOption;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.LayoutSerialiser;
import org.openprovenance.prov.model.Namespace;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.exception.UncheckedException;
import org.openprovenance.prov.notation.Utility;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** T30: the runs of the dot program. */
public class DotRunTest extends TestCase {
    private final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();

    /** Gives access to a run on a dot file of the test's. */
    private static class Runner extends ProvToDot {
        Runner(ProvFactory pf) { super(pf); }
        long run(File dotFile, OutputStream os) throws IOException { return runDot(dotFile, "svg", os); }
    }

    private Document document() throws IOException {
        try (var files = Files.list(new File(QualifiedVisualisationTest.RESOURCES).toPath())) {
            String provn = files.map(Object::toString).filter(p -> p.endsWith(".provn")).sorted().findFirst().orElseThrow();
            Document doc = (Document) new Utility(DateTimeOption.PRESERVE, null).convertSyntaxTreeToJavaBean(provn, pf);
            Namespace.withThreadNamespace(doc.getNamespace());
            return doc;
        }
    }

    private static byte[] one(LayoutSerialiser serialiser, Document doc) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        serialiser.serialiseDocument(out, doc, false);
        return out.toByteArray();
    }

    public void testSeveralFormatsFromOneRun() throws IOException {
        Document doc = document();
        LayoutSerialiser png = new ProvSerialiser(pf, "png", 20, true), svg = new ProvSerialiser(pf, "svg", 20, true);
        assertEquals(png.layoutKey(), svg.layoutKey());
        assertFalse(png.layoutKey().equals(new ProvSerialiser(pf, "png").layoutKey()));
        assertFalse(png.layoutKey().equals(new ProvSerialiser(pf, "png", 20, true, true).layoutKey()));

        File a = File.createTempFile("one run", ".png"), b = File.createTempFile("one run", ".svg");
        png.serialiseDocument(doc, Map.of("png", a, "svg", b));
        assertTrue(a.length() > 0);
        assertTrue(Arrays.equals(one(png, doc), Files.readAllBytes(a.toPath())));
        assertTrue(Arrays.equals(one(svg, doc), Files.readAllBytes(b.toPath())));
        a.delete();
        b.delete();
    }

    /** An empty file, and no word of it, before. */
    public void testFailureIsReported() throws IOException {
        Document doc = document();
        try {
            one(new ProvSerialiser(pf, "nosuchformat"), doc);
            fail("dot has no such format");
        } catch (UncheckedException e) {
            assertTrue(e.getCause().getMessage(), e.getCause().getMessage().contains("nosuchformat"));
        }
    }

    /** More warnings than a pipe holds: dot used to wait for them to be read, and its caller for dot. */
    public void testManyWarnings() throws Exception {
        File dotFile = File.createTempFile("warnings", ".dot");
        StringBuilder graph = new StringBuilder("digraph g { a; b;\n");
        for (int i = 0; i < 2000; i++) graph.append("a:nosuchport").append(i).append(" -> b;\n");
        Files.writeString(dotFile.toPath(), graph.append("}").toString());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long bytes = CompletableFuture.supplyAsync(() -> {
            try {
                return new Runner(pf).run(dotFile, out);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }).get(100, TimeUnit.SECONDS);
        assertEquals(out.size(), bytes);
        assertTrue(out.toString().contains("</svg>"));
        dotFile.delete();
    }
}
