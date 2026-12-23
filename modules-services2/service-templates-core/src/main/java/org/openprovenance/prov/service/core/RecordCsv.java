package org.openprovenance.prov.service.core;

import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.openprovenance.apache.commons.lang.StringEscapeUtils;

/**
 * The CSV line of a record, from which its digest is computed: two different records never have the same line (T60).
 *
 * <p>A catalogue's own converter escapes a text only when its variable is marked {@code @escape}. Here every text that
 * needs quotes has them, whatever the catalogue, and whichever version of the compiler made it. The line of any other
 * record is the converter's own, to the letter, so the digest of such a record is what it always was. An empty text is
 * written as a missing one, because the store does not tell them apart: it keeps a missing text as an empty one.
 *
 * <p>The converter still decides which columns there are and in what order, and leaves out the values that a privacy
 * annotation keeps out of the line: a text that needs quotes is handed to it as a placeholder, which is replaced in the
 * line it writes.
 */
final class RecordCsv {
    /** A private-use character that marks a placeholder; a text that contains it is itself replaced by a placeholder. */
    private static final char MARK = '\uE000';
    private static final Pattern PLACEHOLDER = Pattern.compile(MARK + "(\\d+)" + MARK);

    private RecordCsv() {}

    /** The line of a record, whose first element is the name of its template; null if the catalogue has no converter for it. */
    static String line(Map<String, Function<Object[], String>> converters, Object[] record) {
        Function<Object[], String> converter = converters.get((String) record[0]);
        if (converter == null) return null;
        Object[] plain = record.clone();
        boolean any = false;
        for (int i = 1; i < plain.length; i++) {
            if (plain[i] instanceof String text && needsCare(text)) {
                plain[i] = "" + MARK + i + MARK;
                any = true;
            }
        }
        String line = converter.apply(plain);
        if (!any) return line;
        return PLACEHOLDER.matcher(line).replaceAll(m ->
                Matcher.quoteReplacement(StringEscapeUtils.escapeCsv((String) record[Integer.parseInt(m.group(1))])));
    }

    /** What is hashed for the record {@code id} whose line is {@code line}; a record without converter has no line. */
    static String hashed(int id, String line) {
        return id + "," + (line == null ? "no csv converter" : line);
    }

    /** What is hashed for the composite {@code id} of several records: a header, then the line of each on a line of its own. */
    static String hashed(int id, String templateFullyQualifiedName, java.util.List<String> lines) {
        StringBuilder sb = new StringBuilder();
        sb.append(id).append(",").append(templateFullyQualifiedName).append(",").append(lines.size());
        for (String line : lines) sb.append("\n").append(line);
        return sb.toString();
    }

    private static boolean needsCare(String text) {
        return text.indexOf(MARK) >= 0 || !text.equals(StringEscapeUtils.escapeCsv(text));
    }
}
