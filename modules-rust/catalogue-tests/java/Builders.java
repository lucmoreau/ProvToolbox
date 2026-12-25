import org.openprovenance.prov.model.*;
import org.openprovenance.prov.template.log2prov.FileBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Writes random records of the templates of catalogues, and the documents that the generated Java builders make of them, for the test of
 * the generated Rust builders (tests/documents.rs). Arguments: the file, how many sets of records for each template, the seed (or
 * "random"), and the descriptors of the catalogues. Their Java classes are on the class path; or, for {@code descriptor@directory}, they are
 * compiled from the sources in this directory.
 *
 * <p>A set is one to three records of a template, or of any templates for the last sets. Its files are those of the document of the
 * first record, and those of all the documents merged. A record that Java's builder refuses is marked as such, and has no file.
 */
public class Builders {
    static final Map<String, String> VARIABLES = new TreeMap<>(Map.of("PROV_API", "http://localhost:8080/ems/provapi", "pgo_ns", "http://pgo#", "game_ns", "http://game#", "prov_ns", NamespacePrefixMapper.PROV_NS,
            "xsd_ns", NamespacePrefixMapper.XSD_NS, "var_ns", "http://openprovenance.org/var#", "vargen_ns", "http://openprovenance.org/vargen#", "uuid_ns", "urn:uuid:"));
    static final String[] TEXTS = {"", "plain", "two words", "q\"uote", "back\\slash", "line\nbreak", "tab\there", "é ü 日本", "emoji 😀", "</script>", "ctrl\u0001", "\u2028sep", "\u007f", "1", "a:b", "a=b", "{x}", "%20", "Aa", "BB",
            "true", "true", "TRUE", "true"};   // (a text can be the condition of a statement: often enough that one with a member missing is met)
    static final String[] NAMES = {"game:P1", "game:P2", "pgo:Trainer", "game:a b", "game:é", "uuid:1", "prov:Person", "game:q=1", "game:x:y", "game:"};
    static final String[] TIMES = {"2026-12-24T16:26:25.005Z", "2026-07-01T10:00:00Z", "2024-02-29T23:59:59.9+05:30", "2020-01-01T00:00:00", "2026-07-01T10:00:00.123456+01:00"};
    static final double[] DOUBLES = {0.1, 1e10, 1.0, 1e-5, 3.0E100, 123456789.125, -0.0, 1e7, 1e-3, 9999999.0, Double.MIN_VALUE};

    static int identifiers = 0;

    /** A factory whose new identifiers are counted, so that the Rust builders can take the same */
    static final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory() {
        @Override
        public QualifiedName newQualifiedName(String namespace, String local, String prefix) {
            final boolean made = "uuid".equals(prefix) && "urn:uuid:".equals(namespace) && local.length() == 36 && !local.startsWith("00000000-");
            return super.newQualifiedName(namespace, made ? String.format("00000000-0000-4000-8000-%012d", identifiers++) : local, prefix);
        }
    };
    static final org.openprovenance.prov.core.jsonld11.serialization.ProvSerialiser jsonld = new org.openprovenance.prov.core.jsonld11.serialization.ProvSerialiser();
    static final org.openprovenance.prov.notation.ProvSerialiser provn = new org.openprovenance.prov.notation.ProvSerialiser(pf);

    static Random random;

    static class Template {
        String name;
        FileBuilder builder;
        List<JsonNode> variables = new ArrayList<>();
    }

