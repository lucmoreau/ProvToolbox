package org.openprovenance.prov.template.compiler.test;

import org.openprovenance.prov.template.compiler.ConfigProcessor;
import org.openprovenance.prov.template.descriptors.InJsonException;
import org.openprovenance.prov.template.descriptors.InJsonSplitter;
import org.openprovenance.prov.template.descriptors.TemplateBindingsSchema;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.MessageBodyReader;
import jakarta.ws.rs.ext.MessageBodyWriter;
import org.jboss.resteasy.mock.MockDispatcherFactory;
import org.jboss.resteasy.mock.MockHttpRequest;
import org.jboss.resteasy.mock.MockHttpResponse;
import org.jboss.resteasy.spi.Dispatcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import static org.openprovenance.prov.template.compiler.test.T36SubtypeTest.*;

/**
 * T49 (design §15, part G): decimals, dates, records and lists of records as in-JSON values. The fixture is T36's with a
 * record {@code Line} (a text and two decimals) in the catalogue's {@code records}, and three values of the request in the
 * carrier {@code extra}: {@code lines} (a list of {@code Line}), {@code total} (a decimal) and {@code due} (a date).
 */
public class T49StructuredValuesTest extends T36Fixture {

    static final String PACKAGE_DIR = "org/example/t36/approval/client/integrator/";
    static final String INTEGRATOR = "org.example.t36.approval.client.integrator.";
    static final String RECORDS_PACKAGE = "org.example.t49.records";

    /** Extra variables of the bindings, by name, as JSON. */
    final Map<String, String> more = new LinkedHashMap<>();
    /** The catalogue's records section, as JSON; null for none. */
    String records = "[{\"name\":\"Line\",\"package\":\"" + RECORDS_PACKAGE + "\",\"documentation\":\"A line of an order\",\"fields\":{"
            + "\"product\":{\"@type\":\"xsd:string\",\"@documentation\":\"The product's reference\",\"@input\":\"compulsory\"},"
            + "\"quantity\":{\"@type\":\"xsd:decimal\",\"@documentation\":\"How many\",\"@input\":\"compulsory\"},"
            + "\"unitPrice\":{\"@type\":\"xsd:decimal\",\"@documentation\":\"The price of one\",\"@input\":\"optional\"}}}]";

