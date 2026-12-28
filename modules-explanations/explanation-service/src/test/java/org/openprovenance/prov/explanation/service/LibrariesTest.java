package org.openprovenance.prov.explanation.service;

import org.junit.Test;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

/** The libraries of the service, by name: a new one is a decision, written here. */
public class LibrariesTest {
    private static final List<String> ALLOWED = List.of(
            // ProvToolbox: the generator, its queries and transformations, the documents
            "nlg-spec-transformer", "nlg-wrapper", "prov-explanations", "prov-jsonld", "prov-model", "prov-model-scala", "prov-nf", "prov-query",
            "prov-scala-misc", "prov-summarisation", "prov-template", "prov-template-compiler", "prov-validation",
            // English
            "SimpleNLG", "lexaccess-dist",
            // what those are written with
            "scala-library", "scala3-library_3", "parboiled_3", "jackson-annotations", "jackson-core", "jackson-databind", "jackson-module-scala_3",
            "commons-lang3", "commons-text", "jakarta.xml.bind-api", "log4j-api", "log4j-core");
    private static final List<String> TESTS_ONLY = List.of("junit-", "hamcrest-", "surefire-", "prov-template-library-");

    @Test public void noOtherLibrary() {
        String path = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var found = Arrays.stream(path.split(File.pathSeparator)).map(p -> Path.of(p).getFileName().toString())
                .map(n -> n.endsWith(".jar") ? n : "").filter(n -> !n.isEmpty())
                .filter(n -> TESTS_ONLY.stream().noneMatch(n::startsWith))
                .map(n -> n.replaceFirst("-[0-9][^-]*(-SNAPSHOT)?\\.jar$", ""))
                .collect(Collectors.toCollection(TreeSet::new));
        // (in one build of ProvToolbox its own modules may be folders, not jars: they are then not in the list)
        found.addAll(ALLOWED.stream().filter(n -> n.startsWith("nlg-") || n.startsWith("prov-")).toList());
        assertEquals(new TreeSet<>(ALLOWED), found);
    }
}