    public static void main(String[] args) throws Exception {
        final int sets = Integer.parseInt(args[1]);
        final long seed = args[2].equals("random") ? System.nanoTime() : Long.parseLong(args[2]);
        random = new Random(seed);
        final JsonMapper mapper = new JsonMapper();
        final List<Template> templates = new ArrayList<>();
        for (String argument : Arrays.asList(args).subList(3, args.length)) {
            final String descriptor = argument.contains("@") ? argument.substring(0, argument.indexOf('@')) : argument;
            final ClassLoader classes = argument.contains("@") ? compiled(Path.of(argument.substring(descriptor.length() + 1))) : Builders.class.getClassLoader();
            for (Map.Entry<String, JsonNode> e : mapper.readTree(Files.readString(Path.of(descriptor))).get("templates").properties()) {
                if (!e.getValue().get("kind").asString().equals("simple")) continue;
                final Template template = new Template();
                final String name = e.getValue().get("name").asString();
                template.name = e.getKey();
                template.builder = (FileBuilder) Class.forName(e.getKey().substring(0, e.getKey().lastIndexOf('.') + 1) + Character.toUpperCase(name.charAt(0)) + name.substring(1) + "Builder", true, classes)
                        .getDeclaredConstructor(ProvFactory.class).newInstance(pf);
                template.builder.setVariableMap(VARIABLES);
                e.getValue().get("variables").forEach(template.variables::add);
                templates.add(template);
            }
        }
        System.out.println("builders: " + sets + " sets of records for each of " + templates.size() + " templates, seed " + seed);
        final StringJoiner result = new StringJoiner(",\n", "{\"variables\": " + mapper.writeValueAsString(VARIABLES) + ", \"sets\": [\n", "\n]}\n");
        int refused = 0, made = 0;
        for (int t = 0; t <= templates.size(); t++) {
            for (int i = 0; i < sets; i++) {
                final StringJoiner records = new StringJoiner(",\n  ", "[", "]");
                final List<Document> documents = new ArrayList<>();
                for (int n = 1 + random.nextInt(3); n > 0; n--) {
                    final Template template = templates.get(t < templates.size() ? t : random.nextInt(templates.size()));
                    final Object[] record = record(template, i);
                    final Map<String, Object> values = new LinkedHashMap<>();
                    for (int v = 1; v < record.length; v++) values.put(template.variables.get(v - 1).get("name").asString(), record[v]);
                    final int first = identifiers;
                    boolean refusal = false;
                    try {
                        documents.add(template.builder.make(record));
                        made++;
                    } catch (RuntimeException e) {
                        refusal = true;
                        refused++;
                    }
                    records.add("{\"template\": \"" + template.name + "\", \"first\": " + first + ", \"refused\": " + refusal + ", \"values\": " + mapper.writeValueAsString(values) + "}");
                }
                String files = "null, \"merged\": null";
                if (!documents.isEmpty()) {
                    final String direct = files(mapper, documents.get(0));
                    final IndexedDocument merged = new IndexedDocument(pf, pf.newDocument());
                    for (Document document : documents) merged.merge(document);
                    files = direct + ", \"merged\": " + files(mapper, merged.toDocument());
                }
                result.add("{\"records\": " + records + ",\n \"direct\": " + files + "}");
            }
        }
        System.out.println("builders: " + made + " documents made, " + refused + " records refused");
        Files.createDirectories(Path.of(args[0]).toAbsolutePath().getParent());
        Files.writeString(Path.of(args[0]), result.toString());
    }

    /** The classes of the sources in a directory: the compiler's own output, main code only */
    static ClassLoader compiled(Path directory) throws IOException {
        final Path classes = Files.createTempDirectory("builders");
        final List<String> command = new ArrayList<>(List.of("-nowarn", "-proc:none", "-d", classes.toString(), "-cp", System.getProperty("java.class.path")));
        try (java.util.stream.Stream<Path> files = Files.walk(directory)) {
            files.map(Path::toString).filter(file -> file.endsWith(".java") && file.contains("/main/")).forEach(command::add);
        }
        if (javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, command.toArray(new String[0])) != 0) throw new IllegalStateException("the generated Java in " + directory + " does not compile");
        return new java.net.URLClassLoader(new java.net.URL[]{classes.toUri().toURL()}, Builders.class.getClassLoader());
    }

    static <T> T one(T[] from) {
        return from[random.nextInt(from.length)];
    }

    /** The first set has full records, the second empty ones */
    static Object[] record(Template template, int set) {
        final Object[] record = new Object[template.variables.size() + 1];
        record[0] = template.name;
        for (int i = 1; i < record.length; i++) {
            if (set == 1 || set > 1 && random.nextInt(6) == 0) continue;
            final JsonNode variable = template.variables.get(i - 1);
            final boolean time = variable.get("sql_type").asString("").toLowerCase().startsWith("timestamp");
            switch (variable.get("type").asString()) {
                case "Integer": record[i] = random.nextInt(20) == 0 ? random.nextInt() : random.nextInt(9); break;
                case "Long": record[i] = random.nextInt(3) == 0 ? random.nextLong() : (long) random.nextInt(9); break;
                case "Double": record[i] = random.nextBoolean() ? DOUBLES[random.nextInt(DOUBLES.length)] : random.nextDouble() * 1000; break;
                case "Float": record[i] = random.nextBoolean() ? (float) (random.nextInt(4000) / 8.0) : random.nextFloat() * 1000; break;
                case "Boolean": record[i] = random.nextBoolean(); break;
                case "String": record[i] = time ? random.nextInt(40) == 0 && set > 1 ? "not a time" : one(TIMES)
                        : variable.get("node").asBoolean() && (set == 0 || random.nextInt(12) > 0) ? one(NAMES) : one(TEXTS); break;
                default: throw new IllegalArgumentException("no value for " + variable);
            }
        }
        return record;
    }

    static String files(JsonMapper mapper, Document document) throws IOException {
        final StringJoiner files = new StringJoiner(", ", "{", "}");
        files.add("\"jsonld\": " + written(mapper, out -> jsonld.serialiseDocument(out, document, true)));
        files.add("\"provn\": " + written(mapper, out -> provn.serialiseDocument(out, document, true)));
        files.add("\"dot\": " + written(mapper, out -> new org.openprovenance.prov.dot.ProvSerialiser(pf, "dot", 100).serialiseDocument(out, document, true)));
        return files.toString();
    }

    interface Writer {
        void write(OutputStream out) throws IOException;
    }

    static String written(JsonMapper mapper, Writer writer) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.write(out);
        return mapper.writeValueAsString(out.toString(StandardCharsets.UTF_8));
    }
}
