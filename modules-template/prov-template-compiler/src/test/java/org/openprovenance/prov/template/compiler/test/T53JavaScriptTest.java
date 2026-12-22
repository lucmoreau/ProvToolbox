package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.apache.commons.io.FileUtils;
import org.openprovenance.prov.template.compiler.ConfigProcessor;
import org.openprovenance.prov.template.compiler.past.emitter.JavaScriptBundle;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * T53: the JavaScript that the template compiler generates through its PAST layer ({@code javascript_dir}) runs in node, and
 * prints what the generated Java prints from the same calls. The catalogues are those of T50 ({@code t53/one.json},
 * {@code t53/two.json} and {@code t53/composite.json}, with the templates of {@code t50/}), and so are the calls of the
 * enactors ({@link T50PythonEnactorTest}'s Java drivers; {@code t53/enactors.js} and {@code t53/composite.js}).
 * {@code t53/PageMain.java} and {@code t53/page.js} do what the page of the archetype does with the generated classes: the
 * builders that the Logger gives, a bean and its CSV, and the beans made from the CSV records of the service.
 * <p>
 * Each script runs twice: with {@code require} (node finds the modules with {@code NODE_PATH}), and with
 * {@code pastRequire}, once {@code past-bundle.js} is loaded, as in a browser. When node is not installed, the JavaScript
 * is not run.
 */
public class T53JavaScriptTest extends TestCase {

    static final String RES = "src/test/resources/t53/";
    static final String TEMPLATES = "src/test/resources/t50/";
    static final String OUT = "target/t53/";

    /** One template: process is not overloaded. */
    public void testOneTemplate() throws Exception {
        String java = T50PythonEnactorTest.JAVA.replace("%IMPORTS%", "").replace("%CHECKING%", "");
        String output = check("one", java, "T50Main", "const PROCESS = 'process'; const CHECKING = false;", "enactors.js");
        assertTrue("positive numbers, one counter for each table:\n" + output,
                output.startsWith("making 4000 2000 3000 3001\nmaking 4001 2001 3002 3003\nhistory p1 curve 2000 3000 3001\n"));
        assertTrue("the counters go on from the numbers given:\n" + output, output.endsWith("counters 9 46\n"));
    }

    /** Two templates: process is overloaded, and named after its inputs; a text output is numbered by a text. */
    public void testTwoTemplates() throws Exception {
        String java = T50PythonEnactorTest.JAVA.replace("%IMPORTS%", T50PythonEnactorTest.JAVA_IMPORTS)
                .replace("%CHECKING%", T50PythonEnactorTest.JAVA_CHECKING);
        String output = check("two", java, "T50Main", "const PROCESS = 'process_making_inputs'; const CHECKING = true;", "enactors.js");
        assertTrue("String.valueOf is a text:\n" + output, output.contains("checking 6000 true 5000 3002\n"));
    }

    /**
     * A composite: BeanEnactor2Composite calls super(...), its fields and the methods of its objects; BeanCompleter3 is made
     * from a map and from a getter; QueryInvoker2 has a default argument, and quotes a text with a quote.
     */
    public void testComposite() throws Exception {
        String output = check("composite", T50PythonEnactorTest.COMPOSITE_JAVA, "T50Main", "", "composite.js");
        assertTrue("the composite is given its own number:\n" + output, output.contains("composite 900 2 t50.Making 2\nelement 10 11 12 13\n"));
        assertTrue("a completer made from a map:\n" + output, output.contains("composite 77 1 t50.Making 1\nelement 70 71 72 73\n"));
        assertTrue("each quote of a text is doubled in the query:\n" + output, output.contains("'it''s'::TEXT"));
        assertTrue("the checker refuses an absent compulsory input:\n" + output, output.contains("refused\n"));

        // the access control of the server has no JavaScript; each module of the rest can be loaded
        Path js = Path.of(OUT + "composite/js");
        assertFalse("no JavaScript for access control", Files.exists(js.resolve("org/example/t50/catalogue/sql/access_control")));
        String modules = node(js, "t53_modules", "const ROOT = " + quote(js.toAbsolutePath().toString()) + ";", "modules.js");
        if (modules != null) assertTrue(modules, modules.startsWith("modules "));
    }

    /** What the page of the archetype does with the Logger, the builders and the beans: as the generated Java does. */
    public void testPage() throws Exception {
        String output = check("composite", read(RES + "PageMain.java"), "PageMain", "", "page.js");
        assertTrue("the builders of the menus:\n" + output, output.startsWith("builder making t50.Making t50.making "));
        assertTrue("a composite has no compulsory inputs:\n" + output, output.contains("compulsory absent foreign unsupported"));
        assertTrue("a number read from a CSV text is a number:\n" + output, output.contains("bean t50.Making p 12 number 13 null\n"));
        assertTrue("the composite made from the records of the service:\n" + output,
                output.contains("composite t50.MakingComposite 2 number t50.Making 2\n  element p1 21 number 23\n"));
    }

    /**
     * A number of a record, whatever its kind: JSON gives 16, an Integer, for a double, which the generated Java cast to
     * Double (a ClassCastException in the service); a text from a CSV; a Long. The Python reads it with float() and int().
     */
    public void testNumbers() throws Exception {
        String output = check("number", read(RES + "NumberMain.java"), "NumberMain", "", "number.js", RES + "templates/");
        assertEquals("m1 score true false count true\nm2 score false true count true\nm3 score true false count true\n"
                + "m4 score true false count true\nm5 score null count null\n", output);
        String python = Files.readString(Path.of(OUT + "number/python/org/example/t53/measuring/client/integrator/MeasuringIntegratorBuilder.py"));
        assertTrue("the Python reads a number with float() and int():\n" + python,
                python.contains("float(record[2])") && python.contains("int(record[3])"));
    }

    /** The runtime's collections, StringBuilder, AtomicInteger and exceptions. */
    public void testRuntime() throws Exception {
        Path js = Path.of(OUT + "runtime");
        FileUtils.deleteDirectory(js.toFile());
        JavaScriptBundle.write(js.toString());
        for (String module : List.of("past/util/List.js", "past/util/Map.js", "past/util/StringBuilder.js", "past/lang/AtomicInteger.js",
                "past-bundle.js", "TemplateManager.js")) {
            assertTrue("written: " + module, Files.exists(js.resolve(module)));
        }
        String output = node(js, "t53_runtime", "", "runtime.js");
        if (output != null) assertEquals("runtime ok\nruntime ok\n", output);
    }

    /**
     * Generates a catalogue, runs the Java driver and the JavaScript one (with require, then with the bundle), checks that
     * they print the same, and returns what the Java prints.
     */
    String check(String catalogue, String javaDriver, String mainClass, String jsDefinitions, String jsDriver) throws Exception {
        return check(catalogue, javaDriver, mainClass, jsDefinitions, jsDriver, TEMPLATES);
    }

    String check(String catalogue, String javaDriver, String mainClass, String jsDefinitions, String jsDriver, String templates) throws Exception {
        File dir = new File(OUT + catalogue);
        FileUtils.deleteDirectory(dir);
        String all = T32Log2ProvTest.join(System.getProperty("jdk.module.path"), System.getProperty("java.class.path"));
        // in a child JVM: a generation leaves state in the JVM that could disturb the other tests (see T32)
        String generation = T32Log2ProvTest.java(List.of("-cp", all, ConfigProcessor.class.getName(), RES + catalogue + ".json", ".", ".", ".", templates));
        String java = dir + "/java/" + catalogue + "/" + catalogue + "_cli/src/main/java";
        assertTrue("the catalogue was generated:\n" + generation, new File(java).isDirectory());
        Path js = Path.of(OUT + catalogue + "/js");
        assertTrue("the JavaScript was generated:\n" + generation, Files.exists(js.resolve(JavaScriptBundle.BUNDLE)));

        String expected = runJava(dir, java, all, javaDriver, mainClass);
        String printed = node(js, "t53_" + catalogue, jsDefinitions, jsDriver);
        if (printed != null) assertEquals(catalogue + ": the JavaScript prints what the Java does", expected + expected, printed);
        return expected;
    }

    /** Compiles the generated Java with a driver, runs it, and returns what it prints. */
    static String runJava(File dir, String sources, String classPath, String driver, String mainClass) throws IOException, InterruptedException {
        File classes = new File(dir, "classes");
        classes.mkdirs();
        Path main = dir.toPath().resolve(mainClass + ".java");
        Files.writeString(main, driver);
        List<String> args = new ArrayList<>(List.of("-d", classes.getPath(), "-proc:none", "-nowarn", "-cp", classPath));
        args.addAll(T32Log2ProvTest.sources(sources));
        args.add(main.toString());
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int compiled = javac.run(null, err, err, args.toArray(new String[0]));
        assertEquals("the generated Java compiles:\n" + err, 0, compiled);
        return T32Log2ProvTest.java(List.of("-cp", T32Log2ProvTest.join(classes.getPath(), classPath), mainClass));
    }

    /**
     * Runs a script of t53 with the generated JavaScript of a directory, twice: with load as require, then as pastRequire,
     * once the bundle is loaded; returns what the two print, null if node is not installed.
     */
    static String node(Path js, String name, String definitions, String script) throws Exception {
        String body = read(RES + script);
        String withRequire = "const load = require;\n" + definitions + "\n" + body;
        String withBundle = "require(" + quote(js.resolve(JavaScriptBundle.BUNDLE).toAbsolutePath().toString()) + ");\n"
                + "const load = globalThis.pastRequire;\n" + definitions + "\n" + body;
        String first = runNode(js, name + "_require", withRequire);
        if (first == null) return null;
        return first + runNode(js, name + "_bundle", withBundle);
    }

    static String runNode(Path js, String name, String script) throws Exception {
        Path file = Files.createDirectories(Path.of(OUT)).resolve(name + ".js").toAbsolutePath();
        Files.writeString(file, script);
        ProcessBuilder pb = new ProcessBuilder("node", file.toString()).redirectErrorStream(true);
        pb.environment().put("NODE_PATH", js.toAbsolutePath().toString());
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            System.out.println("[T53] node is not installed: the JavaScript is not run");
            return null;
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(name + ": node runs " + file + "\n" + out, 0, p.waitFor());
        return out;
    }

    static String read(String file) throws IOException {
        return Files.readString(Path.of(file), StandardCharsets.UTF_8);
    }

    static String quote(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }
}
