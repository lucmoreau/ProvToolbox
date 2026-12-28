package org.openprovenance.prov.explanation.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The dictionary of English word forms, {@code lexAccess2013}: a HSQLDB database in files, in a folder of the service's own
 * (README.md, The lexicon). HSQLDB's lock lets one process at a time open it for writing, and what goes wrong is
 * silent: the generator then writes empty sentences, and where there is no database it makes an empty one. So the folder is
 * always named, its files are checked before they are opened, they are opened for reading only, and {@code ownCopy.sh} makes
 * the copy.
 */
public final class Lexicon {
    static final String NAME = "lexAccess2013";
    /** The size of the database that ownCopy.sh checks by its digest: here it catches a copy cut short. */
    static final long SIZE = 411_041_792L;
    /** The generator's own setting, read once in the life of the process. */
    private static final String SETTING = "XPLAIN_LEXICON";

    private final Path data;

    private Lexicon(Path data) {
        this.data = data;
    }

    /** @throws IllegalStateException with the reason, if the folder does not hold a whole lexicon that is read-only */
    public static Lexicon in(Path folder) {
        return in(folder, SIZE);
    }

    static Lexicon in(Path folder, long size) {
        Path data = folder.resolve(NAME + ".data").toAbsolutePath();
        try {
            for (String kind : List.of(".data", ".script", ".properties")) {
                if (!Files.isReadable(folder.resolve(NAME + kind))) throw new IllegalStateException("no lexicon in " + folder + ": " + NAME + kind + " is missing");
            }
            if (Files.size(data) != size) throw new IllegalStateException("the lexicon in " + folder + " is not whole: " + Files.size(data) + " bytes, not " + size);
            if (!Files.readString(folder.resolve(NAME + ".script"), StandardCharsets.ISO_8859_1).contains("LEX_RECORD")) {
                throw new IllegalStateException("the database in " + folder + " is not a lexicon: it has no table LEX_RECORD");
            }
            if (Files.readAllLines(folder.resolve(NAME + ".properties"), StandardCharsets.ISO_8859_1).stream().noneMatch(line -> line.strip().equals("readonly=true"))) {
                throw new IllegalStateException("the lexicon in " + folder + " is not read-only: it may be another program's; make a copy with ownCopy.sh");
            }
        } catch (IOException e) {
            throw new IllegalStateException("the lexicon in " + folder + " cannot be read: " + e.getMessage(), e);
        }
        return new Lexicon(data);
    }

    /** Names this copy to the generator, which takes the name at its first use and keeps it. */
    void use() {
        String before = System.getProperty(SETTING);
        if (before != null && !before.equals(data.toString())) throw new IllegalStateException("another lexicon is in use in this process: " + before);
        System.setProperty(SETTING, data.toString());
    }
}
