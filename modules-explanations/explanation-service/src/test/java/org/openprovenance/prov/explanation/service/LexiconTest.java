package org.openprovenance.prov.explanation.service;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Each way a lexicon can be wrong is said, and nothing is created: it never ends in empty sentences. */
public class LexiconTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private Path folder;

    @Before public void whole() throws Exception {
        folder = temporary.getRoot().toPath();
        Files.writeString(folder.resolve("lexAccess2013.data"), "1234");
        Files.writeString(folder.resolve("lexAccess2013.script"), "CREATE CACHED TABLE PUBLIC.LEX_RECORD(...)\n");
        Files.writeString(folder.resolve("lexAccess2013.properties"), "version=2.2.8\nreadonly=true\n");
    }

    private void refused(String reason) {
        String message = assertThrows(IllegalStateException.class, () -> Lexicon.in(folder, 4)).getMessage();
        assertTrue(message, message.contains(reason));
    }

    @Test public void wholeAndReadOnly() {
        Lexicon.in(folder, 4);
    }

    @Test public void missing() throws Exception {
        for (String kind : new String[]{"properties", "script", "data"}) {
            Files.delete(folder.resolve("lexAccess2013." + kind));
            refused("lexAccess2013." + kind + " is missing");
        }
        assertEquals("nothing is created", 0, folder.toFile().list().length);
    }

    @Test public void cutShort() throws Exception {
        Files.writeString(folder.resolve("lexAccess2013.data"), "123");
        refused("is not whole: 3 bytes, not 4");
    }

    @Test public void theEmptyDatabaseThatTheLibraryMakes() throws Exception {
        Files.writeString(folder.resolve("lexAccess2013.script"), "SET SCHEMA PUBLIC\n");
        refused("no table LEX_RECORD");
    }

    @Test public void onePerhapsOfAnotherProgram() throws Exception {
        Files.writeString(folder.resolve("lexAccess2013.properties"), "version=2.2.8\nmodified=yes\n");
        refused("is not read-only");
    }
}
