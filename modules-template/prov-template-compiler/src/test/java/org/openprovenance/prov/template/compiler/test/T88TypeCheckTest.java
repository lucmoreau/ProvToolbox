package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.apache.commons.io.FileUtils;
import org.openprovenance.prov.template.compiler.ConfigProcessor;
import org.openprovenance.prov.template.compiler.configuration.SpecificationFile;
import org.openprovenance.prov.template.compiler.past.Class;
import org.openprovenance.prov.template.compiler.past.type.ClassName;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.openprovenance.prov.template.compiler.past.CastExpression.CAST;
import static org.openprovenance.prov.template.compiler.past.Constant.CONSTANT;
import static org.openprovenance.prov.template.compiler.past.Definition.DEFINITION;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;

/**
 * T88: the compiler started from a folder without {@code target}, as Maven is from the root of a project of several modules that was cleaned.
 * Since T53 the numbers of a catalogue gave the type checker diagnostics, with which it writes a listing into {@code target}: the compilation failed.
 */
public class T88TypeCheckTest extends TestCase {
    static final Path OUT = Path.of("target/t88").toAbsolutePath();

    /** A catalogue with a double and an int has no diagnostic, whatever the language, and needs no folder target. */
    public void testTheNumbersOfACatalogueHaveNoDiagnostic() throws Exception {
        Path dir = emptyFolder("numbers"), here = Path.of("").toAbsolutePath();
        Path config = dir.resolve("catalogue.json");
        Files.writeString(config, Files.readString(Path.of("src/test/resources/t53/number.json")).replace("target/t53/number", "out"));
        String output = java(dir, ConfigProcessor.class.getName(), config.toString(), here.toString(), here.toString(), dir.toString(), here + "/src/test/resources/t53/templates/");
        assertTrue(output, output.contains("PAST Type Checker: No issues found."));
        assertFalse(output, output.contains("diagnostic(s)"));
        assertTrue("the catalogue was generated:\n" + output, Files.exists(dir.resolve("out/python/org/example/t53/measuring/client/integrator/MeasuringIntegratorBuilder.py")));
        assertFalse("the compiler was started from a folder without target", Files.exists(dir.resolve("target")));
    }

    /** Another diagnostic is reported, and does not stop the compilation where its listing cannot be written. */
    public void testADiagnosticDoesNotStopACompilation() throws Exception {
        Path dir = emptyFolder("diagnostic");
        String output = java(dir, T88TypeCheckTest.class.getName());
        assertTrue(output, output.contains("PAST Type Checker: 1 diagnostic(s)"));
        assertTrue(output, output.contains("The registry of the type checker is not written"));
        assertTrue(output, output.contains("went on with 1"));

        Files.createDirectories(dir.resolve("target"));
        output = java(dir, T88TypeCheckTest.class.getName());
        assertTrue(output, output.contains("went on with 1"));
        assertTrue("the listing is written as before where there is a target", Files.exists(dir.resolve("target/registry.json")));
    }

    /** Checks a class that assigns an Object to an Integer. */
    public static void main(String[] args) {
        Class aClass = new Class("Wrong");
        aClass.methods.add(METHOD("test").BODY(DEFINITION(ClassName.INTEGER, VARIABLE("n"), CAST(ClassName.OBJECT, CONSTANT("a")))));
        SpecificationFile.generateJava(aClass, "org.example", "wrong", ".", new Throwable().getStackTrace()[0], null);   // registers it for the type checker; writes nothing yet
        System.out.println("went on with " + SpecificationFile.finalizeTypeChecking().size());
    }

    static Path emptyFolder(String name) throws Exception {
        Path dir = OUT.resolve(name);
        FileUtils.deleteDirectory(dir.toFile());
        return Files.createDirectories(dir);
    }

    /** Runs a class in a JVM of its own, started from a folder. */
    static String java(Path dir, String... args) throws Exception {
        List<String> classPath = new ArrayList<>();
        for (String property : List.of("jdk.module.path", "java.class.path")) {
            String value = System.getProperty(property);
            if (value == null) continue;
            for (String entry : value.split(File.pathSeparator)) if (!entry.isEmpty()) classPath.add(new File(entry).getAbsolutePath());
        }
        List<String> command = new ArrayList<>(List.of(System.getProperty("java.home") + "/bin/java",
                "-Dlog4j2.configurationFile=" + new File("src/test/config/log4j2.xml").getAbsolutePath(), "-cp", String.join(File.pathSeparator, classPath)));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(output, 0, p.waitFor());
        return output;
    }
}
