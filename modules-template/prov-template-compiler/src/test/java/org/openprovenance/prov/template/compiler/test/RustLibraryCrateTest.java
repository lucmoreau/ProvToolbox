package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.template.compiler.past.emitter.RustProjectGenerator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * RS2: with {@code rust_crate}, the compiler writes a library crate around the generated Rust, where {@code rust_dir} says, for any
 * catalogue, and does not run cargo. Here on a small hand-written tree; the catalogues of prov-template-library are generated with
 * the option, and compiled by the tests of the Rust workspace.
 */
public class RustLibraryCrateTest extends TestCase {

    private Path tree(String name, String srcName) throws Exception {
        Path root = Path.of("target/rs2/" + name);
        org.apache.commons.io.FileUtils.deleteDirectory(root.toFile());
        Path src = srcName == null ? root : root.resolve(srcName);
        Files.createDirectories(src.resolve("org/example/beans"));
        Files.writeString(src.resolve("org/example/beans/a_bean.rs"), "pub struct ABean { pub x: Option<i32> }\n");
        Files.writeString(src.resolve("org/example/beans/b_bean.rs"), "use crate::org::example::beans::a_bean::ABean;\npub fn x(a: &ABean) -> Option<i32> { a.x }\n");
        Files.writeString(src.resolve("json_text.rs"), "pub fn same(a: &str, b: &str) -> bool { a == b }\n");
        Files.createDirectories(src.resolve("empty"));
        return src;
    }

    public void testTheCrateIsALibraryNamedAsAskedWhereRustDirSays() throws Exception {
        Path src = tree("conventional", "src");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "my_catalogue", "1.2.3-SNAPSHOT");
        String cargo = Files.readString(src.getParent().resolve("Cargo.toml"));
        assertTrue(cargo, cargo.contains("name = \"my_catalogue\"") && cargo.contains("version = \"1.2.3\"") && cargo.contains("path = \"src/lib.rs\""));
        assertFalse("a library: no program\n" + cargo, cargo.contains("[[bin]]"));
        assertEquals("the modules, in order; a directory without Rust is not one",
                List.of("pub mod json_text;", "pub mod org;"),
                Files.readAllLines(src.resolve("lib.rs")).stream().filter(l -> l.startsWith("pub mod")).toList());
        assertEquals("pub mod a_bean;\npub mod b_bean;\n", Files.readString(src.resolve("org/example/beans/mod.rs")).replaceAll("(?m)^//.*\n|^\n", ""));
        assertFalse("no main.rs", Files.exists(src.resolve("main.rs")));
    }

    public void testTwoRunsWriteTheSameBytes() throws Exception {
        Path src = tree("twice", "src");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", null);
        String cargo = Files.readString(src.getParent().resolve("Cargo.toml")), lib = Files.readString(src.resolve("lib.rs"));
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", null);
        assertEquals(cargo, Files.readString(src.getParent().resolve("Cargo.toml")));
        assertEquals(lib, Files.readString(src.resolve("lib.rs")));
        assertTrue(cargo.contains("version = \"0.0.0\""));
    }

    /** DR5: the crate depends on prov-model when the catalogue says where it is, and is otherwise the same */
    public void testTheCrateOfAStoreServer() throws Exception {
        Path src = tree("server", "src");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", "../prov-model");
        String without = Files.readString(src.getParent().resolve("Cargo.toml"));
        // the service needs the catalogue's SQL, and its builders
        for (String provModel : new String[]{"../prov-model", null}) {
            try {
                RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", provModel, "../provstore-server");
                fail("accepted without " + (provModel == null ? "prov-model" : "SQL"));
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains(provModel == null ? "rust_prov_model" : "sqlFile"));
            }
        }
        Files.writeString(src.resolve("catalogue.sql"), "");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", "../prov-model", "../provstore-server");
        String cargo = Files.readString(src.getParent().resolve("Cargo.toml"));
        assertTrue(cargo, cargo.contains("provstore-server = { path = \"../provstore-server\", optional = true }\n")
                && cargo.contains("name = \"c_server\"\npath = \"src/main.rs\"\nrequired-features = [\"server\"]\n"));
        assertTrue(Files.readString(src.resolve("main.rs")).contains("use c::{catalogue, documents::CatalogueDocuments};"));
        assertFalse(Files.readString(src.resolve("lib.rs")).contains("main"));
        // without the setting again: the program goes, and the crate is as it was; a program that is not generated stays
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", "../prov-model");
        assertFalse(Files.exists(src.resolve("main.rs")));
        assertEquals(without, Files.readString(src.getParent().resolve("Cargo.toml")));
        Files.writeString(src.resolve("main.rs"), "fn main() {}\n");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", "../prov-model");
        assertTrue(Files.exists(src.resolve("main.rs")));
    }

    public void testTheCrateOfAProvModel() throws Exception {
        Path src = tree("model", "src");
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api");
        String without = Files.readString(src.getParent().resolve("Cargo.toml"));
        assertFalse(without, without.contains("prov-model"));
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", "../store-api", "../prov-model");
        String path = Files.readString(src.getParent().resolve("Cargo.toml"));
        assertEquals(without, path.replace("prov-model = { path = \"../prov-model\" }\n", ""));
        assertFalse(without.equals(path));
        RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0", null, "0.1");
        String version = Files.readString(src.getParent().resolve("Cargo.toml"));
        assertTrue(version, version.contains("prov-model = { version = \"0.1\" }\n"));
    }

    public void testADirectoryNotNamedSrcIsTheCratesRoot() throws Exception {
        Path src = tree("flat", null);
        RustProjectGenerator.writeLibraryCrate(src.toString(), "flat_catalogue", "0.1");
        String cargo = Files.readString(src.resolve("Cargo.toml"));
        assertTrue(cargo, cargo.contains("path = \"lib.rs\"") && cargo.contains("version = \"0.1.0\""));
    }

    public void testANameCargoRefusesIsRefused() {
        for (String bad : List.of("My-Crate", "1abc", "a b", "")) {
            try {
                RustProjectGenerator.writeLibraryCrate("target/rs2/bad/src", bad, null);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("not a crate name"));
            }
        }
        try {
            RustProjectGenerator.writeLibraryCrate(null, "good", null);
            fail("accepted no rust_dir");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("needs rust_dir"));
        }
    }

    /** The crates written compile, both layouts; cargo needs no network for them when serde is in its cache. */
    public void testTheCratesCompile() throws Exception {
        for (String[] layout : new String[][]{{"cargo_src", "src"}, {"cargo_flat", null}}) {
            Path src = tree(layout[0], layout[1]);
            RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0");
            Path root = layout[1] == null ? src : src.getParent();
            String[] r = T36Fixture.run(List.of("cargo", "check", "--offline"), root.toFile());
            if (r == null) {
                System.out.println("[RS2] cargo is not installed: the crates written are not compiled");
                return;
            }
            assertEquals(r[1], "0", r[0]);
            RustProjectGenerator.writeLibraryCrate(src.toString(), "c", "1.0.0");   // again, with cargo's own directory beside
            assertEquals(List.of("pub mod json_text;", "pub mod org;"),
                    Files.readAllLines(src.resolve("lib.rs")).stream().filter(l -> l.startsWith("pub mod")).toList());
        }
    }
}
