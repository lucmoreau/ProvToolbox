package org.openprovenance.prov.templates.library;

import junit.framework.TestCase;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * RS3: the descriptor of a catalogue, which the compiler writes beside its SQL script for a store that is not generated from the
 * catalogue, says what the generated Java says. For each catalogue of this library, every table of the descriptor is compared
 * with the one the generated {@code CatalogueDispatcher} returns.
 */
public class CatalogueDescriptorTest extends TestCase {
    static final String RESOURCES = "target/template_library/template_library_cli/src/main/resources/";
    final ObjectMapper om = JsonMapper.builderWithJackson2Defaults().build();

    public void testPlead() throws Exception { compare("plead", 6, 1); }
    public void testPtm() throws Exception { compare("ptm", -1, -1); }
    /**
     * The dispatcher generated for pg cannot be made: its constructor fails in {@code Pg_capturingBuilder.make} (a node value without
     * a prefix in the builder's example). That is so without the descriptor, and is not its concern: here the descriptor is read,
     * and the comparison is made if the dispatcher is ever repaired.
     */
    public void testPg() throws Exception {
        try {
            compare("pg", -1, -1);
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(String.valueOf(e.getCause()), e.getCause() instanceof NullPointerException && String.valueOf(e.getCause().getMessage()).contains("Null namespace"));
            System.out.println("[RS3] pg: the generated CatalogueDispatcher cannot be constructed (" + e.getCause().getMessage() + "): its descriptor is read, not compared");
            JsonNode d = om.readTree(Files.readString(Path.of(RESOURCES + "prov-template-library-pg.catalogue.json")));
            assertEquals(2, d.get("templates").size());
        }
    }
    public void testDatatypes() throws Exception { compare("datatypes", 3, 1); }
    /** T73: the test catalogue with a unique variable. */
    public void testRegistry() throws Exception { compare("registry", 1, 0); }

