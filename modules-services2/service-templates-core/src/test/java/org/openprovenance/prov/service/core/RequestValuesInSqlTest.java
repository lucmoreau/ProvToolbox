package org.openprovenance.prov.service.core;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** T64: what a request gives stays a name, or a value, in the queries. */
public class RequestValuesInSqlTest {

    @Test
    public void relationNames() {
        for (String name : List.of("file", "plead_transforming", "_a1")) assertEquals(name, TemplateQuery.relationName(name));
        for (String other : new String[]{null, "", " ", "file(2) as x --", "file;", "a.b", "1a", "a'b", "a\nb", "file\n"}) {
            assertThrows("accepted: " + other, IllegalArgumentException.class, () -> TemplateQuery.relationName(other));
        }
    }

    @Test
    public void texts() {
        assertEquals("'2026-12-22'", TemplateQuery.sqlText("2026-12-22"));
        assertEquals("'x'' or ''1''=''1'", TemplateQuery.sqlText("x' or '1'='1"));
    }

    @Test
    public void userNames() {
        StringBuilder and = new StringBuilder(), where = new StringBuilder();
        RecordAccess.NONE.and("o'brien", and);
        RecordAccess.NONE.where("o'brien", where);
        assertEquals("\n AND (record_index.principal='o''brien' OR access_control.record IS NOT NULL)", and.toString());
        assertEquals("\n WHERE (record_index.principal='o''brien' OR access_control.record IS NOT NULL)", where.toString());
    }
}
