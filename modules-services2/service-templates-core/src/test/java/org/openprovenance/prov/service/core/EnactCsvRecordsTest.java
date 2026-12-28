package org.openprovenance.prov.service.core;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.junit.Test;
import org.openprovenance.prov.service.core.dispatch.EnactCsvRecords;
import org.openprovenance.prov.service.core.dispatch.EnactorException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** T65, T60: a submission in csv, whose templates are a and b, and c, a composite of a. */
public class EnactCsvRecordsTest {
    private final List<String> stored = new ArrayList<>();

    private Function<Object[], String> simple(String template) {
        return args -> {
            stored.add(template + Arrays.toString(args));
            return template;
        };
    }

    private List<String> submit(String csv) throws Exception {
        Function<List<Object[]>, String> composite = records -> {
            stored.add("c" + records.size());
            return "c";
        };
        return new EnactCsvRecords<String>().process(CSVParser.parse(csv, CSVFormat.DEFAULT).getRecords(),
                Map.of("a", simple("a"), "b", simple("b")), Map.of("c", composite));
    }

    @Test
    public void eachRecordGoesToItsOwnTemplate() throws Exception {
        assertEquals(List.of("a", "b", "a"), submit("a,1\nb,2\na,3\n"));
        assertEquals(List.of("a[a, 1]", "b[b, 2]", "a[a, 3]"), stored);
    }

    @Test
    public void aCompositeTakesItsElementsOnly() throws Exception {
        assertEquals(List.of("b", "c", "a", "c", "b"), submit("b,0\nc,,2,a\na,1\na,2\na,3\nc,,1,a\na,4\nb,5\n"));
        assertEquals(List.of("b[b, 0]", "c3", "a[a, 3]", "c2", "b[b, 5]"), stored);
    }

    @Test
    public void withoutACountTheElementsAreThoseThatFollow() throws Exception {
        assertEquals(List.of("c", "b"), submit("c,,,a\na,1\na,2\nb,3\n"));
        assertEquals(List.of("c3", "b[b, 3]"), stored);
    }

    @Test
    public void nothingIsStoredWhenARecordIsRefused() {
        assertThrows(EnactorException.class, () -> submit("a,1\nx,2\n"));
        assertThrows(EnactorException.class, () -> submit("a,1\nc,,3,a\na,1\na,2\n"));
        assertThrows(EnactorException.class, () -> submit("a,1\nc,,two,a\na,1\na,2\n"));
        assertTrue(stored.toString(), stored.isEmpty());
    }

    @Test
    public void theTextIsTheOneSent() throws Exception {
        submit("a,\"\"\"x,y\"\"\",\"say \"\"hi\"\"\",\n");
        assertEquals(List.of("a[a, \"x,y\", say \"hi\", null]"), stored);
    }
}
