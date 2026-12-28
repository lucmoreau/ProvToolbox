package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.sql.CompilerSqlComposer;
import org.openprovenance.prov.template.descriptors.Descriptor;
import org.openprovenance.prov.template.descriptors.DescriptorUtils;
import org.openprovenance.prov.template.descriptors.EffectivePrivacy;
import org.openprovenance.prov.template.descriptors.NameDescriptor;
import org.openprovenance.prov.template.descriptors.TemplateBindingsSchema;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;

/**
 * RS3: the descriptor of a catalogue: what a store that is not generated from the catalogue must know of each template to record
 * its beans and to answer queries about them. One JSON document per catalogue, written beside its SQL script, as
 * {@code <sql file's name>.catalogue.json}; see docs/design/RUST-PROVENANCE-STORE-DESIGN.md, §4.2.
 *
 * <p>Every value is the one the generated Java holds: the tables of relations and successors are those of the generated builders
 * ({@code __relations}, {@code __successors}, {@code __successors2}), collected as the builders are generated; positions count the
 * variables from 1, as theirs do (0 is {@code isA}).
 */
public class CatalogueDescriptor {
    public static final int VERSION = 1;
    public static final String SUFFIX = ".catalogue.json";

    private final DescriptorUtils descriptorUtils = new DescriptorUtils();
    private final CompilerUtil compilerUtil;
    /** key, schema -> the conversion a text value goes through before it is stored (nullableTEXT, ...), or null. */
    private final BiFunction<String, TemplateBindingsSchema, String> conversion;
    private final Map<String, Map<String, Object>> templates = new TreeMap<>();

    public CatalogueDescriptor(CompilerUtil compilerUtil, BiFunction<String, TemplateBindingsSchema, String> conversion) {
        this.compilerUtil = compilerUtil;
        this.conversion = conversion;
    }

    /** A simple template: its variables, in the order of its record, and its tables of relations and successors. */
    public void simple(String name, String fullyQualifiedName, String outputsClass, TemplateBindingsSchema schema,
                       Map<String, Map<String, int[]>> relations, Map<Integer, int[]> successors, Map<Integer, List<Integer>> typedSuccessors) {
        Map<String, List<Descriptor>> var = schema.getVar();
        List<Map<String, Object>> variables = new ArrayList<>();
        List<Integer> nodes = new ArrayList<>();
        String semanticType = null;
        int position = 0;
        for (String key : descriptorUtils.fieldNames(schema)) {
            position++;
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("name", key);
            v.put("sql", CompilerSQL.sqlify(key));
            v.put("input", descriptorUtils.isInput(key, schema));
            v.put("output", descriptorUtils.isOutput(key, schema));
            boolean node = var.get(key).get(0) instanceof NameDescriptor;
            v.put("node", node);
            if (node) nodes.add(position);
            v.put("type", compilerUtil.getJavaTypeForDeclaredType(var, key).getSimpleName());
            v.put("sql_type", CompilerSqlComposer.getTheSqlType(compilerUtil, key, schema, var));
            v.put("conversion", conversion.apply(key, schema));
            v.put("table", descriptorUtils.getSqlTable(key, schema).orElse(null));
            v.put("stored", descriptorUtils.keeps(key, schema, EffectivePrivacy.Place.STORE));
            v.put("logged", descriptorUtils.keeps(key, schema, EffectivePrivacy.Place.LOG));
            v.put("unique", descriptorUtils.isUnique(key, schema).orElse(false));
            v.put("privacy", descriptorUtils.getPrivacy(key, schema).map(p -> p.isPseudonym() ? "pseudonym" : "transient").orElse(null));
            v.put("compulsory", descriptorUtils.isCompulsoryInput(key, schema));
            variables.add(v);
            if (descriptorUtils.isSemanticType(key, schema)) semanticType = key;
        }
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("name", name);
        t.put("kind", "simple");
        t.put("outputs_class", outputsClass);
        t.put("variables", variables);
        t.put("nodes", nodes);
        t.put("semantic_type", semanticType);
        t.put("relations", sortedRelations(relations));
        t.put("successors", sortedArrays(successors));
        t.put("typed_successors", typedSuccessors == null ? new TreeMap<>() : new TreeMap<>(typedSuccessors));
        templates.put(fullyQualifiedName, t);
    }

