package org.openprovenance.prov.service.core;

import org.junit.Test;

import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

/** Two different records have two different CSV lines, and so two different digests (T60). */
public class RecordCsvTest {

    /** As a generated converter: the values as they are, nothing for a missing one; the column "secret" is never written. */
    static String converter(Object[] r) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.length; i++) {
            if (i > 0) sb.append(",");
            if (r[i] != null && i != 4) sb.append(r[i]);
        }
        return sb.toString();
    }

    static final Map<String, Function<Object[], String>> converters = Map.of("t", RecordCsvTest::converter);

    static String line(Object... values) {
        return RecordCsv.line(converters, values);
    }

    @Test
    public void twoRecordsThatSharedALineNoLongerDo() {
        Object[] one = {"t", "x", 7, "y,7,z", null}, other = {"t", "x,7,y", 7, "z", null};
        assertEquals("the converter alone writes the same line", converter(one), converter(other));
        assertEquals("t,x,7,\"y,7,z\",", line(one));
        assertEquals("t,\"x,7,y\",7,z,", line(other));
        assertNotEquals(line(one), line(other));
    }

    @Test
    public void aRecordWithoutSpecialTextKeepsItsLine() {
        Object[] record = {"t", "co2.png", 7, null, null};
        assertEquals(converter(record), line(record));
        assertEquals("a missing text and an empty one are the same in the store", line(record), line("t", "co2.png", 7, "", null));
    }

    @Test
    public void quotesAndLineBreaksAreEscaped() {
        assertEquals("t,\"say \"\"hi\"\"\",1,\"a\nb\",", line("t", "say \"hi\"", 1, "a\nb", null));
        assertEquals("a dollar and a backslash are ordinary characters", "t,\"$1,\\\",1,,", line("t", "$1,\\", 1, null, null));
    }

    @Test
    public void aTextLikeAPlaceholderIsNotTakenForOne() {
        assertEquals("t,\uE0003\uE000,1,\"a,b\",", line("t", "\uE0003\uE000", 1, "a,b", null));
    }

    @Test
    public void aValueKeptOutOfTheLineStaysOut() {
        assertEquals("t,a,1,b,", line("t", "a", 1, "b", "secret, with a comma"));
    }

    @Test
    public void anUnknownTemplateHasNoLine() {
        assertNull(line("unknown", "a"));
    }

    @Test
    public void theRecordIsNotChanged() {
        Object[] record = {"t", "a,b", 1, null, null};
        line(record);
        assertEquals("a,b", record[1]);
    }
}