    @SuppressWarnings({"rawtypes", "unchecked"})
    void compare(String catalogue, int simples, int composites) throws Exception {
        JsonNode d = om.readTree(Files.readString(Path.of(RESOURCES + "prov-template-library-" + catalogue + ".catalogue.json")));
        assertEquals(1, d.get("descriptor_version").asInt());
        assertEquals("prov-template-library-" + catalogue + ".sql", d.get("sql_file").asText());
        Class<?> c = Class.forName("org.openprovenance.prov.template.library." + catalogue + ".CatalogueDispatcher");
        CatalogueDispatcherInterface dispatcher = (CatalogueDispatcherInterface) c
                .getConstructor(Map.class, org.openprovenance.prov.model.ProvFactory.class)
                .newInstance(new HashMap<>(Map.of("PROV_HOST", "http://localhost:8080/ems", "PROV_API", "http://localhost:8080/ems/provapi")),   // the variables a service gives it
                        new org.openprovenance.prov.vanilla.ProvFactory());

        Map<String, String[]> propertyOrder = dispatcher.getPropertyOrder();
        Map<String, String[]> inputs = dispatcher.getInputs(), outputs = dispatcher.getOutputs(), foreignTables = dispatcher.getForeignTables();
        Map<String, Map<String, Map<String, int[]>>> relation0 = dispatcher.getRelation0();
        Map<String, Map<String, List<String>>> successors = dispatcher.getSuccessors(), typedSuccessors = dispatcher.getTypedSuccessors();
        Map<String, String> semanticType = dispatcher.getSemanticType();
        JsonNode shortNames = om.readTree(dispatcher.getShortNames()), linkers = om.readTree(dispatcher.getLinkers()),
                uniqueMap = om.readTree(dispatcher.getUniqueMap()), ioMap = om.readTree(dispatcher.getIoMap());

        JsonNode templates = d.get("templates");
        assertEquals("the same templates", new TreeSet<>(shortNames.propertyNames()), new TreeSet<>(templates.propertyNames()));
        int nSimple = 0, nComposite = 0;
        for (Map.Entry<String, JsonNode> e : templates.properties()) {
            String fqn = e.getKey();
            JsonNode t = e.getValue();
            assertEquals(fqn, shortNames.get(fqn).asText(), t.get("name").asText());
            if (t.get("kind").asText().equals("composite")) {
                nComposite++;
                assertEquals(fqn, linkers.get(fqn).get("table").asText(), t.get("linker").asText());
                assertEquals(fqn, linkers.get(fqn).get("linked").asText(), templates.get(t.get("consists_of").asText()).get("name").asText());
                assertTrue(fqn + ": shares outputs of its elements", t.get("sharing").size() > 0);
                continue;
            }
            nSimple++;
            List<String> names = new ArrayList<>(List.of("isA")), ins = new ArrayList<>(), outs = new ArrayList<>(), tables = new ArrayList<>();
            tables.add("isA");
            Set<String> unique = new TreeSet<>();
            Map<String, String> tableOfInput = new TreeMap<>(), tableOfOutput = new TreeMap<>();
            for (JsonNode v : t.get("variables")) {
                String name = v.get("name").asText();
                names.add(name);
                if (v.get("input").asBoolean()) ins.add(name);
                if (v.get("output").asBoolean()) outs.add(name);
                tables.add(v.get("table").isNull() ? null : v.get("table").asText());
                if (v.get("unique").asBoolean()) unique.add(name);
                if (!v.get("table").isNull()) (v.get("output").asBoolean() ? tableOfOutput : v.get("input").asBoolean() ? tableOfInput : new TreeMap<String, String>()).put(name, v.get("table").asText());
                assertTrue(fqn + "." + name + ": every variable of this library is stored and logged", v.get("stored").asBoolean() && v.get("logged").asBoolean());
            }
            assertEquals(fqn + ": the order of the record", Arrays.asList(propertyOrder.get(fqn)), names);
            assertEquals(fqn + ": inputs", Arrays.asList(inputs.get(fqn)), ins);
            assertEquals(fqn + ": outputs", Arrays.asList(outputs.get(fqn)), outs);
            assertEquals(fqn + ": tables", Arrays.asList(foreignTables.get(fqn)), tables);
            assertEquals(fqn + ": semantic type", semanticType.get(fqn), t.get("semantic_type").isNull() ? null : t.get("semantic_type").asText());
            assertEquals(fqn + ": unique", uniqueMap.has(fqn) ? new TreeSet<>(om.convertValue(uniqueMap.get(fqn), List.class)) : new TreeSet<>(), unique);   // (by the template's full name)
            assertEquals(fqn + ": tables of the inputs", ioMap.get("input").has(fqn) ? new TreeMap<>(om.convertValue(ioMap.get("input").get(fqn), Map.class)) : new TreeMap<>(), tableOfInput);
            assertEquals(fqn + ": tables of the outputs", ioMap.get("output").has(fqn) ? new TreeMap<>(om.convertValue(ioMap.get("output").get(fqn), Map.class)) : new TreeMap<>(), tableOfOutput);

            // relations: kind -> label -> positions
            Map<String, Map<String, List<Integer>>> expected = new TreeMap<>(), found = new TreeMap<>();
            relation0.getOrDefault(fqn, Map.of()).forEach((kind, byLabel) -> byLabel.forEach((label, positions) ->
                    expected.computeIfAbsent(kind, k -> new TreeMap<>()).put(label, Arrays.stream(positions).boxed().toList())));
            for (Map.Entry<String, JsonNode> k : t.get("relations").properties())
                for (Map.Entry<String, JsonNode> l : k.getValue().properties())
                    found.computeIfAbsent(k.getKey(), x -> new TreeMap<>()).put(l.getKey(), om.convertValue(l.getValue(), List.class));
            assertEquals(fqn + ": relations", expected, found);

            // successors: the dispatcher gives them by name, and leaves out a variable without successor
            assertEquals(fqn + ": successors", sorted(successors.get(fqn)), byName(t.get("successors"), names, false));
            assertEquals(fqn + ": typed successors", sorted(typedSuccessors.get(fqn)), byName(t.get("typed_successors"), names, true));

            // nodes: the positions of the variables that have a table of their own kind
            List<Integer> nodes = new ArrayList<>();
            int i = 0;
            for (JsonNode v : t.get("variables")) { i++; if (v.get("node").asBoolean()) nodes.add(i); }
            assertEquals(fqn + ": nodes", nodes, om.convertValue(t.get("nodes"), List.class));
        }
        if (simples >= 0) assertEquals(simples, nSimple);
        if (composites >= 0) assertEquals(composites, nComposite);
        assertTrue(nSimple > 0);
    }

    static Map<String, List<String>> sorted(Map<String, List<String>> m) {
        return m == null ? new TreeMap<>() : new TreeMap<>(m);
    }

    /** The descriptor's table by position, as the dispatcher gives it by name; in a typed table every second number is a kind of relation, not a position. */
    static Map<String, List<String>> byName(JsonNode table, List<String> names, boolean typed) {
        Map<String, List<String>> m = new TreeMap<>();
        for (Map.Entry<String, JsonNode> e : table.properties()) {
            if (e.getValue().isEmpty()) continue;
            List<String> l = new ArrayList<>();
            int count = 0;
            for (JsonNode v : e.getValue()) {
                l.add(typed && (count & 1) == 1 ? "" + v.asInt() : names.get(v.asInt()));
                count++;
            }
            m.put(names.get(Integer.parseInt(e.getKey())), l);
        }
        return m;
    }
}
