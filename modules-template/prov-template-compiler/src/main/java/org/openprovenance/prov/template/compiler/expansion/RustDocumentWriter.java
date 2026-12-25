package org.openprovenance.prov.template.compiler.expansion;

import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.template.compiler.common.Constants;
import org.openprovenance.prov.template.compiler.past.*;
import org.openprovenance.prov.template.compiler.past.emitter.Rust;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.compiler.past.type.TypeName;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * DR5: the builder of a template's documents, in Rust: the methods {@code make} and {@code generator} that {@link CompilerExpansionBuilder} describes
 * for Java, written over the crate {@code prov-model}. It is not the general emitter ({@link Rust}): ownership, absent values and errors
 * are settled by the crate and by the ten or so forms of statement that these two methods use. Any other form is refused, so that a
 * new one cannot be lost in silence.
 */
public class RustDocumentWriter {

    /** The methods of the factory: their names in Rust, and what each argument is: n, a name; l, a list of names; t, a time; a, the attributes. */
    private static final Map<String, String[]> FACTORY = Map.ofEntries(
            Map.entry("newEntity", new String[]{"new_entity", "na"}),
            Map.entry("newActivity", new String[]{"new_activity", "ntta"}),
            Map.entry("newAgent", new String[]{"new_agent", "na"}),
            Map.entry("newUsed", new String[]{"new_used", "nnnta"}),
            Map.entry("newWasGeneratedBy", new String[]{"new_was_generated_by", "nnnta"}),
            Map.entry("newWasInvalidatedBy", new String[]{"new_was_invalidated_by", "nnnta"}),
            Map.entry("newWasDerivedFrom", new String[]{"new_was_derived_from", "nnnnnna"}),
            Map.entry("newWasAssociatedWith", new String[]{"new_was_associated_with", "nnnna"}),
            Map.entry("newWasAttributedTo", new String[]{"new_was_attributed_to", "nnna"}),
            Map.entry("newActedOnBehalfOf", new String[]{"new_acted_on_behalf_of", "nnnna"}),
            Map.entry("newWasInfluencedBy", new String[]{"new_was_influenced_by", "nnna"}),
            Map.entry("newSpecializationOf", new String[]{"new_specialization_of", "nn"}),
            Map.entry("newQualifiedSpecializationOf", new String[]{"new_qualified_specialization_of", "nnna"}),
            Map.entry("newAlternateOf", new String[]{"new_alternate_of", "nn"}),
            Map.entry("newHadMember", new String[]{"new_had_member", "nn"}),
            Map.entry("newQualifiedHadMember", new String[]{"new_qualified_had_member", "nnla"}));

    private static final Set<String> KEYWORDS = Set.of("as", "break", "const", "continue", "crate", "else", "enum", "extern", "false", "fn", "for", "if", "impl", "in", "let", "loop", "match", "mod",
            "move", "mut", "pub", "ref", "return", "self", "Self", "static", "struct", "super", "trait", "true", "type", "unsafe", "use", "where", "while", "async", "await", "dyn", "abstract", "become",
            "box", "do", "final", "gen", "macro", "override", "priv", "try", "typeof", "unsized", "virtual", "yield", "_");
    /** The names that the generated methods use for themselves, and the types and modules in their scope. */
    private static final Set<String> OWN = Set.of("cx", "pf", "ns", "document", "attrs", "value", "values", "bean", "element", "documents", "prov_model", "crate", "serde_json",
            "String", "Vec", "Option", "Some", "None", "Ok", "Err", "Result", "Context", "Datum", "Document", "DocumentError", "Factory", "QualifiedName");

    private final String templateName;
    private final String packageName;
    private final String beanClass;
    private final Map<String, QualifiedName> names = new TreeMap<>();
    private final Method make;
    private final Method generator;

    /** The Rust name of each variable of the method being written. */
    private Map<String, String> locals;
    private Set<String> taken;
    private StringBuilder out;

