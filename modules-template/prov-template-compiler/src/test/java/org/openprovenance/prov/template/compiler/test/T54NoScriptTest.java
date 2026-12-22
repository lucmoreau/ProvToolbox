package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.template.compiler.ConfigProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** T54: {@code script} and {@code script_dir} are optional: without either, a catalogue compiles, and has no script. */
public class T54NoScriptTest extends TestCase {
    private static final String KEYS = "  \"script\": \"t50_run\",\n  \"script_dir\": \"target/t50/one/bin\",\n";

    private void compile(String name, String keys) throws Exception {
        String catalogue = Files.readString(Path.of("src/test/resources/t50/one.json"));
        assertTrue(catalogue.contains(KEYS));
        Path config = Files.createDirectories(Path.of("target/t54/" + name)).resolve("catalogue.json");
        Files.writeString(config, catalogue.replace(KEYS, keys).replace("target/t50/one", "target/t54/" + name));
        org.openprovenance.prov.model.ProvFactory pf = org.openprovenance.prov.vanilla.ProvFactory.getFactory();
        new ConfigProcessor(pf).processTemplateGenerationConfig(config.toString(), ".", ".", ".", List.of("src/test/resources/t50/"), pf);
        assertTrue("the classes are generated", Files.exists(Path.of("target/t54/" + name + "/java")));
    }

    public void testNeither() throws Exception {
        compile("neither", "");
        assertFalse(Files.exists(Path.of("target/t54/neither/bin")));
    }

    public void testNoName() throws Exception {
        compile("noname", "  \"script_dir\": \"target/t54/noname/bin\",\n");
        assertFalse(Files.exists(Path.of("target/t54/noname/bin")));
    }

    public void testNoFolder() throws Exception {
        compile("nofolder", "  \"script\": \"t54_run\",\n");
    }

    public void testBoth() throws Exception {
        compile("both", KEYS);
        assertTrue(Files.isExecutable(Path.of("target/t54/both/bin/t50_run")));
    }
}
