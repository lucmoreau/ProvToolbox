package org.openprovenance.prov.service.core;

import org.junit.Test;
import org.openprovenance.prov.service.core.dispatch.EnactCsvRecords;

import java.util.List;

import static org.junit.Assert.assertEquals;

/** T26: the records of a composite in csv, of a library generated now, and of an earlier one. */
public class CompositeCsvLinesTest {
    private static List<String> lines(String csv) {
        return List.of(EnactCsvRecords.csvLines(csv));
    }

    @Test
    public void lines() {
        assertEquals(List.of("c,2", "e,1", "e,2"), lines("c,2\ne,1\ne,2"));
        assertEquals(List.of("c,2", "e,1", "e,2"), lines("c,2\\ne,1\\ne,2"));
        assertEquals(List.of("c,1", "e,\"a \"\"b\"\"\nc\""), lines("c,1\ne,\"a \"\"b\"\"\nc\""));
        assertEquals(List.of("c,1", "e,C:\\new"), lines("c,1\ne,C:\\new"));
        assertEquals(List.of("c,0"), lines("c,0"));
    }
}
