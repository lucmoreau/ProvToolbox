package org.openprovenance.prov.service.core;

import org.junit.Test;

import java.util.Map;
import java.util.function.BiConsumer;

import static org.junit.Assert.*;

/** T4: a record that leaves out a delegate or a responsible has no delegation. */
public class DelegationRowsTest {
    private static final String[] TABLES = {null, null, "agent", "agent", "activity"};
    private final RelationMapping mapping = new RelationMapping(null, null, null);

    private String insert(Map<String, int[]> relations, Object... record) {
        BiConsumer<StringBuilder, Object> query = mapping.createInsertForRelations("t", 152, record, "PROV_DELEGATION", relations, TABLES);
        if (query == null) return null;
        StringBuilder sb = new StringBuilder();
        query.accept(sb, null);
        return sb.toString();
    }

    @Test
    public void bothEndsNeeded() {
        Map<String, int[]> relation = Map.of("--0--", new int[]{2, 3, 4});
        assertTrue(insert(relation, "t", 152, 7, 8, 1517).contains("(7,'agent',8,'agent',1517,'activity','t',152,'--0--')"));
        assertTrue("the activity is optional", insert(relation, "t", 152, 7, 8, null).contains("(7,'agent',8,'agent',null,"));
        assertNull(insert(relation, "t", 152, null, 8, 1517));
        assertNull(insert(relation, "t", 152, 7, null, 1517));
        assertNull(insert(relation, "t", 152, "", "", 1517));
    }

    @Test
    public void theOthersAreKept() {
        String sql = insert(Map.of("--0--", new int[]{2, 3, 4}, "--1--", new int[]{3, 2, 4}, "--2--", new int[]{3, 3, 4}), "t", 152, null, 8, 1517);
        assertTrue(sql, sql.trim().endsWith("VALUES\n  (8,'agent',8,'agent',1517,'activity','t',152,'--2--');"));
    }

    /** An agent which is not a variable has no number in the store: as before. */
    @Test
    public void constantAgent() {
        assertTrue(insert(Map.of("--0--", new int[]{2, -1, 4}), "t", 152, 7, 8, 1517).contains("(7,'agent',null,null,1517,"));
    }
}
