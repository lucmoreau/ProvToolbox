package org.openprovenance.prov.template.compiler.test;

import junit.framework.TestCase;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.configuration.Locations;
import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.sql.CompilerSqlComposer;
import org.openprovenance.prov.template.descriptors.DescriptorUtils;
import org.openprovenance.prov.template.descriptors.TemplateBindingsSchema;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RS1: the function that inserts the elements of a composite inserts them, and answers, in the order of the elements.
 * A client reads the answer by position; without an order, an element was answered with the ids of another whenever the
 * join with the shared ids produced the rows in another order.
 *
 * <p>This test reads the SQL as text. That the order holds on PostgreSQL is tested where a database is at hand, by the
 * tests of the Rust store (docs/design/RUST-PROVENANCE-STORE-BOARD.md, RS1 and RS5).
 */
public class CompositeElementOrderTest extends TestCase {

    private final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();
    private final ObjectMapper om = new DescriptorUtils().setupDeserializer(JsonMapper.builderWithJackson2Defaults()).build();

    private static final String SCHEMA =
            "{\n" +
            "  \"var\": {\n" +
            "    \"file\":     [{\"@id\":\"file:*\",\"@type\":\"xsd:int\",\"@input\":\"false\",\"@output\":\"true\",\"@sql.table\":\"file\"}],\n" +
            "    \"making\":   [{\"@id\":\"act:*\",\"@type\":\"xsd:int\",\"@input\":\"false\",\"@output\":\"true\",\"@sql.table\":\"activity\"}],\n" +
            "    \"name\":     [[{\"@value\":\"*\",\"@type\":\"xsd:string\",\"@input\":\"compulsory\"}]]\n" +
            "  },\n" +
            "  \"template\": \"org.example.Making\"\n" +
            "}\n";

    private String generate(List<String> shared) throws Exception {
        TemplateBindingsSchema schema = om.readValue(SCHEMA, TemplateBindingsSchema.class);
        Map<String, String> shortNames = new HashMap<>();
        shortNames.put("org.example.Making", "making");
        shortNames.put("org.example.MakingComposite", "making_composite");
        Locations locations = new Locations(new TemplatesProjectConfiguration(), new HashMap<>(), shortNames, List.of(), "src", "src");
        Map<String, String> arrayFunctions = new LinkedHashMap<>();
        new CompilerSqlComposer(pf, "ID", new LinkedHashMap<>(), arrayFunctions)
                .generateSQLInsertArrayFunction("org.example.MakingComposite", "org.example.Making", locations, schema, shared);
        assertEquals(1, arrayFunctions.size());
        return arrayFunctions.values().iterator().next().replaceAll("\\s+", " ");
    }

    public void testElementsAreNumberedInsertedAndAnsweredInOrder() throws Exception {
        String sql = generate(List.of("file", "making"));
        assertTrue("each element is given its position in the array\n" + sql,
                sql.contains("unnest (_records) AS _r, generate_subscripts (_records, 1) AS _ord"));
        int inserted = sql.indexOf("ORDER BY _ord) inserted_rows");
        assertTrue("the rows are ordered before they are inserted\n" + sql, inserted > 0);
        assertTrue("the answer is ordered\n" + sql, sql.indexOf("ORDER BY _ord", inserted + 1) > inserted);
        assertTrue("the insert is of the ordered rows\n" + sql, sql.indexOf("insert_making_composite(") < inserted);
    }

    public void testAComponentWithoutSharedIdsIsOrderedToo() throws Exception {
        String sql = generate(List.of());
        assertTrue(sql, sql.contains("ORDER BY _ord) inserted_rows ORDER BY _ord"));
        assertFalse("nothing to join\n" + sql, sql.contains("JOIN"));
    }
}
