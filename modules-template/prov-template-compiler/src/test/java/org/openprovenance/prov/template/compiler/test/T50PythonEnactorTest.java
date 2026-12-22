package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.apache.commons.io.FileUtils;
import org.openprovenance.prov.template.compiler.ConfigProcessor;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * T50: the enactors generated for an {@code integrator} catalogue number a template's outputs in Python as in Java.
 * Generates two catalogues, {@code t50/one.json} (one template, so that {@code process} is not overloaded) and
 * {@code t50/two.json} (two templates, one with a text output), and runs the same calls with the generated Java and with
 * the generated Python, whose runtime is that of prov-template-library: a {@code LocalEnactor}, with positive then with
 * negative numbers, and a {@code BeanHistory} whose counters are given. Each driver prints the outputs and the history,
 * and both must print the same.
 */
public class T50PythonEnactorTest extends TestCase {

    static final String RES = "src/test/resources/t50/";
    static final String OUT = "target/t50/";
    static final String RUNTIME = "../prov-template-library/src/main/python";

    static final String JAVA = String.join("\n",
            "import java.util.*;",
            "import java.util.concurrent.atomic.AtomicInteger;",
            "import org.example.t50.catalogue.integrator.*;",
            "import org.example.t50.making.client.common.*;",
            "import org.example.t50.making.client.integrator.*;",
            "%IMPORTS%",
            "public class T50Main {",
            "  static MakingInputs making(String plot) { MakingInputs in = new MakingInputs(); in.plot = plot; in.curve = \"curve\"; return in; }",
            "  static void show(MakingOutputs o) { System.out.println(\"making \" + o.ID + \" \" + o.made + \" \" + o.used_curve + \" \" + o.used_config); }",
            "  static void run(BeanHistory<BeanLocalEnactor3> e) {",
            "    show(e.process(making(\"p1\")));",
            "    %CHECKING%",
            "    show(e.process(making(\"p2\")));",
            "    for (Object o : e.getHistory()) if (o instanceof MakingBean) { MakingBean b = (MakingBean) o; System.out.println(\"history \" + b.plot + \" \" + b.curve + \" \" + b.made + \" \" + b.used_curve + \" \" + b.used_config); }",
            "    System.out.println(\"usage \" + e.getDelegator().getCounterMap().get(\"usage\").get());",
            "    System.out.println(\"used_curve \" + e.getDelegator().getRecordedValues().get(\"used_curve\").get(1));",
            "  }",
            "  public static void main(String[] args) {",
            "    run(new LocalEnactor(false));",
            "    run(new LocalEnactor(true));",
            "    Map<String, AtomicInteger> counters = new HashMap<>();",
            "    counters.put(\"generation\", new AtomicInteger(7));",
            "    counters.put(\"usage\", new AtomicInteger(42));",
            "    run(new BeanHistory<>(new BeanLocalEnactor3(counters, new HashMap<>(), false), new LinkedList<>()));",
            "    System.out.println(\"counters \" + counters.get(\"generation\").get() + \" \" + counters.get(\"usage\").get());",
            "  }",
            "}");
    static final String JAVA_IMPORTS = "import org.example.t50.checking.client.integrator.*;";
    static final String JAVA_CHECKING = "CheckingInputs c = new CheckingInputs(); c.plot = \"p1\"; CheckingOutputs k = e.process(c); "
            + "System.out.println(\"checking \" + k.ID + \" \" + (k.report instanceof String) + \" \" + k.report + \" \" + k.used_plot);";

    static final String PYTHON = String.join("\n",
            "from org.example.t50.catalogue.integrator.BeanHistory import BeanHistory",
            "from org.example.t50.catalogue.integrator.BeanLocalEnactor3 import BeanLocalEnactor3",
            "from org.example.t50.catalogue.integrator.LocalEnactor import LocalEnactor",
            "from org.example.t50.making.client.common.MakingBean import MakingBean",
            "from org.example.t50.making.client.integrator.MakingInputs import MakingInputs",
            "from past.lang.AtomicInteger import AtomicInteger",
            "from past.util.List import List",
            "from past.util.Map import Map",
            "%IMPORTS%",
            "def show(o): print('making', o.ID, o.made, o.used_curve, o.used_config)",
            "def run(e):",
            "    show(e.%PROCESS%(MakingInputs(plot='p1', curve='curve')))",
            "    %CHECKING%",
            "    show(e.%PROCESS%(MakingInputs(plot='p2', curve='curve')))",
            "    for b in e.getHistory():",
            "        if isinstance(b, MakingBean): print('history', b.plot, b.curve, b.made, b.used_curve, b.used_config)",
            "    print('usage', e.getDelegator().getCounterMap().get('usage').get())",
            "    print('used_curve', e.getDelegator().getRecordedValues().get('used_curve').get(1))",
            "run(LocalEnactor(False))",
            "run(LocalEnactor(True))",
            "counters = Map()",
            "counters.put('generation', AtomicInteger(7))",
            "counters.put('usage', AtomicInteger(42))",
            "run(BeanHistory(BeanLocalEnactor3(counters, Map(), False), List()))",
            "print('counters', counters.get('generation').get(), counters.get('usage').get())",
            "");
    static final String PYTHON_IMPORTS = "from org.example.t50.checking.client.integrator.CheckingInputs import CheckingInputs";
    static final String PYTHON_CHECKING = "k = e.process_checking_inputs(CheckingInputs(plot='p1')); "
            + "print('checking', k.ID, str(isinstance(k.report, str)).lower(), k.report, k.used_plot)";

