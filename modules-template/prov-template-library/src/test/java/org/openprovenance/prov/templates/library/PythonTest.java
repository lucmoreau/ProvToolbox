package org.openprovenance.prov.templates.library;

import junit.framework.TestCase;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * T48: runs the Python scripts of {@code src/test/python} on the Python that the build generates for the library.
 * Nothing is run when python3 is not installed.
 */
public class PythonTest extends TestCase {

    static final String GENERATED = "target/generated-python";
    static final String RUNTIME = "src/main/python";

    public void testBeans() throws Exception {
        run("test.py");
    }

    public void testBuildersAndLogger() throws Exception {
        run("test2.py");
    }

    private static void run(String script) throws IOException, InterruptedException {
        assertTrue("the build generates " + GENERATED, new File(GENERATED).isDirectory());
        Path output = Path.of("target", script + ".txt");
        ProcessBuilder builder = new ProcessBuilder("python3", "-B", "src/test/python/" + script)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment().put("PYTHONPATH", GENERATED + File.pathSeparator + RUNTIME);
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            System.out.println("[T48] python3 is not installed: " + script + " is not run");
            return;
        }
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail(script + " does not end");
        }
        assertEquals(script + ":\n" + Files.readString(output, StandardCharsets.UTF_8), 0, process.exitValue());
    }
}