    @Override
    protected void setUp() {
        more.put("extra", "[[{\"@type\":\"xsd:string\",\"@documentation\":\"The order's carrier\",\"@input\":\"optional\"}]]");
        more.put("lines", "[[{\"@type\":\"json\",\"@record\":\"Line\",\"@list\":true,\"@documentation\":\"The lines\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        more.put("total", "[[{\"@type\":\"xsd:decimal\",\"@documentation\":\"The total\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        more.put("due", "[[{\"@type\":\"xsd:date\",\"@documentation\":\"When it is due\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
    }

    @Override
    ObjectNode bindings() throws Exception {
        ObjectNode b = super.bindings();
        ObjectNode vars = (ObjectNode) b.get("var");
        for (Map.Entry<String, String> e : more.entrySet()) vars.set(e.getKey(), om.readTree(e.getValue()));
        return b;
    }

    String order() {
        return subtype("order", "{\"approver_name\":\"Admin\"}", "{\"lines\":\"required\",\"total\":\"optional\",\"due\":\"optional\"}");
    }

    Map<String, String> generateOrder(String id) throws Exception {
        return generate(id, false, List.of(), List.of(order()), c -> {
            try {
                if (records != null) c.set("records", om.readTree(records));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    // ---- the classes ------------------------------------------------------------------------------------------------------

    public void testTheRecordAndTheTypedFieldsAreGenerated() throws Exception {
        generateOrder("t49gen");
        Path java = Path.of(OUT + "t49gen/libs/t36/t36_cli/src/main/java");
        String line = Files.readString(java.resolve(RECORDS_PACKAGE.replace('.', '/') + "/Line.java"));
        for (String s : List.of("public String product;", "public BigDecimal quantity;", "public BigDecimal unitPrice;",
                "public Map<String, Object> toJson()", "public static Line fromJson(", "public static List<Object> toJsonList(List<Line>", "public static List<Line> fromJsonList(List<Object>")) {
            assertTrue(s + " in " + line, line.contains(s));
        }
        String typed = Files.readString(java.resolve(PACKAGE_DIR + "OrderInputs.java"));
        for (String s : List.of("public List<Line> lines;", "public BigDecimal total;", "public LocalDate due;")) {
            assertTrue(s + " in " + typed, typed.contains(s));
        }
        String request = Files.readString(java.resolve(PACKAGE_DIR + "OrderRequest.java"));
        for (String s : List.of("public List<Line> lines;", "public BigDecimal total;", "public LocalDate due;")) {
            assertTrue(s + " in " + request, request.contains(s));
        }
    }

    // ---- §15.5: compiled and run ----------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    public void testARequestGoesThroughTheTypedBeanAndBack() throws Exception {
        generateOrder("t49run");
        ClassLoader l = compileSources("t49run", List.of(RECORDS_PACKAGE.replace('.', '/') + "/Line.java",
                PACKAGE_DIR + "OrderInputs.java", PACKAGE_DIR + "OrderRequest.java"));
        if (l == null) return;
        Class<?> request = l.loadClass(INTEGRATOR + "OrderRequest");
        Class<?> typed = l.loadClass(INTEGRATOR + "OrderInputs");
        Class<?> lineClass = l.loadClass(RECORDS_PACKAGE + ".Line");

        // a request read from JSON, as an application's reader would (public fields, BigDecimal, LocalDate)
        Object asked = om.readValue("{\"lines\":[{\"product\":\"P1\",\"quantity\":2,\"unitPrice\":\"12.50\"},{\"product\":\"P2\",\"quantity\":\"0.5\"}],"
                + "\"total\":\"25.00\",\"due\":\"2026-12-08\"}", request);
        assertEquals(new BigDecimal("25.00"), get(asked, "total"));
        assertEquals(LocalDate.of(2026, 12, 8), get(asked, "due"));
        List<Object> lines = (List<Object>) get(asked, "lines");
        assertEquals(2, lines.size());
        assertSame(lineClass, lines.get(0).getClass());

        // into the typed bean, then the general bean: the carrier's text
        Object t = typed.getDeclaredConstructor().newInstance();
        invoke(asked, request, "into", t);
        Object general = invoke(t, typed, "toGeneral");
        String extra = (String) get(general, "extra");
        assertEquals(json("{\"lines\":[{\"product\":\"P1\",\"quantity\":\"2\",\"unitPrice\":\"12.50\"},{\"product\":\"P2\",\"quantity\":\"0.5\"}],"
                + "\"total\":\"25.00\",\"due\":\"2026-12-08\"}"), json(extra));
        assertTrue("the decimal keeps its cents, as a string: " + extra, extra.contains("\"12.50\"") && extra.contains("\"25.00\""));

        // back: fromGeneral, then of, to an equal request
        Object t2 = invoke(null, typed, "fromGeneral", general);
        Object back = invoke(null, request, "of", t2);
        assertEquals(new BigDecimal("25.00"), get(back, "total"));
        assertEquals(LocalDate.of(2026, 12, 8), get(back, "due"));
        assertEquals(invoke(null, lineClass, "toJsonList", get(asked, "lines")), invoke(null, lineClass, "toJsonList", get(back, "lines")));

        // a line without its compulsory product is refused by name
        set(general, "extra", "{\"lines\":[{\"quantity\":\"1\"}]}");
        try {
            invoke(null, typed, "fromGeneral", general);
            fail("a line without product: accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("record Line") && e.getMessage().contains("product"));
        }
        // an element that is no object
        set(general, "extra", "{\"lines\":[1]}");
        try {
            invoke(null, typed, "fromGeneral", general);
            fail("an element that is no object: accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("record Line") && e.getMessage().contains("not an object"));
        }
        // the list is required by the subtype
        set(general, "extra", "{\"total\":\"1\"}");
        try {
            invoke(null, typed, "fromGeneral", general);
            fail("no lines: accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("lines"));
        }
        // a decimal given as a JSON number is read through its text
        set(general, "extra", "{\"lines\":[],\"total\":12.5}");
        assertEquals(new BigDecimal("12.5"), get(invoke(null, typed, "fromGeneral", general), "total"));
    }

    // ---- §15.5: a JAX-RS resource taking the generated class ------------------------------------------------------------------

    /** A resource as an application would write it: it takes the generated request, goes through the typed and general beans and back. */
    static final String RESOURCE = """
            package org.example.t49.rest;

            import jakarta.ws.rs.Consumes;
            import jakarta.ws.rs.POST;
            import jakarta.ws.rs.Path;
            import jakarta.ws.rs.Produces;
            import jakarta.ws.rs.core.MediaType;
            import jakarta.ws.rs.core.Response;
            import org.example.t36.approval.client.integrator.ApprovalInputs;
            import org.example.t36.approval.client.integrator.OrderInputs;
            import org.example.t36.approval.client.integrator.OrderRequest;
            import org.example.t49.records.Line;

            import java.math.BigDecimal;
            import java.util.LinkedHashMap;
            import java.util.Map;

            @Path("/orders")
            public class OrderResource {
                @POST
                @Consumes(MediaType.APPLICATION_JSON)
                @Produces(MediaType.APPLICATION_JSON)
                public Response post(OrderRequest order) {
                    try {
                        ApprovalInputs general = order.into(new OrderInputs()).toGeneral();
                        OrderRequest back = OrderRequest.of(OrderInputs.fromGeneral(general));
                        BigDecimal sum = BigDecimal.ZERO;
                        for (Line l : back.lines) if (l.unitPrice != null) sum = sum.add(l.unitPrice.multiply(l.quantity));
                        Map<String, Object> answer = new LinkedHashMap<>();
                        answer.put("extra", general.extra);
                        answer.put("sum", sum.toPlainString());
                        answer.put("dueNext", back.due == null ? null : back.due.plusDays(1).toString());
                        answer.put("back", back);
                        return Response.ok(answer).build();
                    } catch (IllegalArgumentException e) {
                        return Response.status(400).entity(Map.of("refused", e.getMessage())).build();
                    }
                }
            }
            """;

    public void testAJaxRsResourceTakesTheGeneratedClass() throws Exception {
        generateOrder("t49rest");
        Path src = Path.of(OUT + "t49rest/libs/t36/t36_cli/src/main/java");
        String resource = "org/example/t49/rest/OrderResource.java";
        Files.createDirectories(src.resolve(resource).getParent());
        Files.writeString(src.resolve(resource), RESOURCE);
        ClassLoader l = compileSources("t49rest", List.of(RECORDS_PACKAGE.replace('.', '/') + "/Line.java",
                PACKAGE_DIR + "OrderInputs.java", PACKAGE_DIR + "OrderRequest.java", resource));
        if (l == null) return;

        // dispatched in memory, JSON read and written by the test's mapper
        Dispatcher dispatcher = MockDispatcherFactory.createDispatcher();
        dispatcher.getProviderFactory().registerProviderInstance(new Json(om));
        dispatcher.getRegistry().addSingletonResource(l.loadClass("org.example.t49.rest.OrderResource").getDeclaredConstructor().newInstance());

        // a request: a list of records, decimals given as numbers and as strings, a date
        MockHttpResponse ok = post(dispatcher, "{\"lines\":[{\"product\":\"P1\",\"quantity\":2,\"unitPrice\":\"12.50\"},{\"product\":\"P2\",\"quantity\":\"0.5\"}],"
                + "\"total\":\"25.00\",\"due\":\"2026-12-08\"}");
        assertEquals(ok.getContentAsString(), 200, ok.getStatus());
        JsonNode answer = om.readTree(ok.getContentAsString());
        assertEquals("25.00", answer.get("sum").asString());
        assertEquals("2026-12-09", answer.get("dueNext").asString());
        assertEquals(json("{\"lines\":[{\"product\":\"P1\",\"quantity\":\"2\",\"unitPrice\":\"12.50\"},{\"product\":\"P2\",\"quantity\":\"0.5\"}],"
                + "\"total\":\"25.00\",\"due\":\"2026-12-08\"}"), json(answer.get("extra").asString()));
        JsonNode back = answer.get("back");
        assertEquals(2, back.get("lines").size());
        assertEquals("P2", back.get("lines").get(1).get("product").asString());
        assertEquals(0, new BigDecimal("12.50").compareTo(back.get("lines").get(0).get("unitPrice").decimalValue()));
        assertEquals(0, new BigDecimal("25.00").compareTo(back.get("total").decimalValue()));
        // the date as the mapper writes dates (this one keeps Jackson 2's defaults: an array), read back to the same date
        assertEquals(LocalDate.of(2026, 12, 8), om.treeToValue(back.get("due"), LocalDate.class));

        // a line without its compulsory product: refused by the generated reader, by name
        MockHttpResponse refused = post(dispatcher, "{\"lines\":[{\"quantity\":1}]}");
        assertEquals(refused.getContentAsString(), 400, refused.getStatus());
        String why = om.readTree(refused.getContentAsString()).get("refused").asString();
        assertTrue(why, why.contains("record Line") && why.contains("product"));

        // a date that is no date: refused by the JSON reader before the resource
        MockHttpResponse badDate = post(dispatcher, "{\"lines\":[],\"due\":\"8 December\"}");
        assertEquals(badDate.getContentAsString(), 400, badDate.getStatus());
    }

    /** JSON in and out through a Jackson 3 mapper, as an application's provider would (the test needs no provider module). */
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public static class Json implements MessageBodyReader<Object>, MessageBodyWriter<Object> {
        final ObjectMapper mapper;

        Json(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        public boolean isReadable(Class<?> type, java.lang.reflect.Type generic, java.lang.annotation.Annotation[] annotations, MediaType media) {
            return true;
        }

        public Object readFrom(Class<Object> type, java.lang.reflect.Type generic, java.lang.annotation.Annotation[] annotations, MediaType media,
                               MultivaluedMap<String, String> headers, java.io.InputStream in) throws java.io.IOException {
            try {
                return mapper.readValue(in, mapper.constructType(generic));
            } catch (tools.jackson.core.JacksonException e) {
                throw new jakarta.ws.rs.BadRequestException(e.getOriginalMessage(), e);
            }
        }

        public boolean isWriteable(Class<?> type, java.lang.reflect.Type generic, java.lang.annotation.Annotation[] annotations, MediaType media) {
            return true;
        }

        public void writeTo(Object value, Class<?> type, java.lang.reflect.Type generic, java.lang.annotation.Annotation[] annotations, MediaType media,
                            MultivaluedMap<String, Object> headers, java.io.OutputStream out) {
            mapper.writeValue(out, value);
        }
    }

    static MockHttpResponse post(Dispatcher dispatcher, String body) throws Exception {
        MockHttpRequest request = MockHttpRequest.post("/orders").contentType("application/json").accept("application/json").content(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MockHttpResponse response = new MockHttpResponse();
        dispatcher.invoke(request, response);
        return response;
    }

    // ---- the JSON schema: an in-JSON long is an integer (a decimal and a date are their text) ---------------------------------------------------------

    public void testTheSchemaTypesALongADecimalAndADate() throws Exception {
        more.put("count", "[[{\"@type\":\"xsd:long\",\"@documentation\":\"How many\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        generateOrder("t49schema");
        Path resources = Path.of(OUT + "t49schema/libs/t36/t36_cli/src/main/resources");
        StringBuilder all = new StringBuilder();
        try (java.util.stream.Stream<Path> files = Files.walk(resources)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".json")).toList()) all.append(Files.readString(p));
        }
        String schema = all.toString();
        for (String s : List.of("count (integer", "total (string", "due (string")) {
            assertTrue(s + " in the schema", schema.contains(s));
        }
    }

    // ---- H6: lists of scalars; H7: a key typed differently by two subtypes ----------------------------------------------------

    /** A list of texts, of integers and of decimals as values, and a list of integers as a record's field: typed, and back equal. */
    @SuppressWarnings("unchecked")
    public void testListsOfScalarsGoThroughTheTypedBeanAndBack() throws Exception {
        more.put("tags", "[[{\"@type\":\"xsd:string\",\"@list\":true,\"@documentation\":\"Tags\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        more.put("refs", "[[{\"@type\":\"xsd:long\",\"@list\":true,\"@documentation\":\"References\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        more.put("amounts", "[[{\"@type\":\"xsd:decimal\",\"@list\":true,\"@documentation\":\"Amounts\",\"@inJson\":\"extra\",\"@performative\":\"request\"}]]");
        records = records.replace("\"unitPrice\":{", "\"marks\":{\"@type\":\"xsd:long\",\"@list\":true,\"@documentation\":\"Marks\",\"@input\":\"optional\"},\"unitPrice\":{");
        String order = subtype("order", "{\"approver_name\":\"Admin\"}",
                "{\"lines\":\"required\",\"tags\":\"optional\",\"refs\":\"optional\",\"amounts\":\"optional\"}");
        generate("t49lists", false, List.of(), List.of(order), c -> {
            try {
                c.set("records", om.readTree(records));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Path java = Path.of(OUT + "t49lists/libs/t36/t36_cli/src/main/java");
        String request = Files.readString(java.resolve(PACKAGE_DIR + "OrderRequest.java"));
        for (String f : List.of("public List<String> tags;", "public List<Long> refs;", "public List<BigDecimal> amounts;")) {
            assertTrue(f + " in " + request, request.contains(f));
        }
        assertTrue(Files.readString(java.resolve(RECORDS_PACKAGE.replace('.', '/') + "/Line.java")).contains("public List<Long> marks;"));

        ClassLoader l = compileSources("t49lists", List.of(RECORDS_PACKAGE.replace('.', '/') + "/Line.java",
                PACKAGE_DIR + "OrderInputs.java", PACKAGE_DIR + "OrderRequest.java"));
        if (l == null) return;
        Class<?> requestClass = l.loadClass(INTEGRATOR + "OrderRequest");
        Class<?> typed = l.loadClass(INTEGRATOR + "OrderInputs");
        Object asked = om.readValue("{\"lines\":[{\"product\":\"P1\",\"quantity\":2,\"marks\":[3,4]}],\"tags\":[\"a\",\"b\"],"
                + "\"refs\":[7,8],\"amounts\":[\"1.10\",2]}", requestClass);
        Object t = typed.getDeclaredConstructor().newInstance();
        invoke(asked, requestClass, "into", t);
        Object general = invoke(t, typed, "toGeneral");
        assertEquals(json("{\"lines\":[{\"product\":\"P1\",\"quantity\":\"2\",\"marks\":[3,4]}],\"tags\":[\"a\",\"b\"],\"refs\":[7,8],"
                + "\"amounts\":[\"1.10\",\"2\"]}"), json((String) get(general, "extra")));
        Object back = invoke(null, requestClass, "of", invoke(null, typed, "fromGeneral", general));
        assertEquals(List.of("a", "b"), get(back, "tags"));
        assertEquals(List.of(7L, 8L), get(back, "refs"));
        assertEquals(List.of(new BigDecimal("1.10"), new BigDecimal("2")), get(back, "amounts"));

        // an element of the wrong type is refused, by its key and place
        set(general, "extra", "{\"lines\":[],\"refs\":[7,\"x\"]}");
        try {
            invoke(null, typed, "fromGeneral", general);
            fail("a text among integers: accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("refs[1]") && e.getMessage().contains("an integer"));
        }
        set(general, "extra", "{\"lines\":[],\"tags\":\"a\"}");
        try {
            invoke(null, typed, "fromGeneral", general);
            fail("a text for a list: accepted");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("tags") && e.getMessage().contains("a list"));
        }
    }

    /** Two values of one carrier name the same key, each typed its way; each subtype carries one: each gets its type. */
    public void testTwoSubtypesTypeOneKeyTheirWay() throws Exception {
        more.put("count_whole", "[[{\"@type\":\"xsd:long\",\"@documentation\":\"How many, whole\",\"@inJson\":\"extra\",\"@inJson.key\":\"count\",\"@performative\":\"request\"}]]");
        more.put("count_part", "[[{\"@type\":\"xsd:decimal\",\"@documentation\":\"How many, in part\",\"@inJson\":\"extra\",\"@inJson.key\":\"count\",\"@performative\":\"request\"}]]");
        String whole = subtype("whole", "{\"approver_name\":\"Admin\"}", "{\"count_whole\":\"required\"}");
        String part = subtype("part", "{\"approver_name\":\"Other\"}", "{\"count_part\":\"required\"}");
        generate("t49key", false, List.of(), List.of(whole, part), c -> {
            try {
                c.set("records", om.readTree(records));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Path java = Path.of(OUT + "t49key/libs/t36/t36_cli/src/main/java");
        assertTrue(Files.readString(java.resolve(PACKAGE_DIR + "WholeRequest.java")).contains("public Long count_whole;"));
        assertTrue(Files.readString(java.resolve(PACKAGE_DIR + "PartRequest.java")).contains("public BigDecimal count_part;"));
        ClassLoader l = compileSources("t49key", List.of(RECORDS_PACKAGE.replace('.', '/') + "/Line.java",
                PACKAGE_DIR + "WholeInputs.java", PACKAGE_DIR + "PartInputs.java"));
        if (l == null) return;
        Class<?> wholeTyped = l.loadClass(INTEGRATOR + "WholeInputs");
        Class<?> partTyped = l.loadClass(INTEGRATOR + "PartInputs");
        Object w = wholeTyped.getDeclaredConstructor().newInstance();
        set(w, "count_whole", 3L);
        Object g = invoke(w, wholeTyped, "toGeneral");
        assertEquals(json("{\"count\":3}"), json((String) get(g, "extra")));
        Object p = partTyped.getDeclaredConstructor().newInstance();
        set(p, "count_part", new BigDecimal("2.5"));
        assertEquals(json("{\"count\":\"2.5\"}"), json((String) get(invoke(p, partTyped, "toGeneral"), "extra")));

        // a subtype carrying both is refused: it would have two values for one key
        String both = subtype("both", "{\"approver_name\":\"Both\"}", "{\"count_whole\":\"required\",\"count_part\":\"optional\"}");
        try {
            generate("t49keybad", false, List.of(), List.of(both), c -> { });
            fail("a subtype carrying one key twice: accepted");
        } catch (Exception e) {
            Throwable c = e;
            while (c != null && (c.getMessage() == null || !c.getMessage().contains("carries a key once"))) c = c.getCause();
            assertNotNull("refused for its key: " + e, c);
            assertTrue(c.getMessage(), c.getMessage().contains("\"count\""));
        }
    }

    // ---- H8: Jackson's names ------------------------------------------------------------------------------------------------------

    /**
     * With jacksonNames, a value whose name is not its key is read and written by its key, a json value is read as any JSON and
     * written as the JSON its text holds, and the request's other keys go into and come out of its map, through a plain Jackson
     * mapper; the Java class alone has the json value's setter. Without it, the classes carry no Jackson annotation.
     */
    @SuppressWarnings("unchecked")
    public void testJacksonNamesReadAndWriteTheMessagesJson() throws Exception {
        more.put("count_whole", "[[{\"@type\":\"xsd:long\",\"@documentation\":\"How many, whole\",\"@inJson\":\"extra\",\"@inJson.key\":\"count\",\"@performative\":\"request\"}]]");
        more.put("meta_whole", "[[{\"@type\":\"json\",\"@documentation\":\"Anything\",\"@inJson\":\"extra\",\"@inJson.key\":\"meta\",\"@performative\":\"request\"}]]");
        String whole = subtype("whole", "{\"approver_name\":\"Admin\"}", "{\"lines\":\"optional\",\"count_whole\":\"required\",\"meta_whole\":\"optional\"}");
        generate("t49plain", false, List.of(), List.of(whole), c -> {
            try {
                c.set("records", om.readTree(records));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        String plain = Files.readString(Path.of(OUT + "t49plain/libs/t36/t36_cli/src/main/java").resolve(PACKAGE_DIR + "WholeRequest.java"));
        assertFalse(plain, plain.contains("@Json"));

        generate("t49names", false, List.of(), List.of(whole), c -> {
            try {
                c.set("records", om.readTree(records));
                c.put("jacksonNames", true);
                c.put("python_dir", OUT + "t49names/libs/python");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Path java = Path.of(OUT + "t49names/libs/t36/t36_cli/src/main/java");
        String request = Files.readString(java.resolve(PACKAGE_DIR + "WholeRequest.java"));
        assertTrue(request, request.contains("@JsonProperty(\"count\")") && request.contains("public Long count_whole;"));
        assertTrue(request, request.contains("@JsonAnySetter") && request.contains("@JsonAnyGetter"));
        assertFalse("a field named as its key needs no name: " + request, request.contains("@JsonProperty(\"lines\")"));
        assertTrue(request, request.contains("@JsonRawValue") && request.contains("@JsonSetter(\"meta\")") && request.contains("public void meta_wholeFromJson(Object"));
        try (java.util.stream.Stream<Path> files = Files.walk(Path.of(OUT + "t49names/libs/python"))) {
            List<Path> python = files.filter(f -> f.getFileName().toString().equals("WholeRequest.py")).toList();
            assertEquals("WholeRequest.py is generated", 1, python.size());
            String text = Files.readString(python.get(0));
            assertTrue(text, text.contains("meta_whole"));
            assertFalse("Jackson's setter is Java's: " + text, text.contains("FromJson"));
        }

        ClassLoader l = compileSources("t49names", List.of(RECORDS_PACKAGE.replace('.', '/') + "/Line.java",
                PACKAGE_DIR + "WholeInputs.java", PACKAGE_DIR + "WholeRequest.java"));
        if (l == null) return;
        Class<?> requestClass = l.loadClass(INTEGRATOR + "WholeRequest");
        String given = "{\"lines\":[{\"product\":\"P1\",\"quantity\":2}],\"count\":3,\"meta\":{\"a\":[1,\"x\",true]},\"note\":\"kept\"}";
        Object asked = om.readValue(given, requestClass);
        assertEquals(3L, get(asked, "count_whole"));
        assertEquals(json("{\"a\":[1,\"x\",true]}"), json((String) get(asked, "meta_whole")));
        assertEquals(Map.of("note", "kept"), get(asked, "extraOther"));
        JsonNode written = om.valueToTree(asked);
        assertEquals(3, written.get("count").asInt());
        assertEquals("kept", written.get("note").asString());
        assertEquals(json("{\"a\":[1,\"x\",true]}"), json(written.get("meta").toString()));
        assertFalse(written.toString(), written.has("count_whole") || written.has("extraOther"));
        // and the typed bean's carrier holds the same members
        Class<?> typed = l.loadClass(INTEGRATOR + "WholeInputs");
        Object general = invoke(invoke(asked, requestClass, "into", typed.getDeclaredConstructor().newInstance()), typed, "toGeneral");
        assertEquals(json("{\"lines\":[{\"product\":\"P1\",\"quantity\":\"2\"}],\"count\":3,\"meta\":{\"a\":[1,\"x\",true]},\"note\":\"kept\"}"), json((String) get(general, "extra")));
    }

    /** With jacksonNames, a message whose JSON object would have one name twice is refused. */
    public void testJacksonNamesRefuseOneNameTwice() throws Exception {
        more.put("lines_again", "[[{\"@type\":\"xsd:string\",\"@documentation\":\"Not the lines\",\"@inJson\":\"other\",\"@inJson.key\":\"lines\",\"@performative\":\"request\"}]]");
        more.put("other", "[[{\"@type\":\"xsd:string\",\"@documentation\":\"Another carrier\",\"@input\":\"optional\"}]]");
        String twice = subtype("twice", "{\"approver_name\":\"Admin\"}", "{\"lines\":\"optional\",\"lines_again\":\"optional\"}");
        try {
            generate("t49namesbad", false, List.of(), List.of(twice), c -> {
                try {
                    c.set("records", om.readTree(records));
                    c.put("jacksonNames", true);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            fail("one name twice: accepted");
        } catch (Exception e) {
            Throwable c = e;
            while (c != null && (c.getMessage() == null || !c.getMessage().contains("jacksonNames"))) c = c.getCause();
            assertNotNull("refused for its names: " + e, c);
            assertTrue(c.getMessage(), c.getMessage().contains("two values \"lines\"") || c.getMessage().contains("other keys of 2 carriers"));
        }
    }

    // ---- refusals ---------------------------------------------------------------------------------------------------------------

    void splitRefused(String title, String json, String contains) throws Exception {
        ObjectNode b = bindings();
        ((ObjectNode) b.get("var")).set("bad", om.readTree(json));
        TemplateBindingsSchema s = ConfigProcessor.objectMapper.readValue(om.writeValueAsString(b), TemplateBindingsSchema.class);
        try {
            InJsonSplitter.split(s, "the-bindings.json");
            fail(title + ": accepted");
        } catch (InJsonException e) {
            assertTrue(title + ": " + e.getMessage(), e.getMessage().contains("variable bad") && e.getMessage().contains(contains));
        }
    }

    public void testTheSplitterRefusesARecordOnAScalarAndAListWithoutRecord() throws Exception {
        splitRefused("a record on a text", "[[{\"@type\":\"xsd:string\",\"@record\":\"Line\",\"@inJson\":\"extra\"}]]", "@record with @type xsd:string");
        splitRefused("a json list without record", "[[{\"@type\":\"json\",\"@list\":true,\"@inJson\":\"extra\"}]]", "@list on a json value without @record");
    }

    void generationRefused(String title, String contains) throws Exception {
        try {
            generateOrder("t49bad");
            fail(title + ": accepted");
        } catch (Exception e) {
            Throwable c = e;
            while (c != null && !(c instanceof IllegalArgumentException)) c = c.getCause();
            assertNotNull(title + ": " + e, c);
            assertTrue(title + ": " + c.getMessage(), c.getMessage().startsWith("T49: ") && c.getMessage().contains(contains));
        }
    }

    public void testTheCatalogueRefusesAnUnknownRecordAndACycle() throws Exception {
        String saved = records;
        records = null;
        generationRefused("an unknown record", "@record Line is not a record of the catalogue");
        records = "[{\"name\":\"A\",\"package\":\"p\",\"fields\":{\"b\":{\"@type\":\"json\",\"@record\":\"B\"}}},"
                + "{\"name\":\"B\",\"package\":\"p\",\"fields\":{\"a\":{\"@type\":\"json\",\"@record\":\"A\",\"@list\":true}}}]";
        generationRefused("a cycle", "contains itself");
        records = "[{\"name\":\"A\",\"package\":\"p\",\"fields\":{\"b\":{\"@type\":\"xsd:decimal\",\"@record\":\"A\"}}}]";
        generationRefused("a record on a decimal", "@record with @type xsd:decimal");
        records = saved;
    }

    // ---- old declarations ---------------------------------------------------------------------------------------------------------

    /** A catalogue with a records section that no value names generates what it did without, plus the record's class. */
    public void testARecordNamedByNoValueAddsOnlyItsClass() throws Exception {
        more.clear();
        String saved = records;
        records = null;
        Map<String, String> without = generateOrderPlain("t49old0");
        records = saved;
        Map<String, String> with = generateOrderPlain("t49old1");
        Set<String> added = new TreeSet<>(with.keySet());
        added.removeAll(without.keySet());
        assertEquals(Set.of("t36/t36_cli/src/main/java/" + RECORDS_PACKAGE.replace('.', '/') + "/Line.java"), added);
        Set<String> changed = new TreeSet<>();
        for (String k : without.keySet()) if (!without.get(k).equals(with.get(k))) changed.add(k);
        assertEquals("nothing else changes", Set.of(), changed);
    }

    Map<String, String> generateOrderPlain(String id) throws Exception {
        String plain = subtype("order", "{\"approver_name\":\"Admin\"}", "{\"priceBefore\":\"required\"}");
        return generate(id, false, List.of(), List.of(plain), c -> {
            try {
                if (records != null) c.set("records", om.readTree(records));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    /** The Python and JavaScript emitters write the record and the typed fields (they are not run here). */
    public void testPythonAndJavaScriptAreGenerated() throws Exception {
        generate("t49py", false, List.of(), List.of(order()), c -> {
            try {
                c.set("records", om.readTree(records));
                c.put("python_dir", OUT + "t49py/libs/python");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Path py = Path.of(OUT + "t49py/libs/python");
        try (java.util.stream.Stream<Path> w = Files.walk(py)) {
            List<Path> found = w.filter(p -> p.getFileName().toString().equals("Line.py")).toList();
            assertEquals("Line.py is generated", 1, found.size());
            String text = Files.readString(found.get(0));
            for (String s : List.of("def toJson(", "def fromJson(", "def toJsonList(", "def fromJsonList(")) assertTrue(s + " in " + text, text.contains(s));
        }
    }
}