    /** One template: process is not overloaded, and keeps its name in Python. */
    public void testOneTemplate() throws Exception {
        String output = check("one", JAVA.replace("%IMPORTS%", "").replace("%CHECKING%", ""),
                PYTHON.replace("%IMPORTS%", "").replace("%CHECKING%", "pass").replace("%PROCESS%", "process"));
        assertTrue("positive numbers, one counter for each table:\n" + output,
                output.startsWith("making 4000 2000 3000 3001\nmaking 4001 2001 3002 3003\nhistory p1 curve 2000 3000 3001\nhistory p2 curve 2001 3002 3003\n"));
        assertTrue("negative numbers:\n" + output, output.contains("making -4000 -2000 -3000 -3001\n"));
        assertTrue("the counters go on from the numbers given:\n" + output, output.endsWith("counters 9 46\n"));
    }

    /** Two templates: process is overloaded, and each one is named after its inputs in Python. */
    public void testTwoTemplates() throws Exception {
        String output = check("two", JAVA.replace("%IMPORTS%", JAVA_IMPORTS).replace("%CHECKING%", JAVA_CHECKING),
                PYTHON.replace("%IMPORTS%", PYTHON_IMPORTS).replace("%CHECKING%", PYTHON_CHECKING).replace("%PROCESS%", "process_making_inputs"));
        assertTrue("a text output is numbered too, with a text:\n" + output, output.contains("checking 6000 true 5000 3002\n"));
    }

    /** Generates a catalogue, runs the two drivers, checks that they print the same, and returns what the Java prints. */
    String check(String catalogue, String javaDriver, String pythonDriver) throws Exception {
        File dir = new File(OUT + catalogue);
        FileUtils.deleteDirectory(dir);
        String all = T32Log2ProvTest.join(System.getProperty("jdk.module.path"), System.getProperty("java.class.path"));
        // in a child JVM: a generation leaves state in the JVM that could disturb the other tests (see T32)
        String generation = T32Log2ProvTest.java(List.of("-cp", all, ConfigProcessor.class.getName(), RES + catalogue + ".json", ".", ".", ".", RES));
        String java = dir + "/java/" + catalogue + "/" + catalogue + "_cli/src/main/java";
        assertTrue("the catalogue was generated:\n" + generation, new File(java).isDirectory());

        String expected = runJava(dir, java, all, javaDriver);
        Path script = dir.toPath().resolve("t50_main.py");
        Files.writeString(script, pythonDriver);
        String python = dir.getAbsolutePath() + "/python";
        String[] r = T36Fixture.run(List.of("python3", "-I", "-B", "-c",
                "import sys, runpy; sys.path[:0] = sys.argv[1:3]; runpy.run_path(sys.argv[3])",
                python, new File(RUNTIME).getAbsolutePath(), script.toString()), null);
        if (r == null) {
            System.out.println("[T50] python3 is not installed: the generated Python is not run");
        } else {
            assertEquals(catalogue + ": the generated Python runs: " + r[1], "0", r[0]);
            assertEquals(catalogue + ": the Python prints what the Java does", expected, r[1]);
        }
        return expected;
    }

    static String runJava(File dir, String sources, String classPath, String driver) throws IOException, InterruptedException {
        File classes = new File(dir, "classes");
        classes.mkdirs();
        Path main = dir.toPath().resolve("T50Main.java");
        Files.writeString(main, driver);
        List<String> args = new ArrayList<>(List.of("-d", classes.getPath(), "-proc:none", "-nowarn", "-cp", classPath));
        args.addAll(T32Log2ProvTest.sources(sources));
        args.add(main.toString());
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals("the generated Java compiles:\n" + err, 0, javac.run(null, null, err, args.toArray(new String[0])));
        return T32Log2ProvTest.java(List.of("-cp", T32Log2ProvTest.join(classes.getPath(), classPath), "T50Main"));
    }
}
