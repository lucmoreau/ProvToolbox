package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.template.compiler.ConfigProcessor;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * T26: the log of a composite, written by the generated client, is read by log2prov as the provenance of its elements.
 * Generates the catalogue t50/composite.json, and runs a driver in a child JVM, as {@link T32Log2ProvTest} does.
 */
public class T26CompositeLogTest extends TestCase {
    static final String OUT = "target/t26/";

    static final String DRIVER = String.join("\n",
            "import java.io.*;",
            "import java.nio.charset.StandardCharsets;",
            "import java.util.*;",
            "import org.openprovenance.prov.model.Document;",
            "import org.openprovenance.prov.template.log2prov.*;",
            "import org.example.t50.making.client.common.*;",
            "public class T26Main {",
            "  /** The documents read, without the random identifier that each reading gives a bundle. */",
            "  static List<String> read(String log) throws Exception {",
            "    List<Document> docs = new ArrayList<>();",
            "    FileBuilder.reader(new ByteArrayInputStream(log.getBytes(StandardCharsets.UTF_8)), new DocumentProcessor() {",
            "      public void process(Document d) { docs.add(d); }",
            "      public Document getDocument() { return null; }",
            "    }, null);",
            "    List<String> texts = new ArrayList<>();",
            "    for (Document d : docs) texts.add(new org.openprovenance.prov.notation.Utility().convertBeanToSyntaxTree(d, org.example.t50.catalogue.Init.pf).replaceAll(\"uuid:[0-9a-f-]{36}\", \"uuid:id\"));",
            "    return texts;",
            "  }",
            "  static void check(String what, boolean ok) { System.out.println(\"T26: \" + what + \" \" + ok); }",
            "  public static void main(String[] args) throws Exception {",
            "    if (!org.example.t50.catalogue.Init.init()) throw new IllegalStateException(\"Init.init() failed\");",
            "    Making_compositeBuilder client = new Making_compositeBuilder();",
            "    Making_compositeBean composite = client.newBean();",
            "    composite.type = \"t50.Making\";",
            "    composite.count = 2;",
            "    composite.__elements = new LinkedList<>();",
            "    StringBuilder elements = new StringBuilder();",
            "    for (int i = 1; i <= 2; i++) {",
            "      MakingBean element = new MakingBuilder().newBean();",
            "      element.plot = \"plot\" + i; element.curve = \"curve\"; element.config = \"config\" + i; element.making = \"run\" + i; element.made = 7;",
            "      composite.__elements.add(element);",
            "      elements.append(element.process(new MakingBuilder().args2csv())).append('\\n');",
            "    }",
            "    String log = composite.process(client.args2csv());",
            "    System.out.println(log);",
            "    List<String> expected = read(elements.toString());",
            "    check(\"elements\", expected.size() == 2 && !expected.get(0).equals(expected.get(1)));",
            "    check(\"lines\", log.split(\"\\n\").length == 3);",
            "    check(\"composite\", read(log + \"\\n\").equals(expected));",
            "    check(\"among others\", read(elements + log + \"\\n\" + elements).size() == 6);",
            "    check(\"earlier client\", read(log.replace(\"\\n\", \"\\\\n\") + \"\\n\").equals(expected));",
            "    check(\"short name\", read(log.replace(\"t50.MakingComposite\", \"making_composite\")).equals(expected));",
            "  }",
            "}");

    public void testCompositeLog() throws Exception {
        String catalogue = Files.readString(Path.of("src/test/resources/t50/composite.json")).replace("target/t50/composite", OUT + "libs");
        Path config = Files.createDirectories(Path.of(OUT)).resolve("catalogue.json");
        Files.writeString(config, catalogue);
        String all = T32Log2ProvTest.join(System.getProperty("jdk.module.path"), System.getProperty("java.class.path"));
        String generation = T32Log2ProvTest.java(List.of("-cp", all, ConfigProcessor.class.getName(), config.toString(), ".", ".", ".", "src/test/resources/t50/"));
        Path libs = Path.of(OUT, "libs/java/composite");
        assertTrue(generation, Files.isDirectory(libs));

        Path classes = Files.createDirectories(Path.of(OUT, "classes")), driver = Path.of(OUT, "T26Main.java");
        Files.writeString(driver, DRIVER);
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-proc:none", "-nowarn", "-cp", all));
        args.addAll(T32Log2ProvTest.sources(libs + "/composite_cli/src/main/java"));
        args.addAll(T32Log2ProvTest.sources(libs + "/composite_l2p/src/main/java"));
        args.add(driver.toString());
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals("the generated code compiles:\n" + err, 0, ToolProvider.getSystemJavaCompiler().run(null, null, err, args.toArray(new String[0])));

        String output = T32Log2ProvTest.java(List.of("-cp", T32Log2ProvTest.join(classes.toString(), all), "T26Main"));
        for (String check : List.of("elements", "lines", "composite", "among others", "earlier client", "short name")) {
            assertTrue(check + ":\n" + output, output.contains("T26: " + check + " true"));
        }
        assertFalse(output, output.contains("skipped"));
    }
}