    /**
     * @param vmap      the names written in the template, with the variables that hold them in {@code generator}
     * @param make      {@code make}, with a parameter for each variable of the template
     * @param generator {@code generator}, which holds the statements of the template
     */
    public RustDocumentWriter(String templateName, String packageName, String beanClass, Map<QualifiedName, String> vmap, Method make, Method generator) {
        this.templateName = templateName;
        this.packageName = packageName;
        this.beanClass = beanClass;
        this.make = make;
        this.generator = generator;
        vmap.forEach((name, variable) -> names.put(variable, name));
    }

    /** The name of the class: {@code Plead_transformingDocument} for {@code plead_transforming}. */
    public static String className(String beanClass) {
        return (beanClass.endsWith("Bean") ? beanClass.substring(0, beanClass.length() - 4) : beanClass) + "Document";
    }

    /** The path in Rust of the builder of the documents of a template, from the package and the class of its bean. */
    public static String rustPath(String packageName, String beanClass) {
        return Rust.rustPath(packageName, className(beanClass));
    }

    /** The name of the module of all the documents of a catalogue, at the root of its crate. */
    public static final String CATALOGUE_MODULE = "documents";

    /**
     * Writes the module {@code documents} of a catalogue: {@code CatalogueDocuments}, by which a service asks for the document of a record of any template.
     * @param builders the path in Rust of each builder, by the full name of its template
     */
    public static void writeCatalogue(String rustDir, SortedMap<String, String> builders) {
        StringBuilder sb = new StringBuilder("// Generated by ProvToolbox (" + RustDocumentWriter.class.getName() + "). Do not edit.\n\n")
                .append("use prov_model::documents::{DocumentError, Documents, Values};\nuse prov_model::{Context, Document, QualifiedName};\n\n")
                .append("/// The PROV documents of the records of this catalogue. A composite has none of its own: its documents are those of its elements.\n")
                .append("#[derive(Clone, Copy, Debug, Default)]\npub struct CatalogueDocuments;\n\nimpl Documents for CatalogueDocuments {\n")
                .append("    fn document(&self, template: &str, values: &Values, cx: &Context) -> Result<Document, DocumentError> {\n        match template {\n");
        builders.forEach((template, path) -> sb.append("            ").append(text(template)).append(" => ").append(path).append("::from_values(cx, values),\n"));
        sb.append("            _ => Err(DocumentError::UnknownTemplate),\n        }\n    }\n\n")
          .append("    fn name(&self, template: &str, values: &Values, variable: &str, cx: &Context) -> Result<Option<QualifiedName>, DocumentError> {\n        match template {\n");
        builders.forEach((template, path) -> sb.append("            ").append(text(template)).append(" => ").append(path).append("::name(cx, values, variable),\n"));
        sb.append("            _ => Err(DocumentError::UnknownTemplate),\n        }\n    }\n}\n");
        try {
            Files.writeString(Files.createDirectories(Path.of(rustDir)).resolve(CATALOGUE_MODULE + ".rs"), sb.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes the file in the Rust sources, beside the bean. */
    public boolean write(String rustDir) {
        try {
            Path dir = Files.createDirectories(Path.of(rustDir, packageName.split("\\.")));
            Files.writeString(dir.resolve(Rust.moduleName(className(beanClass)) + ".rs"), toRust());
            return true;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String toRust() {
        out = new StringBuilder();
        String type = Rust.typeName(className(beanClass)), bean = Rust.typeName(beanClass);
        out.append("// Generated by ProvToolbox for the template ").append(templateName).append(" (").append(getClass().getName()).append("). Do not edit.\n\n")
           .append("#![allow(unused_variables, non_snake_case, unused_imports, clippy::too_many_arguments, clippy::vec_init_then_push)]\n\n")
           .append("use ").append(Rust.rustPath(packageName, beanClass)).append(";\n")
           .append("use prov_model::{documents, Context, Datum, Document, DocumentError, Factory, Namespace, QualifiedName};\n\n")
           .append("/// The PROV documents of the template ").append(templateName).append(": the template, with the values of a record in the place of its variables.\n")
           .append("pub struct ").append(type).append(";\n\n")
           .append("impl ").append(type).append(" {\n");
        writeMake();
        writeFromBean(bean);
        writeFromValues();
        writeName();
        writeGenerator();
        return out.append("}\n").toString();
    }

    // ---- make

    private void writeMake() {
        begin(make);
        out.append("    /// The document of the values of a record, in the order of the template's variables. A value that is absent leaves out what depends on it.\n")
           .append("    pub fn make(cx: &Context");
        for (Parameter p : make.parameters) out.append(", ").append(locals.get(p.name)).append(": Option<").append(argumentType(p.type)).append(">");
        out.append(") -> Result<Document, DocumentError> {\n");
        Map<String, TypeName> types = make.parameters.stream().collect(Collectors.toMap(p -> p.name, p -> p.type));
        Map<String, String> made = new HashMap<>();   // the variables that make defines, as arguments of generator
        boolean registers = make.body.stream().anyMatch(s -> call(s, "register") != null);
        StringBuilder registrations = new StringBuilder();
        namespaced = registers || make.body.stream().anyMatch(s -> s instanceof Definition && ((Definition) s).value instanceof IfExpression);
        if (namespaced) out.append("        let ns = Self::namespace(cx);\n");
        for (Statement s : make.body) {
            MethodCall register = call(s, "register");
            if (register != null) {
                MethodCall replace = (MethodCall) register.arguments.get(1);
                registrations.append("        ns.register(Some(").append(text(string(register.arguments.get(0)))).append("), &cx.substitute(").append(text(string(replace.arguments.get(0)))).append("));\n");
            } else if (s instanceof Definition) {
                Definition d = (Definition) s;
                String name = variable(d.leftHandExpression);
                if (name.equals("__C_document") || name.equals(Constants.C_NS) || name.equals("subst")) continue;
                if (isNull(d.value)) {
                    made.put(name, "None");
                } else if (d.value instanceof IfExpression) {
                    IfExpression choice = (IfExpression) d.value;
                    String key = variable(((BinaryOp) choice.condition).left);
                    String local = allocate(key + "_name");
                    String parsed = parsed((MethodCall) choice.elseExpression, key, types.get(key));
                    out.append("        let ").append(local).append(" = documents::named(").append(text(key)).append(", ").append(locals.get(key)).append(", |value| ").append(parsed).append(")?;\n");
                    parsers.put(key, parsed);
                    made.put(name, name.startsWith("__att_") ? local + ".map(Datum::Name)" : local);
                } else throw unknown(s);
            } else if (s instanceof Assignment) {
                MethodCall call = (MethodCall) ((Assignment) s).value;
                List<String> arguments = new ArrayList<>(List.of("cx"));
                for (Expression e : call.arguments) {
                    if (isNull(e)) arguments.add("None");
                    else if (made.containsKey(variable(e))) arguments.add(made.get(variable(e)));
                    else arguments.add(locals.get(variable(e)) + ".map(Datum::from)");
                }
                out.append("        Self::generator(").append(String.join(", ", arguments)).append(")\n");
            } else if (!(s instanceof Return || s instanceof Comment)) throw unknown(s);
        }
        out.append("    }\n\n");
        if (namespaced) {
            out.append("    fn namespace(cx: &Context) -> Namespace {\n        let ").append(registers ? "mut " : "").append("ns = Factory.new_namespace();\n").append(registrations).append("        ns\n    }\n\n");
        }
    }

    /** The variables that name a node, and how the name is made of the value: {@code ns.parse(…)}. */
    private final Map<String, String> parsers = new LinkedHashMap<>();
    private boolean namespaced;

    private void writeName() {
        out.append("    /// The name that a variable gives to a node, from the values of a record; an error if the variable names none.\n")
           .append("    pub fn name(cx: &Context, values: &documents::Values, variable: &str) -> Result<Option<QualifiedName>, DocumentError> {\n");
        if (!parsers.isEmpty()) out.append("        let ns = Self::namespace(cx);\n");
        out.append("        match variable {\n");
        for (Parameter p : make.parameters) {
            if (!parsers.containsKey(p.name)) continue;
            boolean string = p.type.equals(ClassName.STRING);
            out.append("            ").append(text(p.name)).append(" => documents::named(variable, documents::value::<").append(string ? "String" : argumentType(p.type)).append(">(values, variable)?")
               .append(string ? ".as_deref()" : "").append(", |value| ").append(parsers.get(p.name)).append("),\n");
        }
        out.append("            _ => Err(DocumentError::NotAName(variable.to_string())),\n        }\n    }\n\n");
    }

    /** {@code ns.stringToQualifiedName("file:" + file, pf[, false])} */
    private String parsed(MethodCall call, String key, TypeName type) {
        Expression pattern = call.arguments.get(0);
        List<Expression> parts = pattern instanceof MethodCall ? ((MethodCall) pattern).arguments : List.of(pattern);
        StringBuilder format = new StringBuilder();
        boolean uses = false;
        for (Expression part : parts) {
            if (part instanceof Constant) format.append(quoted(string(part)).replace("{", "{{").replace("}", "}}"));
            else {
                format.append("{}");
                uses = true;
            }
        }
        String value = type.equals(ClassName.FLOAT) || type.equals(ClassName.DOUBLE) ? "Datum::from(value).text()" : "value";   // Java's notation of a number
        int times = (int) parts.stream().filter(p -> !(p instanceof Constant)).count();
        String name = !uses ? text(string(parts.get(0)))
                : format.toString().equals("{}") && type.equals(ClassName.STRING) ? "value"
                : "&format!(\"" + format + "\"" + (", " + value).repeat(times) + ")";
        return "ns." + (call.arguments.size() == 3 ? "parse_unescaped" : "parse") + "(" + name + ")";
    }

    private void writeFromBean(String bean) {
        out.append("    /// The document of a record, from its bean.\n    pub fn from_bean(cx: &Context, bean: &").append(bean).append(") -> Result<Document, DocumentError> {\n        Self::make(cx");
        for (Parameter p : make.parameters) out.append(", bean.").append(Rust.fieldName(p.name)).append(p.type.equals(ClassName.STRING) ? ".as_deref()" : "");
        out.append(")\n    }\n\n");
    }

    private void writeFromValues() {
        out.append("    /// The document of a record, from its values by the names of the variables, as a store reads them.\n")
           .append("    pub fn from_values(cx: &Context, values: &documents::Values) -> Result<Document, DocumentError> {\n        Self::make(cx");
        for (Parameter p : make.parameters) {
            boolean string = p.type.equals(ClassName.STRING);
            out.append(", documents::value").append(string ? "::<String>" : "").append("(values, ").append(text(p.name)).append(")?").append(string ? ".as_deref()" : "");
        }
        out.append(")\n    }\n\n");
    }

    // ---- generator

    private void writeGenerator() {
        begin(generator);
        out.append("    fn generator(cx: &Context");
        for (Parameter p : generator.parameters) out.append(", ").append(locals.get(p.name)).append(": Option<").append(p.type.equals(ClassName.OBJECT) ? "Datum" : "QualifiedName").append(">");
        out.append(") -> Result<Document, DocumentError> {\n        let pf = Factory;\n");
        Map<String, TypeName> types = generator.parameters.stream().collect(Collectors.toMap(p -> p.name, p -> p.type));
        StringBuilder head = out;
        out = new StringBuilder();
        String open = null;    // the bundle being filled: added to the document when its last statement is
        List<Statement> body = generator.body;
        for (int i = 0; i < body.size(); i++) {
            Statement s = body.get(i);
            if (s instanceof Comment) {   // where the Java was written, and what the statements say of themselves
                if (((Comment) s).format.startsWith("Warning")) out.append("        // ").append(((Comment) s).format.replace("\n", " ")).append("\n");
            } else if (s instanceof Return) {
                out.append("        Ok(document)\n");
            } else if (s instanceof Definition) {
                Definition d = (Definition) s;
                String name = variable(d.leftHandExpression);
                if (name.equals("nullqn") || name.equals("attrs")) continue;
                if (name.equals("__C_document")) {
                    out.append("        let mut document = pf.new_document();\n");
                } else if (call(d.value, "newNamedBundle") != null) {
                    open = close(open);
                    String id = variable(((MethodCall) d.value).arguments.get(0));
                    open = allocate(id + "_bundle");
                    locals.put(name, open);
                    out.append("        let mut ").append(open).append(" = pf.new_named_bundle(documents::given(").append(text(id)).append(", ").append(locals.get(id)).append(".as_ref())?, pf.new_namespace(), Vec::new());\n");
                } else throw unknown(s);
            } else if (s instanceof Assignment) {   // attrs = new LinkedList<>()
                if (!"attrs".equals(variable(((Assignment) s).leftHandExpression))) throw unknown(s);
                int next = i + 1;
                while (body.get(next) instanceof Comment) next++;
                boolean filled = adding(body.get(next), "attrs");
                if (!filled && !takesAttributes(body.get(next))) continue;   // only a condition: the statement has no attributes
                out.append("        let ").append(filled ? "mut " : "").append("attrs = Vec::new();\n");
            } else if (s instanceof IfStatement) {
                IfStatement choice = (IfStatement) s;
                if (choice.thenBlock.size() != 1 || !choice.elseBlock.isEmpty()) throw unknown(s);
                Statement then = choice.thenBlock.get(0);
                if (then instanceof Assignment) {   // if (view==null) view=getUUIDQualifiedName2(pf)
                    if (call(((Assignment) then).value, "getUUIDQualifiedName2") == null) throw unknown(s);
                    String local = locals.get(variable(((Assignment) then).leftHandExpression));
                    out.append("        let ").append(local).append(" = ").append(local).append(".or_else(|| Some(cx.new_uuid()));\n");
                } else if (adding(then, "attrs")) {
                    writeOptionalAttribute((MethodCall) then, types);
                } else {
                    if (inDocument(then)) open = close(open);
                    String condition = condition(choice.condition);
                    out.append("        if ").append(condition).append(" {\n    ");
                    writeStatement((MethodCall) then);
                    out.append("        }\n");
                }
            } else if (s instanceof MethodCall) {
                MethodCall call = (MethodCall) s;
                if (call.methodName.equals("updateNamespaces")) {
                    open = close(open);
                    out.append("        document.update_namespaces();\n");
                } else if (adding(s, "attrs")) {
                    MethodCall attribute = (MethodCall) call.arguments.get(0);
                    Expression value = attribute.arguments.get(1);
                    out.append("        attrs.push(pf.new_attribute(").append(name(attribute.arguments.get(0))).append(", ")
                       .append(value instanceof Constant ? text(string(value)) : name(value)).append(", Some(").append(name(attribute.arguments.get(2))).append(")));\n");
                } else if (inDocument(s) && call.arguments.get(0) instanceof Variable) {
                    // the bundle, which Java adds before it is filled
                } else {
                    if (inDocument(s)) open = close(open);
                    writeStatement(call);
                }
            } else throw unknown(s);
        }
        StringBuilder statements = out;
        out = head;
        for (Map.Entry<String, QualifiedName> e : names.entrySet()) {
            if (!used.contains(e.getKey())) continue;
            QualifiedName q = e.getValue();
            out.append("        let ").append(local(e.getKey())).append(" = pf.new_qualified_name(").append(text(q.getNamespaceURI())).append(", ").append(text(q.getLocalPart())).append(", ")
               .append(q.getPrefix() == null ? "None" : "Some(" + text(q.getPrefix()) + ")").append(");\n");
        }
        out.append(statements).append("    }\n");
    }

    /** The names of the template that the statements use. */
    private final Set<String> used = new HashSet<>();

    private String name(Expression e) {
        String variable = variable(e);
        if (!names.containsKey(variable)) throw unknown(e);
        used.add(variable);
        return local(variable) + ".clone()";
    }

    private String local(String variable) {
        return locals.computeIfAbsent(variable, v -> allocate(v.replaceFirst("^_Q_", "q_")));
    }

    private String close(String bundle) {
        if (bundle != null) out.append("        document.add(").append(bundle).append(");\n");
        return null;
    }

    /** {@code if (x!=null) attrs.add(pf.newAttribute(name, x, vc.getXsdType(x)))}; the name may be a variable too */
    private void writeOptionalAttribute(MethodCall add, Map<String, TypeName> types) {
        MethodCall attribute = (MethodCall) add.arguments.get(0);
        Expression element = attribute.arguments.get(0);
        String key = variable(attribute.arguments.get(1)), value = locals.get(key);
        if (value == null || call(attribute.arguments.get(2), "getXsdType") == null) throw unknown(add);
        if (element instanceof CastExpression) {
            String variable = variable(((CastExpression) element).expression), local = locals.get(variable);
            if (local == null) throw unknown(add);
            String found = types.get(variable).equals(ClassName.OBJECT) ? "documents::name(" + text(variable) + ", element)?" : "element.clone()";
            out.append("        if let (Some(element), Some(value)) = (&").append(local).append(", &").append(value).append(") {\n            attrs.push(pf.new_attribute(").append(found).append(", value.clone(), None));\n        }\n");
        } else {
            out.append("        if let Some(value) = &").append(value).append(" {\n            attrs.push(pf.new_attribute(").append(name(element)).append(", value.clone(), None));\n        }\n");
        }
    }

    /** {@code target.add(pf.newXXX(…))} */
    private void writeStatement(MethodCall add) {
        MethodCall made = (MethodCall) add.arguments.get(0);
        String[] method = FACTORY.get(made.methodName);
        if (method == null || !add.methodName.equals("add")) throw unknown(add);
        List<String> arguments = new ArrayList<>();
        for (int i = 0; i < method[1].length(); i++) {
            Expression e = i < made.arguments.size() ? made.arguments.get(i) : null;   // Java's shorter forms leave out the last arguments
            boolean absent = e == null || isNull(e) || e instanceof Variable && ((Variable) e).name.equals("nullqn");
            switch (method[1].charAt(i)) {
                case 'n' -> arguments.add(absent ? "None" : reference(e));
                case 'l' -> arguments.add("&[" + reference(((MethodCall) e).arguments.get(0)) + "]");
                case 't' -> arguments.add(absent ? "None" : time((IfExpression) e));
                default -> {
                    if (!absent && !variable(e).equals("attrs")) throw unknown(e);
                    arguments.add(absent ? "Vec::new()" : "attrs");
                }
            }
        }
        String statement = "pf." + method[0] + "(" + String.join(", ", arguments) + ")?";
        out.append("        ").append(inDocument(add) ? "document.add(" : locals.get(variable(((MethodCall) add.object).object)) + ".statements.push(").append(statement).append(");\n");
    }

    private String reference(Expression e) {
        String local = locals.get(variable(e));
        if (local == null) throw unknown(e);
        return local + ".as_ref()";
    }

    /** {@code (x==null)?null:pf.newISOTime(x.toString())} */
    private String time(IfExpression e) {
        String key = variable(((BinaryOp) e.condition).left);
        if (call(e.elseExpression, "newISOTime") == null) throw unknown(e);
        return "documents::time(" + text(key) + ", " + locals.get(key) + ".as_ref())?";
    }

    private String condition(Expression e) {
        String result = simplified(e);
        return result == null ? "false" : result.startsWith("(") && result.endsWith(")") ? result.substring(1, result.length() - 1) : result;
    }

    /** The condition in Rust, or null when it is always false: a name that the template does not give. */
    private String simplified(Expression e) {
        if (e instanceof MethodCall && ((MethodCall) e).methodName.equals("toBoolean")) {
            String key = variable(((MethodCall) e).arguments.get(0));
            return "documents::is_true(" + text(key) + ", " + locals.get(key) + ".as_ref())?";
        }
        if (!(e instanceof BinaryOp)) throw unknown(e);
        BinaryOp op = (BinaryOp) e;
        switch (op.op) {
            case "!=": {
                String key = variable(op.left);
                if (key.equals("nullqn")) return null;
                if (!isNull(op.right) || !locals.containsKey(key)) throw unknown(e);
                return locals.get(key) + ".is_some()";
            }
            case "&&": {
                String left = simplified(op.left), right = simplified(op.right);
                return left == null || right == null ? null : "(" + left + " && " + right + ")";
            }
            case "||": {
                String left = simplified(op.left), right = simplified(op.right);
                return left == null ? right : right == null ? left : "(" + left + " || " + right + ")";
            }
            default: throw unknown(e);
        }
    }

    // ---- the forms

    private void begin(Method method) {
        locals = new HashMap<>();
        taken = new HashSet<>(OWN);
        for (Parameter p : method.parameters) locals.put(p.name, allocate(p.name));
    }

    /** A name that is free in the method being written: the variable's own, unless Rust or the method has it. */
    private String allocate(String name) {
        String free = name.replaceAll("[^\\p{L}\\p{N}_]", "_");
        while (KEYWORDS.contains(free) || !taken.add(free)) free = free + "_";
        return free;
    }

    /** {@code attrs.add(…)} */
    private static boolean adding(Statement s, String variable) {
        if (s instanceof IfStatement && ((IfStatement) s).thenBlock.size() == 1) return adding(((IfStatement) s).thenBlock.get(0), variable);
        if (!(s instanceof MethodCall)) return false;
        MethodCall call = (MethodCall) s;
        return call.methodName != null && call.methodName.equals("add") && call.object instanceof Variable && ((Variable) call.object).name.equals(variable);
    }

    /** Whether a statement that is added has the attributes among its arguments. */
    private static boolean takesAttributes(Statement s) {
        Statement added = s instanceof IfStatement ? ((IfStatement) s).thenBlock.get(0) : s;
        if (!(added instanceof MethodCall) || ((MethodCall) added).arguments.isEmpty() || !(((MethodCall) added).arguments.get(0) instanceof MethodCall)) return false;
        return ((MethodCall) ((MethodCall) added).arguments.get(0)).arguments.stream().anyMatch(e -> e instanceof Variable && ((Variable) e).name.equals("attrs"));
    }

    /** {@code __C_document.getStatementOrBundle().add(…)} */
    private static boolean inDocument(Statement s) {
        MethodCall call = (MethodCall) s;
        return call.object instanceof MethodCall && ((MethodCall) call.object).object instanceof Variable && ((Variable) ((MethodCall) call.object).object).name.equals("__C_document");
    }

    private static MethodCall call(Object e, String method) {
        return e instanceof MethodCall && method.equals(((MethodCall) e).methodName) ? (MethodCall) e : null;
    }

    private static boolean isNull(Expression e) {
        return e instanceof Constant && ((Constant) e).constantType == Constant.ConstantType.NULL;
    }

    private static String variable(Expression e) {
        if (!(e instanceof Variable)) throw unknown(e);
        return ((Variable) e).name;
    }

    private static String string(Expression e) {
        if (!(e instanceof Constant)) throw unknown(e);
        return String.valueOf(((Constant) e).value);
    }

    private static UnsupportedOperationException unknown(Object form) {
        return new UnsupportedOperationException("no Rust is written for this form of a template's builder: " + form);
    }

    private static String argumentType(TypeName type) {
        if (type.equals(ClassName.INTEGER)) return "i32";
        if (type.equals(ClassName.LONG)) return "i64";
        if (type.equals(ClassName.FLOAT)) return "f32";
        if (type.equals(ClassName.DOUBLE)) return "f64";
        if (type.equals(ClassName.BOOLEAN)) return "bool";
        if (type.equals(ClassName.STRING)) return "&str";
        throw new UnsupportedOperationException("no Rust type for a variable of type " + type);
    }

    private static String text(String s) {
        return "\"" + quoted(s) + "\"";
    }

    private static String quoted(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(c -> {
            if (c == '"' || c == '\\') sb.append('\\').appendCodePoint(c);
            else if (c == '\n') sb.append("\\n");
            else if (c < 32 || c == 127 || Character.getType(c) == Character.FORMAT) sb.append(String.format("\\u{%x}", c));
            else sb.appendCodePoint(c);
        });
        return sb.toString();
    }
}
