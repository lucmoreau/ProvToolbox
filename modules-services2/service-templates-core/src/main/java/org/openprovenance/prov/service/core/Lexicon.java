package org.openprovenance.prov.service.core;

import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * T57: the lexicon that the explanations need, {@code lexAccess2013}, is a HSQLDB database. The library that reads it
 * creates an empty database where there is none, and every explanation then fails: this class looks at the files of the
 * database, without opening it.
 */
class Lexicon {
    /** The system property that gives the location, as for the library that reads the lexicon. */
    static final String XPLAIN_LEXICON = "XPLAIN_LEXICON";
    private static final String DATA = ".data";
    /** A table of the lexicon. */
    private static final String TABLE = "LEX_RECORD";

    private Lexicon() {}

    private static class Holder {
        static final String PROBLEM = problem(location());
        static {
            if (PROBLEM != null) LogManager.getLogger(Lexicon.class).error("Explanations are not available: " + PROBLEM);
        }
    }

    /** Why the lexicon cannot be used, null if it can. It is looked at, and a problem logged, once: the library opens it once. */
    static String problem() {
        return Holder.PROBLEM;
    }

    /** The system property, else {@code lexicon.location} in {@code /lexicon.properties}; null if there is none. */
    static String location() {
        String location = System.getProperty(XPLAIN_LEXICON);
        if (location != null) return location;
        try (InputStream stream = Lexicon.class.getResourceAsStream("/lexicon.properties")) {
            Properties properties = new Properties();
            if (stream != null) properties.load(stream);
            return properties.getProperty("lexicon.location");
        } catch (IOException e) {
            return null;
        }
    }

    static String problem(String location) {
        String help = "; set the system property " + XPLAIN_LEXICON + " to the path of lexAccess2013.data";
        if (location == null || location.isBlank()) return "no lexicon is configured" + help;
        Path data = Path.of(location.endsWith(DATA) ? location : location + DATA);
        String file = data.toString();
        Path script = Path.of(file.substring(0, file.length() - DATA.length()) + ".script");
        if (!Files.isReadable(data) || !Files.isReadable(script)) {
            return "there is no lexicon at " + data + " (it needs " + data.getFileName() + " and " + script.getFileName() + ")" + help;
        }
        try (Stream<String> lines = Files.lines(script, StandardCharsets.ISO_8859_1)) {
            return lines.anyMatch(line -> line.contains(TABLE)) ? null : "the database at " + data + " is not a lexicon: it has no table " + TABLE + help;
        } catch (IOException | java.io.UncheckedIOException e) {
            return "the lexicon at " + data + " cannot be read (" + e.getMessage() + ")" + help;
        }
    }
}
