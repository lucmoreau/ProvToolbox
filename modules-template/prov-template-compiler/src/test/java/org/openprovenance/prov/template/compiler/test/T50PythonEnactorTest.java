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
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * T50: the enactors generated for an {@code integrator} catalogue number a template's outputs in Python as in Java.
 * Generates two catalogues, {@code t50/one.json} (one template, so that {@code process} is not overloaded) and
 * {@code t50/two.json} (two templates, one with a text output), and runs the same calls with the generated Java and with
 * the generated Python, whose runtime is that of prov-template-library: a {@code LocalEnactor}, with positive then with
 * negative numbers, and a {@code BeanHistory} whose counters are given. Each driver prints the outputs and the history,
 * and both must print the same.
 * <p>
 * {@code t50/composite.json} adds a composite of the first template: a {@code BeanEnactor2Composite}, whose realiser is
 * written in the driver (it prints the query, and answers with given rows), and {@code BeanCompleter3}, made from a getter
 * and from a map. The access-control classes are for the Java server only, and have no Python.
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

    static final String COMPOSITE_JAVA = String.join("\n",
            "import java.util.*;",
            "import java.util.function.*;",
            "import org.example.t50.catalogue.integrator.*;",
            "import org.example.t50.checking.client.integrator.*;",
            "import org.example.t50.making.client.integrator.*;",
            "import org.openprovenance.prov.client.Getter;",
            "public class T50Main {",
            "  static class Rows { List<Map<String, Object>> rows = new ArrayList<>(); int current = 0; }",
            "  static Rows rows(int... firsts) {",
            "    Rows rs = new Rows();",
            "    for (int i : firsts) { Map<String, Object> m = new HashMap<>(); m.put(\"ID\", i); m.put(\"parent\", 900); m.put(\"made\", i + 1); m.put(\"used_curve\", i + 2); m.put(\"used_config\", i + 3); m.put(\"report\", \"r\" + i); m.put(\"used_plot\", i + 4); rs.rows.add(m); }",
            "    return rs;",
            "  }",
            "  static class FromGetter extends BeanCompleter3 {",
            "    final Rows rs;",
            "    FromGetter(Rows rs) { super(new Getter() { public <T> T get(Class<T> cl, String col) { return (T) rs.rows.get(rs.current).get(col); } }); this.rs = rs; }",
            "    public boolean next() { rs.current++; return rs.current < rs.rows.size(); }",
            "    public Integer getValueFromLocation() { return (Integer) rs.rows.get(0).get(\"parent\"); }",
            "    public void setValueInLocation() { System.out.println(\"location \" + rs.current); }",
            "    public void postEnactmentProcessing(Integer id, String template) { System.out.println(\"post \" + id + \" \" + template); }",
            "  }",
            "  static class FromMap extends BeanCompleter3 {",
            "    FromMap(Map<String, Object> m) { super(m); }",
            "    public boolean next() { return false; }",
            "    public Integer getValueFromLocation() { return 77; }",
            "    public void setValueInLocation() { System.out.println(\"location of a map\"); }",
            "  }",
            "  static class Realiser implements EnactorImplementation<Rows> {",
            "    final Rows rs;",
            "    Realiser(Rows rs) { this.rs = rs; }",
            "    public <IN, OUT> OUT generic_enact(OUT output, IN bean, Consumer<IN> checker, BiConsumer<StringBuilder, IN> queryInvoker, BiConsumer<Rows, OUT> completeBean) {",
            "      checker.accept(bean);",
            "      StringBuilder sb = new StringBuilder();",
            "      queryInvoker.accept(sb, bean);",
            "      System.out.println(\"query \" + sb);",
            "      completeBean.accept(rs, output);",
            "      return output;",
            "    }",
            "    public BeanCompleter2 beanCompleterFactory(Rows rs) { return new BeanCompleter2(rs.rows.get(0)); }",
            "    public BeanCompleter2 beanCompleterFactory(Rows rs, Integer[] extra) { System.out.println(\"extra \" + extra.length); return new FromGetter(rs); }",
            "  }",
            "  static void show(Making_compositeOutputs o) {",
            "    System.out.println(\"composite \" + o.ID + \" \" + o.count + \" \" + o.type + \" \" + o.__elements.size());",
            "    for (MakingOutputs m : o.__elements) System.out.println(\"element \" + m.ID + \" \" + m.made + \" \" + m.used_curve + \" \" + m.used_config);",
            "  }",
            "  static BeanEnactor2Composite<Rows> enactor(Rows rs) { return new BeanEnactor2Composite<>(new Realiser(rs), new BeanChecker2()); }",
            "  public static void main(String[] args) {",
            "    Making_compositeInputs in = new Making_compositeInputs();",
            "    for (String plot : List.of(\"p1\", \"p2\")) { MakingInputs_1 e = new MakingInputs_1(); e.plot = plot; e.curve = \"c\"; e.config = \"f\"; e.making = \"m\"; e.made = 5; in.addElements(e); }",
            "    show(enactor(rows(10, 20)).process(in));",
            "    MakingInputs one = new MakingInputs(); one.plot = \"it's\"; one.curve = \"c\"; one.config = \"f\"; one.making = \"m\";",
            "    MakingOutputs made = enactor(rows(30)).process(one);",
            "    System.out.println(\"making \" + made.ID + \" \" + made.made);",
            "    CheckingInputs c = new CheckingInputs(); c.plot = \"p1\"; c.checking = \"k\";",
            "    System.out.println(\"checking \" + enactor(rows(40)).process(c).report);",
            "    c.copies = 2;",
            "    System.out.println(\"checking \" + enactor(rows(50)).process(c).report);",
            "    one.plot = null;",
            "    try { enactor(rows(60)).process(one); } catch (IllegalArgumentException e) { System.out.println(\"refused\"); }",
            "    show(new FromMap(rows(70).rows.get(0)).process(new Making_compositeOutputs()));",
            "  }",
            "}");

    static final String COMPOSITE_PYTHON = String.join("\n",
            "from org.example.t50.catalogue.integrator.BeanChecker2 import BeanChecker2",
            "from org.example.t50.catalogue.integrator.BeanCompleter2 import BeanCompleter2",
            "from org.example.t50.catalogue.integrator.BeanCompleter3 import BeanCompleter3",
            "from org.example.t50.catalogue.integrator.BeanEnactor2Composite import BeanEnactor2Composite",
            "from org.example.t50.catalogue.integrator.EnactorImplementation import EnactorImplementation",
            "from org.example.t50.checking.client.integrator.CheckingInputs import CheckingInputs",
            "from org.example.t50.making.client.integrator.MakingInputs import MakingInputs",
            "from org.example.t50.making.client.integrator.MakingInputs_1 import MakingInputs_1",
            "from org.example.t50.making.client.integrator.Making_compositeInputs import Making_compositeInputs",
            "from org.example.t50.making.client.integrator.Making_compositeOutputs import Making_compositeOutputs",
            "from past.exception.IllegalArgumentException import IllegalArgumentException",
            "from past.util.Map import Map",
            "from past.util.StringBuilder import StringBuilder",
            "class Rows:",
            "    def __init__(self, *firsts):",
            "        self.current = 0",
            "        self.rows = [Map({'ID': i, 'parent': 900, 'made': i + 1, 'used_curve': i + 2, 'used_config': i + 3, 'report': 'r' + str(i), 'used_plot': i + 4}) for i in firsts]",
            "    def get(self, cl, col): return self.rows[self.current].get(col)",
            "class FromGetter(BeanCompleter3):",
            "    def __init__(self, rs):",
            "        super().__init2__(rs)",
            "        self.rs = rs",
            "    def next(self):",
            "        self.rs.current += 1",
            "        return self.rs.current < len(self.rs.rows)",
            "    def getValueFromLocation(self): return self.rs.rows[0].get('parent')",
            "    def setValueInLocation(self): print('location', self.rs.current)",
            "    def postEnactmentProcessing(self, id, template): print('post', id, template)",
            "class FromMap(BeanCompleter3):",
            "    def next(self): return False",
            "    def getValueFromLocation(self): return 77",
            "    def setValueInLocation(self): print('location of a map')",
            "class Realiser(EnactorImplementation):",
            "    def __init__(self, rs): self.rs = rs",
            "    def generic_enact(self, output, bean, checker, queryInvoker, completeBean):",
            "        checker(bean)",
            "        sb = StringBuilder()",
            "        queryInvoker(sb, bean)",
            "        print('query', sb.toString())",
            "        completeBean(self.rs, output)",
            "        return output",
            "    def beanCompleterFactory_result(self, rs): return BeanCompleter2(rs.rows[0])",
            "    def beanCompleterFactory_result_integer_array(self, rs, extra):",
            "        print('extra', len(extra))",
            "        return FromGetter(rs)",
            "def show(o):",
            "    print('composite', o.ID, o.count, o.type, len(o.elements))",
            "    for m in o.elements: print('element', m.ID, m.made, m.used_curve, m.used_config)",
            "def enactor(*firsts): return BeanEnactor2Composite(Realiser(Rows(*firsts)), BeanChecker2())",
            "composite = Making_compositeInputs()",
            "for plot in ('p1', 'p2'): composite.addElements(MakingInputs_1(plot=plot, curve='c', config='f', making='m', made=5))",
            "show(enactor(10, 20).process_making_composite_inputs(composite))",
            "one = MakingInputs(plot=\"it's\", curve='c', config='f', making='m')",
            "made = enactor(30).process_making_inputs(one)",
            "print('making', made.ID, made.made)",
            "c = CheckingInputs(plot='p1', checking='k')",
            "print('checking', enactor(40).process_checking_inputs(c).report)",
            "c.copies = 2",
            "print('checking', enactor(50).process_checking_inputs(c).report)",
            "one.plot = None",
            "try: enactor(60).process_making_inputs(one)",
            "except IllegalArgumentException: print('refused')",
            "show(FromMap(Rows(70).rows[0]).process_making_composite_outputs(Making_compositeOutputs()))",
            "");

    /** A composite: BeanEnactor2Composite and BeanCompleter3, with the classes that they use. */
    public void testComposite() throws Exception {
        String output = check("composite", COMPOSITE_JAVA, COMPOSITE_PYTHON);
        assertTrue("the composite is given its own number:\n" + output, output.contains("composite 900 2 t50.Making 2\nelement 10 11 12 13\nelement 20 21 22 23\n"));
        assertTrue("a completer made from a map:\n" + output, output.contains("composite 77 1 t50.Making 1\nelement 70 71 72 73\n"));
        assertTrue("the text is quoted in the query:\n" + output, output.contains("'it''s'::TEXT"));
        assertTrue("an absent number is null in the query:\n" + output, output.contains("null"));
        assertTrue("the checker refuses an absent compulsory input:\n" + output, output.contains("refused\n"));

        // the access control of the server, which needs prov-model, has no Python; what remains can all be imported
        String python = OUT + "composite/python";
        try (Stream<Path> files = Files.walk(Path.of(OUT + "composite/java"))) {
            assertTrue("the Java is generated", files.anyMatch(p -> p.endsWith("BeanEnactor4Composite.java")));
        }
        List<String> modules;
        try (Stream<Path> files = Files.walk(Path.of(python))) {
            modules = files.map(p -> Path.of(python).relativize(p).toString())
                    .filter(p -> p.endsWith(".py"))
                    .map(p -> p.substring(0, p.length() - 3).replace(File.separatorChar, '.'))
                    .collect(Collectors.toList());
        }
        assertEquals("no Python for access control", List.of(), modules.stream().filter(m -> m.contains(".access_control.")).collect(Collectors.toList()));
        List<String> integrator = modules.stream().filter(m -> m.contains(".integrator.")).collect(Collectors.toList());
        assertTrue("the integrator's classes are generated: " + integrator, integrator.contains("org.example.t50.catalogue.integrator.BeanEnactor2Composite"));
        checkModules("composite", python);
        runPython("T63: classes that failed when they were used", python, "t63_composite", T63_PYTHON);
    }

    static final String T63_PYTHON = String.join("\n",
            "from org.example.t50.catalogue.client.configurator2.EnactorConfigurator2 import EnactorConfigurator2",
            "from org.example.t50.catalogue.client.logger.Logger import Logger",
            "from org.example.t50.catalogue.client.logger.TemplateBuilders import TemplateBuilders",
            "from org.example.t50.catalogue.common.BeanCompleter import BeanCompleter",
            "from org.example.t50.catalogue.configurator.CsvRecord2ObjectRecordConfigurator import CsvRecord2ObjectRecordConfigurator",
            "from org.example.t50.catalogue.configurator.EnactorConfigurator import EnactorConfigurator",
            "from past.exception.UnsupportedOperationException import UnsupportedOperationException",
            "from past.util.List import List",
            "from past.util.Map import Map",
            "record = ['t50.Making', 'p1', 'c', 'f', 'm', '4', '2', '3']",
            "class Enactor:",
            "    def process_making_inputs(self, bean): return 'inputs', bean.plot",
            "    def process_making_bean(self, bean): return 'bean', bean.made",
            // the lambda uses a local variable of the method that makes it
            "assert EnactorConfigurator2(Enactor()).making(Logger.making)(record) == ('inputs', 'p1')",
            "assert EnactorConfigurator(Enactor()).making(Logger.making)(record) == ('bean', 4)",
            "assert CsvRecord2ObjectRecordConfigurator().making(Logger.making)(record) == ['t50.Making', 'p1', 'c', 'f', 'm', 4, 2, 3]",
            // the Logger, and its tables
            "assert TemplateBuilders().makingBuilder is Logger.making",
            "assert list(Logger.simpleBeanConverters) == ['t50.Making', 't50.Checking', 't50.MakingComposite']",
            "assert list(Logger.initializeCompositeBeanTable(type('C', (), {'making_composite': lambda self, b: b})())) == ['t50.MakingComposite']",
            // the composite: its methods called without this, and those that throw
            "records = List([['t50.MakingComposite', None, '1', 't50.Making'], record])",
            "composite = Logger.making_composite.aRecord2BeanConverter(records)",
            "assert composite.count == 1 and [e.made for e in composite.elements] == [4]",
            "inputs = Logger.making_composite.getIntegrator().aRecord2InputsConverter(records)",
            "assert inputs.count == 1 and [e.plot for e in inputs.elements] == ['p1']",
            "try:",
            "    Logger.making_composite.getNodes()",
            "    assert False",
            "except UnsupportedOperationException:",
            "    pass",
            // a completer from a map, and from a getter
            "assert BeanCompleter(Map({'ID': 5})).getter.get(int, 'ID') == 5",
            "class Getter:",
            "    def get(self, cl, key): return key + '!'",
            "class FromGetter(BeanCompleter):",
            "    def __init__(self): super().__init2__(Getter())",
            "assert FromGetter().getter.get(str, 'ID') == 'ID!'",
            "");

    /** T63: every generated module can be imported, and none uses a name that is defined nowhere, or a static method of Java. */
    static void checkModules(String what, String python) throws Exception {
        String[] r = T36Fixture.run(List.of("python3", "-I", "-B", "src/test/resources/t63/check_python.py",
                new File(python).getAbsolutePath(), new File(RUNTIME).getAbsolutePath()), null);
        if (r == null) {
            System.out.println("[T63] python3 is not installed: the Python is not checked");
            return;
        }
        assertEquals(what + ": the generated Python modules", "0: ", r[0] + ": " + r[1].trim());
    }

    /** The lists and maps of the Python runtime have the usual operations of Python, and the methods that the generated code calls. */
    public void testPythonCollections() throws Exception {
        runPython("the runtime's collections", OUT, "t50_collections", String.join("\n",
                "import json",
                "from past.util.List import List",
                "from past.util.Map import Map",
                "l = List()",
                "assert not l and len(l) == l.size() == 0",
                "assert l.append('a').append('b') is l",
                "assert len(l) == l.size() == 2 and l[0] == l.get(0) == 'a' and l[-1] == 'b' and l[0:1] == ['a']",
                "assert l.put(1, 'c') is l and list(l) == [x for x in l] == ['a', 'c'] and 'c' in l and l == ['a', 'c']",
                "l[0] = 'z'",
                "l.extend(['y'])",
                "assert l.toString() == ['z', 'c', 'y'] and sorted(l) == ['c', 'y', 'z'] and json.dumps(l) == '[\"z\", \"c\", \"y\"]'",
                "l.clear()",
                "assert l.size() == len(l) == 0 and List([1, 2]).size() == 2",
                "m = Map()",
                "assert m.put('k', 1).put('j', 2) is m",
                "assert len(m) == m.size() == 2 and m['k'] == m.get('k') == 1 and m.containsKey('k') and 'k' in m and 'x' not in m",
                "assert m.get('x') is None and list(m) == ['k', 'j'] and dict(m.items()) == m.toString() == {'k': 1, 'j': 2}",
                "m['k'] = 3",
                "assert m.get('k') == 3 and json.dumps(m) == '{\"k\": 3, \"j\": 2}'",
                "m.clear()",
                "assert m.size() == 0 and m.put('k', 1).get('k') == 1 and Map({'a': 1}).get('a') == 1",
                ""));
    }

    /** Runs a script with the generated Python and the runtime, and returns what it prints; null if python3 is not installed. */
    static String runPython(String what, String python, String name, String script) throws Exception {
        Path file = Files.createDirectories(Path.of(OUT)).resolve(name + ".py");
        Files.writeString(file, script);
        String[] r = T36Fixture.run(List.of("python3", "-I", "-B", "-c",
                "import sys, runpy; sys.path[:0] = sys.argv[1:3]; runpy.run_path(sys.argv[3])",
                new File(python).getAbsolutePath(), new File(RUNTIME).getAbsolutePath(), file.toString()), null);
        if (r == null) {
            System.out.println("[T50] python3 is not installed: the Python is not run");
            return null;
        }
        assertEquals(what + ": " + r[1], "0", r[0]);
        return r[1];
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

        checkModules(catalogue, dir + "/python");
        String expected = runJava(dir, java, all, javaDriver);
        String printed = runPython(catalogue + ": the generated Python runs", dir + "/python", "t50_" + catalogue, pythonDriver);
        if (printed != null) assertEquals(catalogue + ": the Python prints what the Java does", expected, printed);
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
