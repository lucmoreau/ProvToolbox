package org.openprovenance.prov.service.core;

import org.apache.commons.codec.digest.DigestUtils;
import org.junit.Test;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * RS4: the reference of lines and hashes, for a store that is not this one.
 *
 * <p>A record has one hash, whichever store keeps it. This test writes what this store computes, for records of the library's
 * catalogues, by the code that hashes a record here ({@link RecordCsv}, the catalogue's generated converters, SHA3-512), into
 * {@code modules-rust/provstore/tests/reference/hashes.json}; the Rust store's tests reproduce every line and every hash of the file.
 *
 * <p>The test fails when the file is not what it would write: then either this store's hashes changed, which is to be decided and
 * not discovered, or the cases did. To write the file again: {@code -Dprovstore.reference.write=true}.
 */
public class HashReferenceTest {
    static final Path REFERENCE = Path.of("../../modules-rust/provstore/tests/reference/hashes.json");
    static final String RESOURCES = "../../modules-template/prov-template-library/target/template_library/template_library_cli/src/main/resources/";
    static final String DT = "org.openprovenance.prov.template.library.datatypes.";
    static final String PLEAD = "org.openprovenance.prov.template.library.plead.";

    final ObjectMapper om = JsonMapper.builderWithJackson2Defaults().enable(SerializationFeature.INDENT_OUTPUT).build();
    final DigestUtils sha3 = new DigestUtils(DigestUtils.getSha3_512Digest());
    final Map<String, Function<Object[], String>> converters = new HashMap<>();

    // ---- values, as a database gives them, and as the file holds them --------------------------------------------------------------

    static Map<String, Object> typed(String type, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(type, value);
        return m;
    }
    static Object i(int v) { return typed("int", v); }
    static Object t(String v) { return typed("text", v); }
    static Object b(boolean v) { return typed("bool", v); }
    static Object d(double v) { return typed("double", String.format("%016x", Double.doubleToRawLongBits(v))); }
    /** A time, in microseconds since 1970. */
    static Object ts(long micros) { return typed("timestamp", micros); }
    static long micros(String instant) {
        Instant x = Instant.parse(instant);
        return Math.addExact(Math.multiplyExact(x.getEpochSecond(), 1_000_000L), x.getNano() / 1000);
    }
    static Object ts(String instant) { return ts(micros(instant)); }

    /** The value as {@code TemplateQuery.querySimple} hands it to the converter: what JDBC returns, a time as its instant's text. */
    @SuppressWarnings("unchecked")
    static Object java(Object typed) {
        if (typed == null) return null;
        Map.Entry<String, Object> e = ((Map<String, Object>) typed).entrySet().iterator().next();
        switch (e.getKey()) {
            case "double": return Double.longBitsToDouble(Long.parseUnsignedLong((String) e.getValue(), 16));
            case "timestamp": {
                long micros = (Long) e.getValue();
                Timestamp timestamp = Timestamp.from(Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1000));
                return timestamp.toInstant().toString();
            }
            default: return e.getValue();
        }
    }

    static Object[] record(String template, List<Object> values) {
        Object[] record = new Object[values.size() + 1];
        record[0] = template;
        for (int k = 0; k < values.size(); k++) record[k + 1] = java(values.get(k));
        return record;
    }

    static List<Object> values(Object... values) {
        return new ArrayList<>(java.util.Arrays.asList(values));
    }

    // ---- the cases -----------------------------------------------------------------------------------------------------------------

    /** measurement, sample, operator, measuring, note, quantity, reading, valid, taken_at, start, end. */
    static List<Object> measuring(Object note, Object quantity, Object reading, Object valid, Object takenAt, Object start, Object end) {
        return values(i(11), i(12), i(13), i(14), note, quantity, reading, valid, takenAt, start, end);
    }

    Map<String, Object> simple(String template, int id, List<Object> values) {
        String line = RecordCsv.line(converters, record(template, values));
        String csv = RecordCsv.hashed(id, line);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("template", template);
        m.put("id", id);
        m.put("values", values);
        m.put("line", line);
        m.put("csv", csv);
        m.put("hash", sha3.digestAsHex(csv));
        return m;
    }

    /** As {@code TemplateLogic.submitPostProcessing}: a composite of one record is hashed as that record, of several with a header. */
    Map<String, Object> composite(String template, int id, String element, List<List<Object>> elements) {
        List<String> lines = new ArrayList<>();
        for (List<Object> values : elements) lines.add(RecordCsv.line(converters, record(element, values)));
        String csv = lines.size() > 1 ? RecordCsv.hashed(id, template, lines) : RecordCsv.hashed(id, lines.get(0));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("template", template);
        m.put("id", id);
        m.put("element", element);
        m.put("elements", elements);
        m.put("csv", csv);
        m.put("hash", sha3.digestAsHex(csv));
        return m;
    }

    static final double[] DOUBLES = {0.0, -0.0, 1.0, -1.0, 0.1, 0.5, 12.5, -273.15, 100.0, 1234567.0, 9999999.0, 9999999.999999998, 1.0E7, 1.0000000000000002E7,
            0.001, 0.0010000000000000002, 9.999999999999998E-4, 1.0E-4, 1.234E-5, 0.30000000000000004, 3.141592653589793, 2.718281828459045, 1.0E21, 1.0E22, 1.0E23,
            123456789012345678.0, 4.35, 0.3, 2.0 / 3, 1.0 / 3, 5.0E-324, 1.0E-323, 1.5E-323, 2.0E-323, 2.5E-323, 3.0E-323, 4.0E-323, 5.0E-323, 1.0E-322, 1.0E-320, 1.0E-310,
            Double.MIN_NORMAL, 2.225073858507201E-308, Double.MAX_VALUE, 1.7976931348623155E308, 9.007199254740992E15, 9.007199254740993E15, 4.503599627370496E15,
            8.41E21, 2.0E-3, 5.0E-3, 1.0E-5, 8.0E-10, 7.0E100, 6.0E-200, 1.0E300, 9.5E-322, 4.9E-322,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};

    static final float[] FLOATS = {0.0f, -0.0f, 1.0f, 1.1f, 0.1f, 12.5f, 1.0E7f, 9999999.0f, 0.001f, 1.0E-4f, 3.1415927f, 1.0E10f, 1.4E-45f, 2.8E-45f, 4.2E-45f, 1.0E-44f,
            Float.MIN_NORMAL, Float.MAX_VALUE, 1.6777216E7f, 3.3554432E7f, 8.0E-10f, 5.0E-3f, 2.0E-3f, 7.0E20f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};

    static final String[] INSTANTS = {"1970-01-01T00:00:00Z", "2024-03-01T10:20:30Z", "2024-03-01T10:20:30.120Z", "2024-03-01T10:20:30.123Z", "2024-03-01T10:20:30.123400Z",
            "2024-03-01T10:20:30.000001Z", "2024-03-01T10:20:30.999999Z", "2024-02-29T23:59:59Z", "2000-02-29T00:00:00Z", "1900-03-01T00:00:00Z", "2100-02-28T12:00:00.500Z",
            "1969-12-31T23:59:59.999999Z", "1969-07-20T20:17:40Z", "1583-01-01T00:00:00Z", "1600-02-29T06:07:08.090Z", "9999-12-31T23:59:59.999999Z", "2024-12-31T23:59:60Z".replace("60Z", "59Z"),
            "2024-03-01T10:20:00Z", "2024-03-01T10:00:00Z", "2024-01-01T00:00:00.001Z", "2038-01-19T03:14:08Z"};

    List<Object> valueCases() {
        List<Object> cases = new ArrayList<>();
        Random random = new Random(20261223L);
        List<Double> doubles = new ArrayList<>();
        for (double x : DOUBLES) doubles.add(x);
        for (int k = 0; k < 400; k++) doubles.add(Double.longBitsToDouble(random.nextLong()));                    // any exponent
        for (int k = 0; k < 200; k++) doubles.add((random.nextDouble() - 0.5) * Math.pow(10, random.nextInt(24) - 8)); // those of a measurement
        for (int k = 0; k < 100; k++) doubles.add((double) (random.nextInt(2_000_000) - 1_000_000) / 100);          // two decimals
        for (int k = 0; k < 60; k++) doubles.add(Double.longBitsToDouble(random.nextInt(4000) + 1L));              // the smallest
        for (double x : doubles) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("double", String.format("%016x", Double.doubleToRawLongBits(x)));
            m.put("text", String.valueOf(x));
            cases.add(m);
        }
        List<Float> floats = new ArrayList<>();
        for (float x : FLOATS) floats.add(x);
        for (int k = 0; k < 300; k++) floats.add(Float.intBitsToFloat(random.nextInt()));
        for (int k = 0; k < 40; k++) floats.add(Float.intBitsToFloat(random.nextInt(300) + 1));
        for (float x : floats) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("float", String.format("%08x", Float.floatToRawIntBits(x)));
            m.put("text", String.valueOf(x));
            cases.add(m);
        }
        for (long x : new long[]{0L, -1L, 42L, Integer.MAX_VALUE + 1L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("long", String.valueOf(x));   // a text: JSON's numbers do not hold every long
            m.put("text", String.valueOf(x));
            cases.add(m);
        }
        List<Long> times = new ArrayList<>();
        for (String instant : INSTANTS) times.add(micros(instant));
        long from = micros("1583-01-01T00:00:00Z"), to = micros("9999-12-31T23:59:59.999999Z");
        for (int k = 0; k < 200; k++) {
            long x = from + (long) (random.nextDouble() * (to - from));
            times.add(k % 3 == 0 ? x : k % 3 == 1 ? x / 1000 * 1000 : x / 1_000_000 * 1_000_000);
        }
        for (long x : times) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("timestamp", x);
            m.put("text", java(ts(x)));
            cases.add(m);
        }
        return cases;
    }

    List<Object> simpleCases() {
        String measuring = DT + "DtMeasuring", deriving = DT + "DtDeriving", combining = DT + "DtCombining", transforming = PLEAD + "PleadTransforming";
        Object at = ts("2024-03-01T10:20:30Z");
        List<Object> cases = new ArrayList<>();
        int id = 100;
        // every type, and every value missing
        cases.add(simple(measuring, id++, measuring(t("a note"), i(3), d(12.5), b(true), at, ts("2024-03-01T10:00:00Z"), ts("2024-03-01T11:00:00.250Z"))));
        cases.add(simple(measuring, id++, measuring(null, null, null, null, null, null, null)));
        cases.add(simple(measuring, id++, values(null, null, null, null, null, null, null, null, null, null, null)));
        // texts: empty and missing are the same; quotes, commas, line breaks; outside ASCII, outside the basic plane; what looks like a placeholder
        for (String text : new String[]{"", " ", "plain", "a,b", "say \"hi\"", "\"", "\"\"", ",", "line\nbreak", "carriage\rreturn", "both\r\nof them", "tab\there",
                "trailing space ", " leading", "back\\slash", "dollar $1 and $0", "caf\u00e9, na\u00efve", "\u65e5\u672c\u8a9e", "emoji \ud83d\ude00, and more", "\ue0005\ue000",
                "\ue000", "a\ue0007\ue000b,c", "NULL", "null", "0", "true", "1.0E7", "'quoted'", "semi;colon", "{\"json\": [1, 2]}", "<xml a=\"b\"/>", "x".repeat(3000) + ","}) {
            cases.add(simple(measuring, id++, measuring(t(text), i(1), d(1.0), b(false), at, null, null)));
        }
        // integers and booleans
        for (int quantity : new int[]{0, -1, 1, Integer.MAX_VALUE, Integer.MIN_VALUE, 1000000}) {
            cases.add(simple(measuring, id++, measuring(t("q"), i(quantity), d(0.5), b(quantity % 2 == 0), at, null, null)));
        }
        // doubles, in a line
        for (double reading : new double[]{0.0, -0.0, 1.0E7, 1.0E-4, 0.001, 9999999.0, 5.0E-324, Double.MAX_VALUE, 0.30000000000000004, -273.15, Double.NaN, Double.POSITIVE_INFINITY}) {
            cases.add(simple(measuring, id++, measuring(null, null, d(reading), null, null, null, null)));
        }
        // times: 0, 3 and 6 decimals; given with another offset, a time is the same instant
        for (String instant : new String[]{"2024-03-01T10:20:30Z", "2024-03-01T10:20:30.120Z", "2024-03-01T10:20:30.123456Z", "2024-03-01T10:20:30.100000Z", "1969-12-31T23:59:59.999999Z"}) {
            cases.add(simple(measuring, id++, measuring(null, null, null, null, ts(instant), ts(instant), ts(instant))));
        }
        cases.add(simple(measuring, id++, measuring(null, null, null, null, ts(micros(java.time.OffsetDateTime.parse("2024-03-01T12:20:30+02:00").toInstant().toString())), null, null)));
        // the other templates of the catalogue, and one of another catalogue
        cases.add(simple(deriving, id++, values(i(1), i(2), i(3), t("why, and \"how\""), d(2.5), b(true), at)));
        cases.add(simple(deriving, id++, values(i(1), null, i(3), null, d(-0.0), null, null)));
        cases.add(simple(combining, id++, values(i(1), i(2), i(3), i(4), t("sum"), d(0.1), b(false), at)));
        cases.add(simple(transforming, id++, values(i(21), t("data,v2.csv"), i(22), i(23), i(24), i(25), i(26), i(1000), i(12), t("/tmp/a b/\u00e9.csv"), at, at, ts("2024-03-01T10:20:31.5Z"))));
        cases.add(simple(transforming, id, values(i(21), null, null, null, null, null, i(26), null, null, null, null, null, null)));
        return cases;
    }

    List<Object> compositeCases() {
        String composite = PLEAD + "PleadTransformingComposite", element = PLEAD + "PleadTransforming";
        Object at = ts("2024-03-01T10:20:30Z");
        List<List<Object>> elements = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            elements.add(values(i(21), t(k == 2 ? "with, a comma\nand a line break" : "f" + k + ".csv"), i(30 + k), i(23), i(24), i(25), i(26), i(10 * k), k == 3 ? null : i(k), t("/data/f" + k), at, at, k == 1 ? null : at));
        }
        List<Object> cases = new ArrayList<>();
        cases.add(composite(composite, 500, element, elements));
        cases.add(composite(composite, 501, element, elements.subList(0, 2)));
        cases.add(composite(composite, 502, element, elements.subList(2, 3)));   // one element: hashed as that record
        List<List<Object>> many = new ArrayList<>();
        for (int k = 0; k < 300; k++) many.add(values(i(21), t("f" + k), i(1000 + k), i(23), i(24), i(25), i(26), i(k), i(k % 7), null, at, null, null));
        cases.add(composite(composite, 503, element, many));
        return cases;
    }

    // ---- the test ------------------------------------------------------------------------------------------------------------------

    @SuppressWarnings({"rawtypes", "unchecked"})
    void catalogue(String name, Map<String, Object> descriptors) throws Exception {
        CatalogueDispatcherInterface dispatcher = (CatalogueDispatcherInterface) Class.forName("org.openprovenance.prov.template.library." + name + ".CatalogueDispatcher")
                .getConstructor(Map.class, org.openprovenance.prov.model.ProvFactory.class)
                .newInstance(new HashMap<String, String>(), new org.openprovenance.prov.vanilla.ProvFactory());
        converters.putAll(dispatcher.getCsvConverter());
        descriptors.put(name, om.readTree(Path.of(RESOURCES + "prov-template-library-" + name + ".catalogue.json").toFile()));
    }

    @Test
    public void theReferenceIsUpToDate() throws Exception {
        Map<String, Object> descriptors = new LinkedHashMap<>();
        catalogue("datatypes", descriptors);
        catalogue("plead", descriptors);

        Map<String, Object> reference = new LinkedHashMap<>();
        reference.put("comment", "Written by HashReferenceTest (modules-services2/service-templates-core): the lines and the hashes that the Java store computes. Do not edit.");
        reference.put("descriptors", descriptors);
        reference.put("values", valueCases());
        reference.put("records", simpleCases());
        reference.put("composites", compositeCases());
        String written = om.writeValueAsString(reference) + "\n";

        // the hash is what the store's own method computes, for one case, with nothing but the converters
        assertEquals("1970-01-01T00:00:00Z", java(ts(0)));
        assertTrue(written.contains("\"line\" : \"" + DT + "DtMeasuring,11,12,13,14,a note,3,12.5,true,2024-03-01T10:20:30Z,2024-03-01T10:00:00Z,2024-03-01T11:00:00.250Z\""));

        if (Boolean.getBoolean("provstore.reference.write")) {
            Files.createDirectories(REFERENCE.getParent());
            Files.writeString(REFERENCE, written);
            System.out.println("[RS4] reference written: " + REFERENCE.toAbsolutePath().normalize());
            return;
        }
        assertTrue("no reference at " + REFERENCE + ": write it with -Dprovstore.reference.write=true", Files.exists(REFERENCE));
        assertEquals("the reference of lines and hashes is out of date: this store's lines or hashes changed, or the cases did. "
                + "If that is intended, write it again with -Dprovstore.reference.write=true, and have the Rust store's tests pass.", Files.readString(REFERENCE), written);
    }
}
