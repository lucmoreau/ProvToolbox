package org.openprovenance.prov.template.compiler.test;

import org.openprovenance.prov.template.compiler.CompilerSQL;

import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The block dropping a privacy column's earlier constraints matches the names as PostgreSQL holds them: unquoted, so in
 * lower case. Before, a camelCase column's earlier constraints were never matched, and stayed.
 */
public class CompilerSQLConstraintNamesTest {

    /** The regular expression the block hands PostgreSQL, read back from the generated SQL. */
    private static Pattern matchIn(String sql) {
        int at = sql.indexOf("conname ~ '") + "conname ~ '".length();
        return Pattern.compile(sql.substring(at, sql.indexOf('\'', at)));
    }

    @Test
    public void aCamelCaseColumnFindsItsEarlierConstraints() {
        String base = CompilerSQL.constraintBase("order_placing", "buyerId");
        String name = base + "p3f90961048dc";
        String sql = CompilerSQL.dropEarlierConstraints("order_placing", base, name);

        Pattern p = matchIn(sql);
        assertTrue(sql, p.matcher("order_placing_buyerid_p219d773b991b").matches());   // the earlier one, as stored
        assertTrue(sql, sql.contains("conname <> 'order_placing_buyerid_p3f90961048dc'"));   // the current one, as stored, kept
        assertFalse(sql, p.matcher("order_placing_buyeridx_p219d773b991b").matches());   // another column's
        assertFalse(sql, sql.contains("buyerId"));
    }

    @Test
    public void aLowerCaseColumnIsUnchanged() {
        String base = CompilerSQL.constraintBase("approval", "approver_ref");
        String sql = CompilerSQL.dropEarlierConstraints("approval", base, base + "pabcdefabcdef");
        assertTrue(sql, matchIn(sql).matcher("approval_approver_ref_t0123456789ab").matches());
        assertTrue(sql, sql.contains("conname <> 'approval_approver_ref_pabcdefabcdef'"));
    }

    @Test
    public void aLongNameShortenedByItsHashIsMatchedInLowerCase() {
        String table = "a_template_with_a_rather_long_table_name_indeed";
        String base = CompilerSQL.constraintBase(table, "someCamelCaseColumn");
        String sql = CompilerSQL.dropEarlierConstraints(table, base, base + "p000000000000");
        assertTrue(sql, matchIn(sql).matcher(base.toLowerCase() + "t111111111111").matches());
        assertTrue(base.length() + 13 <= 63);
    }
}