    /** A composite: the template of its elements, the variables whose ids its elements share, and the table that links it to them. */
    public void composite(String name, String fullyQualifiedName, String outputsClass, String consistsOf, List<String> sharing, String linker) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("name", name);
        t.put("kind", "composite");
        t.put("outputs_class", outputsClass);
        t.put("consists_of", consistsOf);
        t.put("sharing", sharing == null ? List.of() : sharing);
        t.put("linker", linker);
        templates.put(fullyQualifiedName, t);
    }

    private static Map<String, Map<String, int[]>> sortedRelations(Map<String, Map<String, int[]>> relations) {
        Map<String, Map<String, int[]>> sorted = new TreeMap<>();
        if (relations != null) relations.forEach((kind, byLabel) -> sorted.put(kind, new TreeMap<>(byLabel)));
        return sorted;
    }

    private static Map<Integer, int[]> sortedArrays(Map<Integer, int[]> table) {
        return table == null ? new TreeMap<>() : new TreeMap<>(table);
    }

    /**
     * The Java class of the bean of outputs of a template, which the answer to a composite names for its elements ({@code consistsOf});
     * null for a catalogue without {@code integrator}, which has no such bean.
     */
    public String outputsClass(TemplatesProjectConfiguration configs, org.openprovenance.prov.template.compiler.configuration.Locations locations, String name, String fullyQualifiedName) {
        if (!configs.integrator) return null;
        return locations.getBeansPackage(fullyQualifiedName, org.openprovenance.prov.template.compiler.common.BeanDirection.OUTPUTS)
                + "." + compilerUtil.beanNameClass(name, org.openprovenance.prov.template.compiler.common.BeanDirection.OUTPUTS);
    }

    public Map<String, Object> toMap(TemplatesProjectConfiguration configs) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("descriptor_version", VERSION);
        d.put("name", configs.name);
        d.put("root_package", configs.root_package);
        d.put("sql_file", configs.sqlFile);
        d.put("search", configs.search == null ? List.of() : configs.search);
        d.put("base_relations", configs.sqlTables == null ? List.of() : new ArrayList<>(configs.sqlTables.keySet()));
        d.put("templates", templates);
        return d;
    }

    public String toJson(TemplatesProjectConfiguration configs) {
        ObjectMapper om = JsonMapper.builderWithJackson2Defaults().enable(SerializationFeature.INDENT_OUTPUT).build();
        return om.writeValueAsString(toMap(configs)) + "\n";
    }

    /** The file's name for a SQL script's name: {@code x.sql} gives {@code x.catalogue.json}. */
    public static String fileName(String sqlFile) {
        return (sqlFile.endsWith(".sql") ? sqlFile.substring(0, sqlFile.length() - 4) : sqlFile) + SUFFIX;
    }

    public Path write(TemplatesProjectConfiguration configs, String directory) {
        try {
            Path dir = Files.createDirectories(Path.of(directory));
            Path file = dir.resolve(fileName(configs.sqlFile));
            Files.writeString(file, toJson(configs));
            return file;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The names of the files written in the Rust sources: the descriptor, and the module that embeds it. */
    public static final String RUST_JSON = "catalogue.json", RUST_MODULE = "catalogue.rs", RUST_SQL = "catalogue.sql";
    /** The cargo feature under which the generated crate implements the store's trait for its beans, and the crate that defines the trait. */
    public static final String STORE_FEATURE = "store", STORE_API_CRATE = "provstore-api";

    /**
     * The descriptor in the Rust sources: {@code catalogue.json}, and the module {@code catalogue}, which embeds it as
     * {@code DESCRIPTOR} and, under the cargo feature {@code store}, links each bean of inputs to its bean of outputs and to its
     * template ({@code impl TemplateInput}), so that a store can take the one and answer the other. The beans of inputs and outputs
     * exist when the catalogue has {@code integrator}; without it the module has the descriptor only.
     * The catalogue's SQL script, when there is one, is copied beside them and embedded as {@code SQL}: a program that has the crate
     * can install the catalogue in a database without another file.
     * @param sqlScript the SQL script that the compiler wrote for the catalogue, or null
     */
    public void writeRust(TemplatesProjectConfiguration configs, org.openprovenance.prov.template.compiler.configuration.Locations locations, String rustDir, Path sqlScript) {
        StringBuilder sb = new StringBuilder();
        sb.append("// Generated by ProvToolbox (").append(getClass().getName()).append("). Do not edit.\n\n");
        sb.append("/// The descriptor of this catalogue, in JSON: what a store must know of each template to record its beans and answer queries about them.\n");
        sb.append("pub const DESCRIPTOR: &str = include_str!(\"").append(RUST_JSON).append("\");\n");
        boolean withSql = sqlScript != null && Files.isRegularFile(sqlScript);
        if (withSql) {
            sb.append("\n/// The SQL script of this catalogue: its tables, types and insert functions. A store installs it.\n");
            sb.append("pub const SQL: &str = include_str!(\"").append(RUST_SQL).append("\");\n");
        }
        if (configs.integrator) {
            org.openprovenance.prov.template.compiler.common.BeanDirection in = org.openprovenance.prov.template.compiler.common.BeanDirection.INPUTS,
                    out = org.openprovenance.prov.template.compiler.common.BeanDirection.OUTPUTS;
            String processor = org.openprovenance.prov.template.compiler.past.emitter.Rust.rustPath(
                    locations.getFilePackage(configs.name, org.openprovenance.prov.template.compiler.common.Constants.INPUT_OUTPUT_PROCESSOR),
                    org.openprovenance.prov.template.compiler.common.Constants.INPUT_OUTPUT_PROCESSOR);
            StringBuilder impls = new StringBuilder(), methods = new StringBuilder();
            for (Map.Entry<String, Map<String, Object>> e : templates.entrySet()) {
                String name = (String) e.getValue().get("name");
                String inputsClass = compilerUtil.beanNameClass(name, in);
                String inputs = org.openprovenance.prov.template.compiler.past.emitter.Rust.rustPath(locations.getBeansPackage(e.getKey(), in), inputsClass);
                String outputs = org.openprovenance.prov.template.compiler.past.emitter.Rust.rustPath(locations.getBeansPackage(e.getKey(), out), compilerUtil.beanNameClass(name, out));
                impls.append("\n    impl TemplateInput for ").append(inputs).append(" {\n")
                     .append("        type Outputs = ").append(outputs).append(";\n")
                     .append("        const TEMPLATE: &'static str = \"").append(e.getKey()).append("\";\n    }\n");
                methods.append("\n        fn ").append(org.openprovenance.prov.template.compiler.past.emitter.Rust.processMethodName(inputsClass))
                       .append("(&mut self, bean: &").append(inputs).append(") -> Result<").append(outputs).append(", BoxError> {\n")
                       .append("            provstore_api::record(&mut self.0, bean)\n        }\n");
            }
            sb.append("\n/// The link from this catalogue's beans to a store, under the cargo feature `").append(STORE_FEATURE).append("`.\n");
            sb.append("#[cfg(feature = \"").append(STORE_FEATURE).append("\")]\npub mod store {\n    use provstore_api::{BoxError, Recorder, TemplateInput};\n");
            sb.append("\n    // Each bean of inputs names its template and its bean of outputs: a store takes the one and answers the other.\n");
            sb.append(impls);
            sb.append("\n    /// A store, as this catalogue's `InputOutputProcessor`: each bean is recorded, and its outputs answered.\n");
            sb.append("    /// For the code written against that trait; a failure of the store is the method's error.\n");
            sb.append("    pub struct StoreProcessor<R: Recorder>(pub R);\n");
            sb.append("\n    impl<R: Recorder> ").append(processor).append(" for StoreProcessor<R> {");
            sb.append(methods);
            sb.append("    }\n}\n");
        }
        try {
            Path dir = Files.createDirectories(Path.of(rustDir));
            Files.writeString(dir.resolve(RUST_JSON), toJson(configs));
            if (withSql) Files.copy(sqlScript, dir.resolve(RUST_SQL), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(dir.resolve(RUST_MODULE), sb.toString());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public boolean isEmpty() {
        return templates.isEmpty();
    }
}
