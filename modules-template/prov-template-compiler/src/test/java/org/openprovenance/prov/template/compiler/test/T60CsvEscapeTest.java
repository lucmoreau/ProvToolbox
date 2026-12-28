package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.template.compiler.ConfigProcessor;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * T60: the generated clients escape every text of a record in CSV, marked {@code @escape} or not (here none is), so two
 * different records never have the same line. The generated Java and Python write the same lines, and a CSV parser gives
 * the texts back.
 */
public class T60CsvEscapeTest extends TestCase {
    static final String OUT = "target/t60/";

    /** Pairs of (plot, curve): the first two are different, and had the same line. */
    static final String[][] TEXTS = {
            {"a,b", "c"}, {"a", "b,c"}, {"plain", "with space"}, {"say \"hi\"", "\"a,b\""}, {"two\nlines", "back\\slash"}, {"caf\u00e9", "it's"}};

    static final String JAVA = String.join("\n",
            "import org.example.t50.making.client.common.*;",
            "public class T60Main {",
            "  static void line(String plot, String curve) throws Exception {",
            "    MakingBean b = new MakingBuilder().newBean(); b.plot = plot; b.curve = curve; b.made = 7;",
            "    System.out.write((b.process(new MakingBuilder().args2csv()) + \"\\n\").getBytes(\"UTF-8\")); System.out.flush();",
            "  }",
            "  public static void main(String[] args) throws Exception {",
            "    if (args.length > 0) { // the texts that a parser reads in a file",
            "      for (org.apache.commons.csv.CSVRecord r : org.apache.commons.csv.CSVParser.parse(new java.io.File(args[0]), java.nio.charset.StandardCharsets.UTF_8, org.apache.commons.csv.CSVFormat.DEFAULT))",
            "        System.out.write((r.get(1) + \"|\" + r.get(2) + \";\").getBytes(\"UTF-8\"));",
            "      System.out.flush(); return;",
            "    }",
            "%LINES%",
            "  }",
            "}");

    static final String PYTHON = String.join("\n",
            "import sys",
            "from org.example.t50.making.client.common.MakingBean import MakingBean",
            "from org.example.t50.making.client.common.MakingBuilder import MakingBuilder",
            "def line(plot, curve):",
            "    b = MakingBean(); b.plot = plot; b.curve = curve; b.made = 7",
            "    sys.stdout.buffer.write((b.process(MakingBuilder().args2csv()) + '\\n').encode('utf-8'))",
            "%LINES%",
            "");

    static String literal(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    static String calls(String indent, String end) {
        StringBuilder sb = new StringBuilder();
        for (String[] t : TEXTS) sb.append(indent).append("line(").append(literal(t[0])).append(", ").append(literal(t[1])).append(")").append(end).append("\n");
        return sb.toString();
    }

    static String run(List<String> command, String pythonPath) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command).redirectError(new File(OUT + "err.txt"));
        if (pythonPath != null) pb.environment().put("PYTHONPATH", pythonPath);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(Files.readString(Path.of(OUT, "err.txt")), 0, p.waitFor());
        return out;
    }

    public void testEveryTextIsEscaped() throws Exception {
        org.apache.commons.io.FileUtils.deleteDirectory(new File(OUT + "libs"));   // nothing left from an earlier run
        Path config = Files.createDirectories(Path.of(OUT)).resolve("catalogue.json");
        Files.writeString(config, Files.readString(Path.of("src/test/resources/t50/one.json")).replace("target/t50/one", OUT + "libs")
                .replaceFirst("\\{", "{ \"javascript_dir\": \"" + OUT + "libs/javascript\","));
        String all = T32Log2ProvTest.join(System.getProperty("jdk.module.path"), System.getProperty("java.class.path"));
        T32Log2ProvTest.java(List.of("-cp", all, ConfigProcessor.class.getName(), config.toString(), ".", ".", ".", "src/test/resources/t50/"));

        Path classes = Files.createDirectories(Path.of(OUT, "classes")), java = Path.of(OUT, "T60Main.java"), python = Path.of(OUT, "t60.py");
        Files.writeString(java, JAVA.replace("%LINES%", calls("    ", ";")));
        Files.writeString(python, PYTHON.replace("%LINES%", calls("", "")));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-encoding", "UTF-8", "-proc:none", "-nowarn", "-cp", all));
        List<String> sources = T32Log2ProvTest.sources(OUT + "libs/java");
        sources.removeIf(f -> !f.contains("_cli"));
        args.addAll(sources);
        args.add(java.toString());
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals("the generated code compiles:\n" + err, 0, ToolProvider.getSystemJavaCompiler().run(null, null, err, args.toArray(new String[0])));

        List<String> main = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", T32Log2ProvTest.join(classes.toString(), all), "T60Main");
        // T87: in the package of the builders, not in the one that the clients share, where JSweet makes an object that hides the candy's
        assertTrue(sources.toString(), sources.stream().anyMatch(f -> f.endsWith("org/example/t50/making/client/common/CsvText.java")));
        assertTrue(sources.toString(), sources.stream().noneMatch(f -> f.endsWith("org/openprovenance/prov/client/CsvText.java")));

        String csv = run(main, null);
        List<String> parse = new ArrayList<>(main);
        parse.add(Files.writeString(Path.of(OUT, "java.csv"), csv).toString());
        StringBuilder texts = new StringBuilder();
        for (String[] t : TEXTS) texts.append(t[0]).append("|").append(t[1]).append(";");
        assertEquals("the texts are read back", texts.toString(), run(parse, null));
        assertTrue("a text without a special character has no quotes:\n" + csv, csv.contains("t50.Making,plain,with space,,,7"));

        String pythonCsv = run(List.of("python3", python.toString()), T32Log2ProvTest.join(OUT + "libs/python", T50PythonEnactorTest.RUNTIME));
        assertEquals("Python writes the lines of Java", csv, pythonCsv);

        String client = "org/example/t50/making/client/common/CsvText", vectors = "src/test/resources/t33/escape-csv-vectors.json";
        String node = "const { CsvText } = require('" + Path.of(OUT + "libs/javascript/" + client + ".js").toAbsolutePath() + "');"
                + "const bad = JSON.parse(require('fs').readFileSync('" + vectors + "')).vectors.filter(v => CsvText.escape(v.input) !== v.output);"
                + "console.log(bad.length + ' ' + CsvText.escape(null));";
        String[] js = T36Fixture.run(List.of("node", "-e", node), new File("."));
        if (js == null) System.out.println("[T60] node is not installed: the JavaScript is not run");
        else assertEquals("JavaScript gives the texts of the vectors", "0 null", js[1].trim());
        String py = "import json; from org.example.t50.making.client.common.CsvText import CsvText; "
                + "print(sum(CsvText.escape(v['input']) != v['output'] for v in json.load(open('" + vectors + "', encoding='utf-8'))['vectors']), CsvText.escape(None))";
        assertEquals("and so does Python", "0 None", run(List.of("python3", "-c", py), OUT + "libs/python").trim());
    }
}
