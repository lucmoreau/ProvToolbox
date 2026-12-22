package org.openprovenance.prov.service.core;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** T57: a lexicon that is missing, or empty, is reported, and nothing is created in its place. */
public class LexiconTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String lexicon(String script) throws IOException {
        File data = folder.newFile("lexAccess2013.data");
        Files.writeString(folder.newFile("lexAccess2013.script").toPath(), script);
        return data.getPath();
    }

    @Test
    public void lexiconWithItsTables() throws IOException {
        String location = lexicon("SET SCHEMA PUBLIC\nCREATE CACHED TABLE PUBLIC.LEX_RECORD(EUI CHAR(8))\n");
        assertNull(Lexicon.problem(location));
        assertNull("the suffix may be left out", Lexicon.problem(location.replace(".data", "")));
    }

    /** What HSQLDB leaves when it is asked for a database that does not exist. */
    @Test
    public void databaseWithoutTheTables() throws IOException {
        String problem = Lexicon.problem(lexicon("SET SCHEMA PUBLIC\n"));
        assertTrue(problem, problem.contains("no table LEX_RECORD"));
    }

    @Test
    public void missingLexicon() {
        String problem = Lexicon.problem(new File(folder.getRoot(), "lexAccess2013.data").getPath());
        assertTrue(problem, problem.contains("there is no lexicon at " + folder.getRoot()) && problem.contains("XPLAIN_LEXICON"));
        assertEquals("nothing is created", 0, folder.getRoot().list().length);
        assertTrue(Lexicon.problem(null).startsWith("no lexicon is configured"));
        assertTrue(Lexicon.problem(" ").startsWith("no lexicon is configured"));
    }
}
