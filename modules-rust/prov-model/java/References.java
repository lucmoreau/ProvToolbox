import org.openprovenance.prov.model.ProvFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.util.Random;
import java.util.TimeZone;

/**
 * Writes what Java makes of numbers and times, for the tests of the Rust crate prov-model.
 * Arguments: the directory, how many lines in each file, the seed.
 */
public class References {
    static final String[] ZONES = {"UTC", "Europe/London", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe", "Europe/Dublin"};
    static final String[] FORMS = {
            "2026-07-01T10:00:00Z", "2026-07-01T10:00:00.123456Z", "2026-07-01T10:00:00.9999999+02:00", "2026-07-01T10:00:00", "2026-07-01", "2026-07-01 10:00:00",
            "2026-07-01T10:00Z", "2026-07-01T24:00:00Z", "2026-07-01T24:00:01Z", "2026-07-01T24:00:00.5Z", "2026-07-01T25:00:00Z", "2026-07-01T10:60:00Z", "2026-07-01T10:00:60Z", "2026-07-01T10:00:61Z",
            "1500-02-29T00:00:00Z", "12026-01-01T00:00:00Z", "1582-10-14T00:00:00Z", "1582-10-15T00:00:00Z", "1000-06-15T12:00:00Z",
            "10:00:00", "10:00:00Z", "24:00:00", "10:00", "2026", "2026Z", "2026+01:00", "2026-07", "2026-07Z", "2026-07-05:00", "2026-07-01+14:00", "2026-07-01+14:01", "2026-07-01-05:30", "--07-01", "--02-29", "--02-30", "--07", "--07Z", "--07+01:00", "---15", "---15Z", "---32",
            "2026-10-25T01:30:00Z", "2026-02-30T00:00:00Z", "2024-02-29", "2026-02-29", "2026-13-01", "2026-00-01", "2026-01-00", " 2026-07-01T10:00:00Z ", "\t2026-07-01\n".trim(), "", "T", "x", "26", "0026", "202607", "2026-7-1",
            "2026-07-01T10:00:00z", "2026-07-01T10:00:00.Z", "2026-07-01T10:00:00.5", "2026-07-01T10:00:00+0100", "2026-07-01T10:00:00+01", "2026-07-01T10:00:00Zx", "2026-07-01T1:00:00Z", "+2026-07-01", "2026-07-01T10:00:00-14:00", "2026-07-01T10:00:00+99:00", "0000-01-01", "２０２６"};
    static final String[] OLD_FORMS = {"1899-12-31T23:59:59Z", "1899-12-31T23:59:59", "1900-01-01T00:00:00", "1900-01-01T00:00:00Z", "0001-01-01T00:00:00Z", "-0044-03-15T00:00:00Z", "-0001-12-31T00:00:00Z", "0004-02-29T00:00:00Z", "-0004-02-29T00:00:00Z", "-0005-02-28T00:00:00Z", "0999-12-31T23:59:59.999Z"};

    public static void main(String[] args) throws IOException {
        final Path directory = Path.of(args[0]);
        final int lines = Integer.parseInt(args[1]);
        final Random random = new Random(Long.parseLong(args[2]));
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("numbers.txt"), numbers(random, lines));
        Files.writeString(directory.resolve("names.txt"), names(random, lines / 4));
        for (String zone : ZONES) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            Files.writeString(directory.resolve("times-" + zone.replace('/', '-') + ".txt"), times(random, lines / 2));
        }
    }

    /** A local name, and what Java escapes it to; the characters are those that it treats apart, and a few others */
    static String names(Random random, int lines) {
        final String[] parts = {"a", "Z", "9", "-", "_", ".", "=", "'", "(", ")", ",", ":", ";", "[", "]", "<", ">", "\\", "/", "%", "\"", " ", "é", "日", "\uD83D\uDE00", "\u0001", "\u007F", "\uFFFD"};
        final StringBuilder result = new StringBuilder("-\t").append(escape("-")).append("\n.\t").append(escape(".")).append("\n\t").append(escape("")).append('\n');
        for (int i = 0; i < lines; i++) {
            final StringBuilder name = new StringBuilder();
            for (int n = 1 + random.nextInt(6); n > 0; n--) name.append(parts[random.nextInt(parts.length)]);
            result.append(name).append('\t').append(escape(name.toString())).append('\n');
        }
        return result.toString();
    }

    static String escape(String local) {
        return new org.openprovenance.prov.model.QualifiedNameUtils().escapeProvLocalName(local);
    }

    /** The bits of a double, its text, the bits of the float nearest to it, its text */
    static String numbers(Random random, int lines) {
        final StringBuilder result = new StringBuilder();
        final double[] chosen = {0.0, -0.0, 1.0, 0.1, 100.0, 1e-3, 9.999e-4, 1e7, 9999999.0, 9999999.999999998, 1e10, 123456789.125, 2e-3, 2.0E-3, 1e21, 1e22, 1e23, 2e23, 9.0E15, 5e-324, 4.9e-324, 9.9e-324, 1.4e-45,
                Double.MAX_VALUE, Double.MIN_NORMAL, Float.MAX_VALUE, Float.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.0 / 3, 2.2250738585072014E-308, 8.41E21, 2.0E-44};
        for (int i = 0; i < lines; i++) {
            final double d;
            if (i < chosen.length) d = chosen[i];
            else switch (i % 4) {
                case 0: d = Double.longBitsToDouble(random.nextLong()); break;
                case 1: d = random.nextInt(2000000) / 1000.0; break;
                case 2: d = Math.pow(10, random.nextInt(40) - 20) * random.nextInt(100); break;
                default: d = Float.intBitsToFloat(random.nextInt());
            }
            result.append(Double.doubleToLongBits(d)).append('\t').append(d).append('\t').append(Float.floatToIntBits((float) d)).append('\t').append((float) d).append('\n');
        }
        return result.toString();
    }

    /** A text, and the time that Java writes for it in the default zone, or ! if Java refuses it */
    static String times(Random random, int lines) {
        final StringBuilder result = new StringBuilder();
        for (String text : FORMS) line(result, text);
        for (String text : OLD_FORMS) line(result, text);
        final long from = Instant.parse("0001-01-01T00:00:00Z").getEpochSecond();
        final long to = Instant.parse("2500-01-01T00:00:00Z").getEpochSecond();
        final ZoneId zone = ZoneId.systemDefault();
        for (int i = 0; i < lines; i++) {
            long instant = from + (long) (random.nextDouble() * (to - from));
            if (i % 2 == 0) { // near a change of the clocks, where there is one
                final ZoneOffsetTransition change = zone.getRules().nextTransition(Instant.ofEpochSecond(instant));
                if (change != null) instant = change.toEpochSecond() + random.nextInt(14400) - 7200;
            }
            if (i % 3 == 0) line(result, Instant.ofEpochSecond(instant, random.nextInt(1000000000)).toString());
            else { // without a zone: also times that name two instants, or none
                final LocalDateTime local = LocalDateTime.ofInstant(Instant.ofEpochSecond(instant), zone).plusMinutes(i % 3 == 1 ? 0 : random.nextInt(120) - 60);
                line(result, String.format("%04d-%02d-%02dT%02d:%02d:%02d", local.getYear(), local.getMonthValue(), local.getDayOfMonth(), local.getHour(), local.getMinute(), local.getSecond()));
            }
        }
        return result.toString();
    }

    static final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();

    static void line(StringBuilder result, String text) {
        String time;
        try {
            time = pf.newISOTime(text).toString();
        } catch (RuntimeException e) {
            time = "!";
        }
        result.append(text).append('\t').append(time).append('\n');
    }
}
