package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.template.compiler.configuration.CompositeTemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.FlowTemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.SimpleTemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.SubtypeTemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.TemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.compiler.past.type.TypeName;
import org.openprovenance.prov.template.descriptors.*;

import java.util.*;

import static org.openprovenance.prov.template.compiler.ConfigProcessor.descriptorUtils;

/**
 * T36 part E (design §13): a {@code flow} entry, read and checked, as the generator and the descriptions share it. {@link #resolve}
 * refuses a declaration that does not account for every input exactly once (§13.2, §13.4); what it returns is the list of
 * {@link Item}s, one per assignment, each with its kind and its origin, which {@link CompilerFlow} writes as PAST, the documentation
 * writes as a table and the Turtle writes as terms: the table says what the code does because both read the same list.
 * <p><b>Experimental:</b> in-JSON values, subtypes, performatives and flows (T36, T41) are experimental functionality: their declarations, the classes generated from them and this class may change without notice.
 */
public class FlowModel {

    /**
     * The six kinds of assignment (§13.1), and a value left unset on purpose; and, since T45, SPREAD: the members of a JSON object the person
     * gave (a user value that holds JSON text) become the other keys of a carrier.
     */
    public enum Kind {
        AS_ASKED("AS ASKED", "asked"), SPREAD("SPREAD", "spread"), CHAINED("CHAINED", "chained"), CARRIED("CARRIED OVER", "carried over"), CONSTANT("CONSTANT", "constant"),
        SUPPLIED("SUPPLIED", "supplied"), AS_MADE("AS MADE", "as made"), ABSENT("ABSENT", "absent");

        public final String label;
        public final String word;

        Kind(String label, String word) {
            this.label = label;
            this.word = word;
        }
    }

    /** A field of a bean: its name, what it was declared as, and its PAST type. */
    public static final class Field {
        public final String name;
        /** {@code "node"} for a node, else the declared type ({@code xsd:string}...); for the map of other keys, {@code "other keys"}. */
        public final String declared;
        public final TypeName past;
        public final boolean compulsory;
        public final String performative;
        public final String carrier;
        public final String documentation;
        /** For a node, the type of the value the node's field holds ({@code @type} of its declaration, else {@code xsd:string}); else the declared type. */
        public String valueType;

        Field(String name, String declared, TypeName past, boolean compulsory, String performative, String carrier, String documentation) {
            this.name = name;
            this.valueType = declared;
            this.declared = declared;
            this.past = past;
            this.compulsory = compulsory;
            this.performative = performative;
            this.carrier = carrier;
            this.documentation = documentation;
        }

        public boolean isNode() {
            return "node".equals(declared);
        }

        public boolean isOtherKeys() {
            return "other keys".equals(declared);
        }
    }

    /** A thing that stood before: the record that made it, and how this record refers to it. */
    public static final class Stood {
        public final String name;
        public String node;
        public String madeBy;
        public String addressed;
        public String identityUser;
        public String identityBackend;
        /** The subtype of the previous record ({@code to}, or the subtype {@code of} names); null when {@code of} names a template (T41, G2: the general input bean). */
        public SubtypeTemplateCompilerConfig record;
        /** The template of the previous record: its outputs bean is what the store made of it. */
        public SimpleTemplateCompilerConfig template;
        public Map<String, Field> fields;
        /** The outputs of that template. */
        public Map<String, Field> outputs;
        /** When the thing is an earlier record of this flow (T41, G3), that record; else null: a previous record of another request. */
        public Rec chained;

        /** The previous record's subtype, or its template, by name. */
        public String describe() {
            return record != null ? record.fullyQualifiedName : template.fullyQualifiedName;
        }

        Stood(String name) {
            this.name = name;
        }
    }

    /** One assignment: which step it is in, what it fills, its kind and where the value comes from. */
    public static final class Item {
        public final String step;
        public final String target;
        public final Field field;
        public final Kind kind;
        /** For chained and carried over: the stood thing. */
        public String thing;
        /** The name read: a field of the user bean, of a stood thing's bean, of the recorded bean, or an output of the store. */
        public String source;
        /** {@code "text"} or null. */
        public String as;
        public Object constant;
        public String rule;
        public boolean argument;
        /** {@code when}/{@code is}/{@code otherwise}: the output whose existence decides, and the two constants. */
        public String whenMade;
        public Object is;
        public Object otherwise;
        /** For chained: the output of the previous record that made the node. */
        public String madeBy;
        /** Where the source is: {@code "user"} (the user bean), {@code "recorded"}, {@code "made"}, {@code "stood"}, {@code "request"}. */
        public String from = "";
        /** For a reply that reads what a record recorded or the store made of it: that record, and whether the flow has several (then its name qualifies the value). */
        public Rec rec;
        public boolean qualified;

        private String q() {
            return qualified && rec != null ? rec.name + "." : "";
        }

        Item(String step, String target, Field field, Kind kind) {
            this.step = step;
            this.target = target;
            this.field = field;
            this.kind = kind;
        }

        /** The origin in words, for the comment beside the assignment, the table in the documentation and the Turtle. */
        public String describe() {
            switch (kind) {
                case AS_ASKED:
                    return ("request".equals(from) ? "the request's " : "the user bean's ") + source + (as == null ? "" : ", as " + as);
                case SPREAD:
                    return "the members of the JSON object in the user bean's " + source + ": the other keys";
                case CHAINED:
                    return "the " + thing + " as it stood: " + madeBy + " of the record that made it";
                case CARRIED:
                    return "the " + thing + "'s " + source + ", unchanged";
                case CONSTANT:
                    return "the constant " + constant;
                case SUPPLIED:
                    return argument ? "an argument of the method" : "the application's rule " + rule;
                case AS_MADE:
                    if (whenMade != null) return (is + " when the store made " + q() + whenMade + ", otherwise " + otherwise);
                    return "made".equals(from) ? "what the store made: " + q() + source : "the backend's " + q() + source + " as recorded" + (as == null ? "" : ", as " + as);
                default:
                    return "left unset";
            }
        }
    }

    /** A rule the application supplies. */
    public static final class Rule {
        public final String name;
        public final String step;
        public final String target;
        public final TypeName returns;

        Rule(String name, String step, String target, TypeName returns) {
            this.name = name;
            this.step = step;
            this.target = target;
            this.returns = returns;
        }
    }

    /**
     * One record of a flow (T41, G3): its backend subtype, what it stands on and its assignments. The members of design §13.2 at the top of a
     * flow are the shorthand of one record named {@code record}, which generates what stage 9 generated.
     */
    public static final class Rec {
        /** What the record builds (T41, G6): a bean of a subtype; a composite's own bean; one element of it; or the application of the composite's shared variables. */
        public enum RecKind { SUBTYPE, COMPOSITE, ELEMENT, SHARED }

        public final String name;
        public final boolean shorthand;
        public RecKind kind = RecKind.SUBTYPE;
        public CompositeTemplateCompilerConfig composite;
        /** For a composite: the record of one element and the application of the shared variables. */
        public Rec element, shared;
        public SubtypeTemplateCompilerConfig to;
        public SimpleTemplateCompilerConfig template;
        public TemplateBindingsSchema schema;
        public Map<String, Field> fields, outputs;
        /** The things this record stands on. */
        public final Map<String, Stood> stood = new LinkedHashMap<>();

        Rec(String name, boolean shorthand) {
            this.name = name;
            this.shorthand = shorthand;
        }

        /** The key of the step in {@link FlowModel#steps}, and the step in the table: {@code record}, or {@code record <name>}. */
        public String stepKey() {
            return shorthand ? "record" : "record " + name + (kind == RecKind.ELEMENT ? " element" : kind == RecKind.SHARED ? " shared" : "");
        }

        /** The subtype, or the composite, in words. */
        public String describe() {
            return to != null ? to.fullyQualifiedName : composite.fullyQualifiedName;
        }

        /** The name of the method in the generated class. */
        public String methodName() {
            return shorthand ? "record" : "record" + Character.toUpperCase(name.charAt(0)) + name.substring(1)
                    + (kind == RecKind.ELEMENT ? "Element" : kind == RecKind.SHARED ? "Share" : "");
        }

        /** The names of the parameters of {@code answer} for this record: the bean built, and what the store made of it. */
        public String recordedVariable() {
            return shorthand ? "recorded" : name + "Recorded";
        }

        public String madeVariable() {
            return shorthand ? "made" : name + "Made";
        }
    }

    /** What a record declares, as the catalogue gives it. */
    private static final class Decl {
        String name;
        String to;
        /** T41 (G6): a composite record: the composite's fully qualified name, the declaration of one element, and the shared variables. */
        String composite;
        Decl elements;
        Map<String, Object> shared = new LinkedHashMap<>();
        Map<String, Map<String, Object>> stood = new LinkedHashMap<>();
        Map<String, Object> record = new LinkedHashMap<>(), carry = new LinkedHashMap<>();
        Map<String, String> carryOpen = new LinkedHashMap<>();
    }

    /** The simple name of the generated class: the last segment of the flow's fully qualified name. */
    public String className() {
        String fqn = flow.fullyQualifiedName;
        return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    public final FlowTemplateCompilerConfig flow;
    public SubtypeTemplateCompilerConfig from;
    public SimpleTemplateCompilerConfig userTemplate;
    public TemplateBindingsSchema userSchema;
    public Map<String, Field> userFields = new LinkedHashMap<>();
    // the record being read (see use()): its backend subtype, template, schema, inputs and outputs
    private SubtypeTemplateCompilerConfig to;
    private SimpleTemplateCompilerConfig backendTemplate;
    private TemplateBindingsSchema backendSchema;
    private Map<String, Field> backendFields = new LinkedHashMap<>();
    private Map<String, Field> outputs = new LinkedHashMap<>();
    public final List<String> requestValues = new ArrayList<>(), replyValues = new ArrayList<>(), ownValues = new ArrayList<>();
    /** Every stood thing of the flow, by name (a name is used once in the flow); each is also in the record that stands on it. */
    public final Map<String, Stood> stood = new LinkedHashMap<>();
    /** The records, in order (one for the shorthand). */
    public final List<Rec> records = new ArrayList<>();
    private Rec curRec;
    private Decl cur;
    /** Every record read, the elements and the sharing of a composite included (the steps the table and the rules name). */
    public final List<Rec> allRecs = new ArrayList<>();
    /** The assignments of each step: {@code ask}, {@code record}, and the reply blocks {@code answer}, {@code refused}, {@code failed}. */
    public final Map<String, List<Item>> steps = new LinkedHashMap<>();
    public final Map<String, Rule> rules = new LinkedHashMap<>();

    private FlowModel(FlowTemplateCompilerConfig flow) {
        this.flow = flow;
    }

    // ---- reading -------------------------------------------------------------------------------------------------------------

    public static List<FlowTemplateCompilerConfig> flows(TemplatesProjectConfiguration configs) {
        List<FlowTemplateCompilerConfig> res = new ArrayList<>();
        if (configs.templates == null) return res;
        for (TemplateCompilerConfig c : configs.templates) if (c instanceof FlowTemplateCompilerConfig) res.add((FlowTemplateCompilerConfig) c);
        return res;
    }

    /** Reads and checks the flow; throws {@link FlowException} naming the flow and what is wrong. */
    public static FlowModel resolve(TemplatesProjectConfiguration configs, FlowTemplateCompilerConfig flow, CompilerUtil compilerUtil, CompilerSubtype compilerSubtype,
                                    String cbindingsBaseDir) {
        FlowModel m = new FlowModel(flow);
        m.read(configs, compilerUtil, compilerSubtype, cbindingsBaseDir);
        return m;
    }

    private FlowException refusal(String why) {
        return new FlowException("flow " + flow.fullyQualifiedName + ": " + why);
    }

    private SubtypeTemplateCompilerConfig subtype(TemplatesProjectConfiguration configs, String fqn, String member) {
        if (fqn == null) throw refusal(member + " is required: the fully qualified name of a subtype of the catalogue");
        for (TemplateCompilerConfig c : configs.templates) {
            if (c instanceof SubtypeTemplateCompilerConfig && Objects.equals(c.fullyQualifiedName, fqn)) return (SubtypeTemplateCompilerConfig) c;
        }
        throw refusal(member + " names " + fqn + ", which is no subtype of the catalogue");
    }

    private void read(TemplatesProjectConfiguration configs, CompilerUtil compilerUtil, CompilerSubtype compilerSubtype, String cbindingsBaseDir) {
        if (flow.name == null || flow.fullyQualifiedName == null || flow.package_ == null) {
            throw new FlowException("flow " + flow.fullyQualifiedName + ": name, fullyQualifiedName and package are all required");
        }
        from = subtype(configs, flow.from, "from");
        userTemplate = CompilerSubtype.refined(configs, from);
        userSchema = compilerUtil.getBindingsSchema(userTemplate, cbindingsBaseDir);
        userFields = fieldsOf(userSchema, from, compilerUtil, compilerSubtype);
        for (Field f : userFields.values()) {
            if (f.isOtherKeys()) continue;
            if ("request".equals(f.performative)) requestValues.add(f.name);
            else if ("reply".equals(f.performative)) replyValues.add(f.name);
            else ownValues.add(f.name);
        }
        // T41 (a continuation, no ruling needed: a relaxation like G1): a request may give nothing (the address names the document); the flow's ask then has no request class

        List<Decl> decls = decls();
        Map<Rec, Decl> declOf = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Decl d : decls) {
            if (!names.add(d.name)) throw refusal("the record " + d.name + " is declared twice");
            Rec rec = new Rec(d.name, decls.size() == 1 && flow.records.isEmpty());
            if (d.composite != null) {
                composite(configs, compilerUtil, cbindingsBaseDir, d, rec, declOf);
            } else {
                rec.to = subtype(configs, d.to, "records." + d.name + ".to");
                rec.template = CompilerSubtype.refined(configs, rec.to);
                rec.schema = compilerUtil.getBindingsSchema(rec.template, cbindingsBaseDir);
                rec.fields = fieldsOf(rec.schema, rec.to, compilerUtil, compilerSubtype);
                rec.outputs = outputsOf(rec.schema, compilerUtil);
                declOf.put(rec, d);
            }
            records.add(rec);
            allRecs.add(rec);
            if (rec.element != null) allRecs.add(rec.element);
            if (rec.shared != null) allRecs.add(rec.shared);
        }
        // what each record stands on, in order: a later record may chain from an earlier one
        for (Rec rec : allRecs) {
            if (rec.kind == Rec.RecKind.SHARED) continue;
            use(rec, declOf.get(rec));
            readStood(configs, compilerUtil, compilerSubtype, cbindingsBaseDir);
        }
        readAsk();
        for (Rec rec : allRecs) {
            use(rec, declOf.get(rec));
            if (rec.kind == Rec.RecKind.SHARED) readShared(declOf.get(rec));
            else readRecord();
        }
        readReply();
    }

    /**
     * T41 (G6, "Build as designed"): a record that names a composite. The record builds the composite's own bean; {@code elements} says how one element is built (the
     * general bean of the template the composite consists of, minus the variables the composite shares); {@code shared} says where each shared variable comes from.
     */
    private void composite(TemplatesProjectConfiguration configs, CompilerUtil compilerUtil, String cbindingsBaseDir, Decl d, Rec rec, Map<Rec, Decl> declOf) {
        CompositeTemplateCompilerConfig comp = null;
        for (TemplateCompilerConfig c : configs.templates) {
            if (c instanceof CompositeTemplateCompilerConfig && Objects.equals(c.fullyQualifiedName, d.composite)) comp = (CompositeTemplateCompilerConfig) c;
        }
        if (comp == null) throw refusal("records." + d.name + ".composite names " + d.composite + ", which is no composite of the catalogue");
        if (d.elements == null) throw refusal("records." + d.name + ": a composite record says how one element is built (elements)");
        SimpleTemplateCompilerConfig consisted = null;
        for (TemplateCompilerConfig c : configs.templates) {
            if (c instanceof SimpleTemplateCompilerConfig && Objects.equals(c.fullyQualifiedName, comp.consistsOf)) consisted = (SimpleTemplateCompilerConfig) c;
        }
        if (consisted == null) throw refusal("the composite " + d.composite + " consists of " + comp.consistsOf + ", which is no template of the catalogue");
        List<String> sharing = comp.sharing == null ? List.of() : comp.sharing;
        for (String k : d.shared.keySet()) if (!sharing.contains(k)) throw refusal("records." + d.name + ".shared." + k + " is not shared by " + d.composite + " (it shares " + sharing + ")");

        SimpleTemplateCompilerConfig own = new SimpleTemplateCompilerConfig();
        own.name = comp.name;
        own.package_ = comp.package_;
        own.cbindings = org.openprovenance.prov.template.compiler.common.Constants.OPENPROVENANCE_COMPOSITE_BEAN_JSON;
        own.template = "openprovenance:composite-bean.provn";
        TemplateBindingsSchema compositeSchema = compilerUtil.getBindingsSchema(own);
        TemplateBindingsSchema elementSchema = compilerUtil.getBindingsSchema(consisted, cbindingsBaseDir);

        rec.kind = Rec.RecKind.COMPOSITE;
        rec.composite = comp;
        rec.template = consisted;
        rec.schema = compositeSchema;
        rec.fields = fieldsOfTemplate(compositeSchema, compilerUtil);
        rec.outputs = new LinkedHashMap<>();   // what the store makes of a composite is per element: nothing to chain from or answer with

        Map<String, Field> elementFields = fieldsOfTemplate(elementSchema, compilerUtil);
        Map<String, Field> sharedFields = new LinkedHashMap<>();
        for (String v : sharing) {
            // T41 (finding of the first application): a shared variable may be an OUTPUT of the element template (the new document, the new activity, the new bundle, which the
            // application gives as placeholders so that every element names the same). The element bean has it as a field because it is shared.
            if (!elementSchema.getVar().containsKey(v)) throw refusal("the composite " + d.composite + " shares " + v + ", which is no variable of its elements' template");
            Field f = variableField(elementSchema, v, compilerUtil);
            elementFields.remove(v);
            if (!String.valueOf(f.past).equals(String.valueOf(ClassName.INTEGER))) {
                throw refusal("the composite " + d.composite + " shares " + v + ", whose type is not Integer: the compiler's mutators for shared variables (shareAll<Variable>) take an Integer");
            }
            sharedFields.put(v, f);
            // G8 (Luc, 2026-11-17, "Yes, shared outputs only"): a reply may read a shared output of the composite: the same in every element, read from the first
            if (descriptorUtils.isOutput(v, elementSchema)) rec.outputs.put(v, f);
        }
        Rec element = new Rec(d.name, false);
        element.kind = Rec.RecKind.ELEMENT;
        element.composite = comp;
        element.template = consisted;
        element.schema = elementSchema;
        element.fields = elementFields;
        element.outputs = new LinkedHashMap<>();
        Rec shared = new Rec(d.name, false);
        shared.kind = Rec.RecKind.SHARED;
        shared.composite = comp;
        shared.template = consisted;
        shared.schema = elementSchema;
        shared.fields = sharedFields;
        shared.outputs = new LinkedHashMap<>();
        rec.element = element;
        rec.shared = shared;
        declOf.put(rec, d);
        declOf.put(element, d.elements);
        declOf.put(shared, d);
    }

    /** The records the flow declares: {@code records}, or the members at the top as one record named {@code record}. */
    private List<Decl> decls() {
        List<Decl> res = new ArrayList<>();
        boolean shorthand = flow.to != null || !flow.stood.isEmpty() || !flow.record.isEmpty() || !flow.carry.isEmpty() || !flow.carryOpen.isEmpty();
        if (!flow.records.isEmpty()) {
            if (shorthand) throw refusal("it declares records, and also to, stood, record, carry or carryOpen at the top: a flow has one or the other");
            for (int i = 0; i < flow.records.size(); i++) {
                Map<String, Object> m = flow.records.get(i);
                String place = "records[" + i + "]";
                for (String k : m.keySet()) if (!RECORD_KEYS.contains(k)) throw refusal(place + ": unknown member " + k + " (" + RECORD_KEYS + ")");
                Decl d = body(m, place);
                d.name = string(m.get("name"), place + ".name");
                if (d.name == null || !d.name.matches("[A-Za-z][A-Za-z0-9_]*")) throw refusal(place + ".name is required, an identifier (not " + d.name + ")");
                d.to = string(m.get("to"), place + ".to");
                d.composite = string(m.get("composite"), place + ".composite");
                if ((d.to == null) == (d.composite == null)) throw refusal(place + " names a subtype (to) or a composite (composite), one of the two");
                if (d.composite != null) {
                    if (m.get("elements") == null) throw refusal(place + ": a composite record says how one element is built (elements)");
                    Map<String, Object> em = map(m.get("elements"), place + ".elements");
                    for (String k : em.keySet()) if (!BODY_KEYS.contains(k)) throw refusal(place + ".elements: unknown member " + k + " (" + BODY_KEYS + ")");
                    d.elements = body(em, place + ".elements");
                    if (m.get("shared") != null) d.shared = map(m.get("shared"), place + ".shared");
                } else if (m.get("elements") != null || m.get("shared") != null) {
                    throw refusal(place + ": elements and shared are for a composite record");
                }
                res.add(d);
            }
        } else {
            if (flow.to == null) throw refusal("to is required: the backend subtype the flow ends in (or records)");
            Decl d = new Decl();
            d.name = "record";
            d.to = flow.to;
            d.stood = flow.stood;
            d.record = flow.record;
            d.carry = flow.carry;
            d.carryOpen = flow.carryOpen;
            res.add(d);
        }
        return res;
    }

    private static final Set<String> RECORD_KEYS = Set.of("name", "to", "composite", "elements", "shared", "stood", "record", "carry", "carryOpen");
    private static final Set<String> BODY_KEYS = Set.of("stood", "record", "carry", "carryOpen");

    /** The members every record has, as the catalogue gives them. */
    private Decl body(Map<String, Object> m, String place) {
        Decl d = new Decl();
        d.stood = stoodMap(m.get("stood"), place + ".stood");
        d.record = m.get("record") == null ? new LinkedHashMap<>() : map(m.get("record"), place + ".record");
        d.carry = m.get("carry") == null ? new LinkedHashMap<>() : map(m.get("carry"), place + ".carry");
        d.carryOpen = new LinkedHashMap<>();
        if (m.get("carryOpen") != null) for (Map.Entry<String, Object> e : map(m.get("carryOpen"), place + ".carryOpen").entrySet()) d.carryOpen.put(e.getKey(), string(e.getValue(), place + ".carryOpen." + e.getKey()));
        return d;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> stoodMap(Object o, String place) {
        Map<String, Map<String, Object>> res = new LinkedHashMap<>();
        if (o == null) return res;
        for (Map.Entry<String, Object> e : map(o, place).entrySet()) res.put(e.getKey(), map(e.getValue(), place + "." + e.getKey()));
        return res;
    }

    /** Makes the record being read the context of the readers below. */
    private void use(Rec rec, Decl decl) {
        curRec = rec;
        cur = decl;
        to = rec.to;
        backendTemplate = rec.template;
        backendSchema = rec.schema;
        backendFields = rec.fields;
        outputs = rec.outputs;
    }

    /** The fields of a subtype's typed bean (design §5.2), in order: the ordinary inputs it keeps, the carried values, a map of other keys per carrier. */
    static Map<String, Field> fieldsOf(TemplateBindingsSchema schema, SubtypeTemplateCompilerConfig st, CompilerUtil compilerUtil, CompilerSubtype compilerSubtype) {
        Map<String, Field> res = new LinkedHashMap<>();
        Map<String, List<Descriptor>> var = schema.getVar();
        for (String key : CompilerSubtype.ordinaryInputs(schema, st)) {
            Descriptor d = var.get(key).get(0);
            boolean node = !descriptorUtils.getAttributeVariable(key, d).isPresent();
            String type = node ? "node" : descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getType, nd -> null);
            String doc = descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getDocumentation, NameDescriptor::getDocumentation);
            String performative = descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getPerformative, NameDescriptor::getPerformative);
            Field f = new Field(key, type, compilerUtil.getPastTypeForDeclaredType(var, key), descriptorUtils.isCompulsoryInput(key, schema), performative, null, doc);
            if (node) f.valueType = nodeType(d);
            res.put(key, f);
        }
        for (Map.Entry<String, List<InJsonValue>> e : CompilerSubtype.carried(schema, st).entrySet()) {
            for (InJsonValue v : e.getValue()) {
                res.put(v.getName(), new Field(v.getName(), v.getType(), compilerSubtype.inJsonType(v),
                        SubtypeTemplateCompilerConfig.REQUIRED.equals(st.carries.get(v.getName())), v.getPerformative(), e.getKey(), v.getDocumentation()));
            }
            String other = CompilerSubtype.otherKeysField(e.getKey());
            res.put(other, new Field(other, "other keys", ClassName.MAP_STRING_OBJECT, false, null, e.getKey(), null));
        }
        return res;
    }

    /** The outputs of a template: what the store makes of a record of it (the fields of its outputs bean). */
    static Map<String, Field> outputsOf(TemplateBindingsSchema schema, CompilerUtil compilerUtil) {
        Map<String, Field> res = new LinkedHashMap<>();
        for (String key : descriptorUtils.fieldNames(schema)) {
            if (!descriptorUtils.isOutput(key, schema)) continue;
            Descriptor d = schema.getVar().get(key).get(0);
            boolean node = !descriptorUtils.getAttributeVariable(key, d).isPresent();
            String type = node ? "node" : descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getType, nd -> null);
            Field o = new Field(key, type, compilerUtil.getPastTypeForDeclaredType(schema.getVar(), key), false, null, null, null);
            if (node) o.valueType = nodeType(d);
            res.put(key, o);
        }
        return res;
    }

    /** The fields of the general input bean of a template (T41, G2: a previous record of a template that has no subtype): its inputs, a carrier as the text it is. */
    static Map<String, Field> fieldsOfTemplate(TemplateBindingsSchema schema, CompilerUtil compilerUtil) {
        Map<String, Field> res = new LinkedHashMap<>();
        for (String key : descriptorUtils.fieldNames(schema)) {
            if (!descriptorUtils.isInput(key, schema)) continue;
            res.put(key, variableField(schema, key, compilerUtil));
        }
        return res;
    }

    /** A variable of a template as a field, input or output (a compulsory input is compulsory; an output is not). */
    static Field variableField(TemplateBindingsSchema schema, String key, CompilerUtil compilerUtil) {
        Map<String, List<Descriptor>> var = schema.getVar();
        Descriptor d = var.get(key).get(0);
        boolean node = !descriptorUtils.getAttributeVariable(key, d).isPresent();
        String type = node ? "node" : descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getType, nd -> null);
        String doc = descriptorUtils.getFromDescriptor(d, AttributeDescriptor::getDocumentation, NameDescriptor::getDocumentation);
        Field f = new Field(key, type, compilerUtil.getPastTypeForDeclaredType(var, key), descriptorUtils.isInput(key, schema) && descriptorUtils.isCompulsoryInput(key, schema), null, null, doc);
        if (node) f.valueType = nodeType(d);
        return f;
    }

    // ---- stood ---------------------------------------------------------------------------------------------------------------

    private static final Set<String> STOOD_KEYS = Set.of("node", "madeBy", "addressed", "identity", "of", "record");

    private void readStood(TemplatesProjectConfiguration configs, CompilerUtil compilerUtil, CompilerSubtype compilerSubtype, String cbindingsBaseDir) {
        // T41 (G1, "stood optional, nodes from the application"): a flow may stand on nothing. The nodes are then said by the other kinds:
        // supplied by the application, asked, a constant, or absent.
        for (Map.Entry<String, Map<String, Object>> e : cur.stood.entrySet()) {
            String name = e.getKey();
            Map<String, Object> d = e.getValue();
            for (String k : d.keySet()) if (!STOOD_KEYS.contains(k)) throw refusal("stood." + name + ": unknown member " + k + " (" + STOOD_KEYS + ")");
            if (stood.containsKey(name)) throw refusal("the stood thing " + name + " is named twice in the flow: a name is used once (a record that stands on the same thing declares it under another name)");
            Stood s = new Stood(name);
            s.node = string(d.get("node"), "stood." + name + ".node");
            s.madeBy = string(d.get("madeBy"), "stood." + name + ".madeBy");
            if (s.node == null || s.madeBy == null) throw refusal("stood." + name + ": node and madeBy are required");
            s.addressed = string(d.get("addressed"), "stood." + name + ".addressed");
            if (d.get("identity") != null) {
                if (!(d.get("identity") instanceof Map)) throw refusal("stood." + name + ".identity is {\"user\": value, \"backend\": value}");
                Map<?, ?> id = (Map<?, ?>) d.get("identity");
                s.identityUser = string(id.get("user"), "stood." + name + ".identity.user");
                s.identityBackend = string(id.get("backend"), "stood." + name + ".identity.backend");
                if (s.identityUser == null || s.identityBackend == null) throw refusal("stood." + name + ".identity needs user and backend");
            }
            String chain = string(d.get("record"), "stood." + name + ".record");
            String of = string(d.get("of"), "stood." + name + ".of");
            if (curRec.to == null && chain == null && of == null) throw refusal("stood." + name + ": a stood thing of a composite record says its previous record (of, or record)");
            if (curRec.kind == Rec.RecKind.ELEMENT && (s.addressed != null || s.identityUser != null)) {
                throw refusal("stood." + name + ": an element stands on a previous record of its own, which the request cannot address or name (no addressed, no identity)");
            }
            TemplateBindingsSchema stoodSchema;
            if (chain != null) {
                // T41 (G3): a later record chains from an earlier one of this flow: its inputs are the bean that record built, its outputs what the store made of it
                if (of != null) throw refusal("stood." + name + " has both record and of: it stands on an earlier record of this flow, or on a previous record of another request");
                if (s.addressed != null || s.identityUser != null) throw refusal("stood." + name + ": a record of this flow has nothing the request could differ from: no addressed, no identity");
                Rec earlier = null;
                // (the position is in allRecs: an element of a composite is not in records, and indexOf there was -1, a crash in subList)
                for (Rec r : allRecs.subList(0, allRecs.indexOf(curRec))) if (r.name.equals(chain) && earlier == null) earlier = r;
                if (earlier != null && earlier.kind != Rec.RecKind.SUBTYPE) {
                    throw refusal("stood." + name + ".record is " + chain + ", a composite record: what the store makes of a composite is per element, so there is nothing to stand on");
                }
                if (earlier == null) throw refusal("stood." + name + ".record is " + chain + ", which is no record before " + curRec.name + " in this flow (an earlier record is built and made first)");
                s.record = earlier.to;
                s.template = earlier.template;
                s.fields = earlier.fields;
                s.outputs = earlier.outputs;
                s.chained = earlier;
                stoodSchema = earlier.schema;
            } else {
                // T41 (G2, "(b) typed record of its own template"): the previous record may be of any subtype or template of the catalogue, not only of the template `to` refines
                s.record = to;
                s.template = backendTemplate;
                if (of != null) {
                    SubtypeTemplateCompilerConfig sub = null;
                    for (TemplateCompilerConfig c : configs.templates) {
                        if (c instanceof SubtypeTemplateCompilerConfig && Objects.equals(c.fullyQualifiedName, of)) sub = (SubtypeTemplateCompilerConfig) c;
                    }
                    if (sub != null) {
                        s.record = sub;
                        s.template = CompilerSubtype.refined(configs, sub);
                    } else {
                        s.record = null;
                        s.template = null;
                        for (TemplateCompilerConfig c : configs.templates) {
                            if (c instanceof SimpleTemplateCompilerConfig && Objects.equals(c.fullyQualifiedName, of)) s.template = (SimpleTemplateCompilerConfig) c;
                        }
                        if (s.template == null) throw refusal("stood." + name + ".of names " + of + ", which is no subtype or template of the catalogue");
                    }
                }
                stoodSchema = s.template == backendTemplate ? backendSchema : compilerUtil.getBindingsSchema(s.template, cbindingsBaseDir);
                s.outputs = s.template == backendTemplate ? outputs : outputsOf(stoodSchema, compilerUtil);
                s.fields = s.record == to ? backendFields
                        : s.record != null ? fieldsOf(stoodSchema, s.record, compilerUtil, compilerSubtype) : fieldsOfTemplate(stoodSchema, compilerUtil);


            }
            // node: an input node of the backend's bean; madeBy: an output node of the store, of the template of the previous record, of the same type
            Field node = backendFields.get(s.node);
            if (node == null || !node.isNode()) throw refusal("stood." + name + ".node is " + s.node + ", which is no node input of the backend subtype's bean");
            Field made = s.outputs.get(s.madeBy);
            if (made == null || !made.isNode()) throw refusal("stood." + name + ".madeBy is " + s.madeBy + ", which is no output node of " + s.template.fullyQualifiedName);
            if (!convertible(made, node, null)) {
                throw refusal("stood." + name + ": the output node " + s.madeBy + " (" + made.valueType + ") cannot become the input node " + s.node + " (" + node.valueType + "): the types differ");
            }
            if (s.addressed != null) {
                Field a = userFields.get(s.addressed);
                if (a == null || !ownValues.contains(s.addressed) || !a.isNode()) {
                    throw refusal("stood." + name + ".addressed is " + s.addressed + ", which is no node among the user bean's own values (" + ownValues + ")");
                }
                if (!convertible(made, a, null)) {
                    throw refusal("stood." + name + ".addressed: the user node " + s.addressed + " (" + a.valueType + ") cannot be the output node " + s.madeBy + " (" + made.valueType + "): the types differ");
                }
            }
            if (s.identityUser != null) {
                Field u = userFields.get(s.identityUser);
                if (u == null || !requestValues.contains(s.identityUser)) {
                    throw refusal("stood." + name + ".identity.user is " + s.identityUser + ", which is no request value of the user subtype (" + requestValues + ")");
                }
                Field b = s.fields.get(s.identityBackend);
                if (b == null || b.isOtherKeys() || b.isNode()) {
                    throw refusal("stood." + name + ".identity.backend is " + s.identityBackend + ", which is no value of the previous record's bean");
                }
                if (!convertible(u, b, null) && !convertible(u, b, "text")) {
                    throw refusal("stood." + name + ".identity: the user value " + s.identityUser + " (" + u.declared + ") cannot be compared with " + s.identityBackend + " (" + b.declared + ")");
                }
            }
            stood.put(name, s);
            curRec.stood.put(name, s);
        }
        Set<String> nodes = new HashSet<>();
        for (Stood s : curRec.stood.values()) {
            if (!nodes.add(s.node)) throw refusal("the node " + s.node + " is named by two stood things");
        }
    }

    // ---- ask -----------------------------------------------------------------------------------------------------------------

    private final Map<String, String> userAccounted = new LinkedHashMap<>();

    private void readAsk() {
        List<Item> items = new ArrayList<>();
        for (String v : requestValues) {
            Item i = new Item("ask", v, userFields.get(v), Kind.AS_ASKED);
            i.source = v;
            i.from = "request";
            items.add(i);
        }
        for (Stood s : stood.values()) {
            if (s.addressed == null) continue;
            claim(userAccounted, s.addressed, "stood." + s.name + ".addressed", "user bean's own value");
            Item i = new Item("ask", s.addressed, userFields.get(s.addressed), Kind.CHAINED);
            i.thing = s.name;
            i.madeBy = s.madeBy;
            items.add(i);
        }
        for (Map.Entry<String, Object> e : flow.ask.entrySet()) {
            String target = e.getKey();
            Field f = userFields.get(target);
            if (f == null || !ownValues.contains(target)) {
                throw refusal("ask." + target + " is no own value of the user bean: the request's values are given by the request, the reply's by reply (own values: " + ownValues + ")");
            }
            claim(userAccounted, target, "ask." + target, "user bean's own value");
            if ("absent".equals(e.getValue())) {
                items.add(absentItem("ask", target, f, "ask." + target));
                continue;
            }
            Map<String, Object> d = map(e.getValue(), "ask." + target);
            Item i;
            if (d.containsKey("supplied") && d.size() == 1) {
                i = new Item("ask", target, f, Kind.SUPPLIED);
                i.rule = rule(string(d.get("supplied"), "ask." + target + ".supplied"), "ask", f, "ask." + target);
            } else if (d.containsKey("constant") && d.size() == 1) {
                i = new Item("ask", target, f, Kind.CONSTANT);
                i.constant = constant(f, d.get("constant"), "ask." + target);
            } else {
                throw refusal("ask." + target + " is \"absent\", {\"supplied\": rule} or {\"constant\": value}");
            }
            items.add(i);
        }
        List<String> missing = new ArrayList<>();
        for (String v : ownValues) if (!userAccounted.containsKey(v)) missing.add(v);
        if (!missing.isEmpty()) {
            throw refusal("the user bean's own values " + missing + " are not accounted for: say each in ask (supplied or constant), or as the addressed node of a stood thing");
        }
        steps.put("ask", items);
    }

    // ---- the shared variables of a composite (T41, G6) -----------------------------------------------------------------------------

    /** Where each variable the composite shares between its elements comes from: said once, applied to every element. */
    private void readShared(Decl d) {
        Rec comp = null;
        for (Rec r : records) if (r.shared == curRec) comp = r;
        curRec.stood.putAll(comp.stood);
        List<Item> items = new ArrayList<>();
        Map<String, String> accounted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : d.shared.entrySet()) {
            Field f = curRec.fields.get(e.getKey());
            claim(accounted, e.getKey(), "shared." + e.getKey(), "shared variable");
            items.add(recordItem(e.getKey(), f, e.getValue()));
        }
        List<String> missing = new ArrayList<>();
        for (String v : curRec.fields.keySet()) if (!accounted.containsKey(v)) missing.add(v);
        if (!missing.isEmpty()) throw refusal("the variables " + comp.composite.fullyQualifiedName + " shares between its elements, " + missing + ", are not accounted for: say each in shared");
        steps.put(curRec.stepKey(), items);
    }

    // ---- record --------------------------------------------------------------------------------------------------------------

    private Map<String, String> backendAccounted = new LinkedHashMap<>();

    private void readRecord() {
        backendAccounted = new LinkedHashMap<>();
        List<Item> items = new ArrayList<>();
        for (Stood s : curRec.stood.values()) {
            claim(backendAccounted, s.node, "stood." + s.name + ".node", "backend value");
            Item i = new Item(curRec.stepKey(), s.node, backendFields.get(s.node), Kind.CHAINED);
            i.thing = s.name;
            i.madeBy = s.madeBy;
            items.add(i);
        }
        boolean absentRest = false;
        for (Map.Entry<String, Object> e : cur.record.entrySet()) {
            String target = e.getKey();
            if ("rest".equals(target) && "absent".equals(e.getValue()) && !backendFields.containsKey("rest")) {
                // T41 (G7a, "rest: absent"): a flow narrows a subtype shared by several flows: every input not said otherwise is left unset
                absentRest = true;
                continue;
            }
            Field f = backendFields.get(target);
            if (f == null) throw refusal("record." + target + " is no input of " + curRec.describe() + " (inputs: " + backendFields.keySet() + ")");
            claim(backendAccounted, target, "record." + target, "backend value");
            items.add(recordItem(target, f, e.getValue()));
        }
        // carried over, by name
        String restThing = null;
        for (Map.Entry<String, Object> e : cur.carry.entrySet()) {
            Stood s = curRec.stood.get(e.getKey());
            if (s == null) throw refusal("carry." + e.getKey() + " names no stood thing (" + curRec.stood.keySet() + ")");
            if ("rest".equals(e.getValue())) {
                if (restThing != null) throw refusal("carry: \"rest\" is used for two stood things (" + restThing + " and " + s.name + "): it is for at most one");
                restThing = s.name;
            } else if (e.getValue() instanceof List) {
                for (Object o : (List<?>) e.getValue()) {
                    String target = string(o, "carry." + s.name);
                    Field f = backendFields.get(target);
                    if (f == null) throw refusal("carry." + s.name + " names " + target + ", which is no input of the backend subtype");
                    claim(backendAccounted, target, "carry." + s.name, "backend value");
                    items.add(carriedItem(s, f, target));
                }
            } else {
                throw refusal("carry." + s.name + " is a list of names or \"rest\"");
            }
        }
        // the other keys of a carrier
        for (Map.Entry<String, String> e : cur.carryOpen.entrySet()) {
            Stood s = curRec.stood.get(e.getValue());
            if (s == null) throw refusal("carryOpen." + e.getKey() + " names no stood thing (" + curRec.stood.keySet() + ")");
            String target = CompilerSubtype.otherKeysField(e.getKey());
            Field f = backendFields.get(target);
            if (f == null) throw refusal("carryOpen names the carrier " + e.getKey() + ", of which the backend subtype carries no value (" + carriersOf(backendFields) + ")");
            claim(backendAccounted, target, "carryOpen." + e.getKey(), "backend value");
            items.add(carriedItem(s, f, target));
        }
        // the rest
        List<String> left = new ArrayList<>();
        for (Field f : backendFields.values()) if (!backendAccounted.containsKey(f.name)) left.add(f.name);
        if (restThing != null) {
            Stood s = curRec.stood.get(restThing);
            for (String target : new ArrayList<>(left)) {
                Field f = backendFields.get(target);
                if (f.isOtherKeys()) continue;   // the open keys are said by carryOpen, or absent
                claim(backendAccounted, target, "carry." + restThing + " (rest)", "backend value");
                items.add(carriedItem(s, f, target));
                left.remove(target);
            }
        }
        if (absentRest) {
            for (String target : new ArrayList<>(left)) {
                claim(backendAccounted, target, "record.rest (absent)", "backend value");
                items.add(absentItem(curRec.stepKey(), target, backendFields.get(target), "record.rest (absent): " + target));
                left.remove(target);
            }
        }
        if (!left.isEmpty()) {
            throw refusal("the backend subtype's inputs " + left + " are not accounted for: say each in record (asked, carried, constant, supplied or absent), in carry"
                    + ", or in carryOpen for a map of other keys");
        }
        List<Field> order = new ArrayList<>(backendFields.values());
        items.sort(Comparator.comparingInt((Item i) -> i.kind.ordinal()).thenComparingInt(i -> order.indexOf(i.field)));
        steps.put(curRec.stepKey(), items);
    }

    private static Set<String> carriersOf(Map<String, Field> fields) {
        Set<String> res = new TreeSet<>();
        for (Field f : fields.values()) if (f.carrier != null) res.add(f.carrier);
        return res;
    }

    private Item recordItem(String target, Field f, Object spec) {
        String place = "record." + target;
        if ("asked".equals(spec)) return askedItem(target, f, target, null, place);
        if ("absent".equals(spec)) return absentItem(curRec.stepKey(), target, f, place);
        Map<String, Object> d = map(spec, place);
        Set<String> keys = new TreeSet<>(d.keySet());
        if (keys.equals(Set.of("asked")) || keys.equals(Set.of("asked", "as"))) {
            return askedItem(target, f, string(d.get("asked"), place + ".asked"), string(d.get("as"), place + ".as"), place);
        }
        if (keys.equals(Set.of("carried"))) {
            String c = string(d.get("carried"), place + ".carried");
            int dot = c == null ? -1 : c.indexOf('.');
            if (dot < 1 || dot == c.length() - 1) throw refusal(place + ".carried is \"thing.value\" (not " + c + ")");
            Stood s = curRec.stood.get(c.substring(0, dot));
            if (s == null) throw refusal(place + ".carried names no stood thing: " + c.substring(0, dot) + " (" + curRec.stood.keySet() + ")");
            return carriedItem(s, f, c.substring(dot + 1));
        }
        if (keys.equals(Set.of("spread"))) {
            // T45: the JSON object a person gave, as the other keys of a carrier
            if (!f.isOtherKeys()) throw refusal(place + ".spread fills the map of other keys of a carrier: " + target + " is not one");
            String user = string(d.get("spread"), place + ".spread");
            Field u = userFields.get(user);
            if (u == null || u.isOtherKeys() || u.isNode() || "reply".equals(u.performative)) {
                throw refusal(place + ".spread names " + user + ", which is no request value or own value of the user bean (" + new ArrayList<>(requestValues) + ownValues + ")");
            }
            if (!"json".equals(u.declared) && !"xsd:string".equals(u.declared)) {
                throw refusal(place + ".spread: the user value " + user + " (" + u.declared + ") holds no JSON text: it is a json or a string value");
            }
            Item i = new Item(curRec.stepKey(), target, f, Kind.SPREAD);
            i.source = user;
            i.from = "user";
            return i;
        }
        if (keys.equals(Set.of("constant"))) {
            Item i = new Item(curRec.stepKey(), target, f, Kind.CONSTANT);
            i.constant = constant(f, d.get("constant"), place);
            return i;
        }
        if (keys.equals(Set.of("supplied"))) {
            Item i = new Item(curRec.stepKey(), target, f, Kind.SUPPLIED);
            i.rule = rule(string(d.get("supplied"), place + ".supplied"), curRec.stepKey(), f, place);
            return i;
        }
        throw refusal(place + " is \"asked\", \"absent\", or one of {\"asked\": value, \"as\": \"text\"}, {\"carried\": \"thing.value\"}, {\"constant\": value}, {\"supplied\": rule}, or, for a map of other keys, {\"spread\": \"userValue\"}");
    }

    private Item askedItem(String target, Field f, String user, String as, String place) {
        Field u = userFields.get(user);
        if (u == null || u.isOtherKeys() || "reply".equals(u.performative)) {
            throw refusal(place + ": asked names " + user + ", which is no request value or own value of the user bean (" + new ArrayList<>(requestValues) + ownValues + ")");
        }
        if (!convertible(u, f, as)) throw refusal(place + ": the user value " + user + " (" + u.declared + ") cannot be given to " + f.name + " (" + f.declared + ")"
                + (as == null ? "; say \"as\": \"text\" for a number or a boolean" : ""));
        Item i = new Item(curRec.stepKey(), target, f, Kind.AS_ASKED);
        i.source = user;
        i.as = as;
        i.from = "user";
        return i;
    }

    private Item carriedItem(Stood s, Field target, String name) {
        Field src = s.fields.get(name);
        String place = "the " + s.name + "'s " + name;
        if (src == null) throw refusal(place + " does not exist: the previous record's bean (" + s.describe() + ") has no " + name + " to carry to " + target.name);
        if (!convertible(src, target, null)) throw refusal(place + " (" + src.declared + ") cannot be carried to " + target.name + " (" + target.declared + "): the types differ");
        Item i = new Item(curRec.stepKey(), target.name, target, Kind.CARRIED);
        i.thing = s.name;
        i.source = name;
        return i;
    }

    private Item absentItem(String step, String target, Field f, String place) {
        if (f.compulsory) throw refusal(place + " is absent, but " + target + " is compulsory: it cannot be left unset");
        return new Item(step, target, f, Kind.ABSENT);
    }

    // ---- reply ---------------------------------------------------------------------------------------------------------------

    private static final Set<String> BLOCKS = new LinkedHashSet<>(List.of("answer", "refused", "failed"));

    private void readReply() {
        for (String block : flow.reply.keySet()) if (!BLOCKS.contains(block)) throw refusal("reply." + block + " is not one of " + BLOCKS);
        if (replyValues.isEmpty()) {
            if (!flow.reply.isEmpty()) throw refusal("reply is declared, but the user subtype has no reply value (declare @performative \"reply\")");
            return;
        }
        if (!flow.reply.containsKey("answer")) throw refusal("reply.answer is required: how the reply is given from what the store made");
        for (Map.Entry<String, Map<String, Object>> b : flow.reply.entrySet()) {
            String block = b.getKey();
            List<Item> items = new ArrayList<>();
            Set<String> done = new HashSet<>();
            for (Map.Entry<String, Object> e : b.getValue().entrySet()) {
                String target = e.getKey();
                String place = "reply." + block + "." + target;
                Field f = userFields.get(target);
                if (f == null || !replyValues.contains(target)) throw refusal(place + " is no reply value of the user bean (" + replyValues + ")");
                if (!done.add(target)) throw refusal(place + " is given twice");
                items.add(replyItem(block, target, f, e.getValue(), place));
            }
            List<String> missing = new ArrayList<>();
            for (String v : replyValues) if (!done.contains(v)) missing.add(v);
            if (!missing.isEmpty()) throw refusal("reply." + block + " does not account for the reply values " + missing + " (give each, or say \"absent\")");
            items.sort(Comparator.comparingInt(i -> replyValues.indexOf(i.target)));
            steps.put(block, items);
        }
    }

    private Item replyItem(String block, String target, Field f, Object spec, String place) {
        Item i = replyItem0(block, target, f, spec, place);
        if (i.kind == Kind.AS_MADE && !"answer".equals(block)) {
            throw refusal(place + ": nothing was recorded or made in a " + block + " reply: only answer can say what the store made (use constant, supplied or argument)");
        }
        return i;
    }

    private Item replyItem0(String block, String target, Field f, Object spec, String place) {
        if ("absent".equals(spec)) return absentItem(block, target, f, place);
        Map<String, Object> d = map(spec, place);
        Set<String> keys = new TreeSet<>(d.keySet());
        if (keys.equals(Set.of("constant"))) {
            Item i = new Item(block, target, f, Kind.CONSTANT);
            i.constant = constant(f, d.get("constant"), place);
            return i;
        }
        if (keys.equals(Set.of("recorded")) || keys.equals(Set.of("recorded", "as"))) {
            Object[] ref = recordRef(string(d.get("recorded"), place + ".recorded"), place + ".recorded");
            Rec rec = (Rec) ref[0];
            String name = (String) ref[1];
            Field b = rec.fields.get(name);
            String as = string(d.get("as"), place + ".as");
            if (b == null || b.isOtherKeys()) throw refusal(place + ".recorded is " + name + ", which is no value of the bean of " + rec.describe());
            if (!convertible(b, f, as)) throw refusal(place + ": the backend value " + name + " (" + b.declared + ") cannot be given to " + target + " (" + f.declared + ")");
            Item i = new Item(block, target, f, Kind.AS_MADE);
            i.source = name;
            i.as = as;
            i.from = "recorded";
            i.rec = rec;
            i.qualified = records.size() > 1;
            return i;
        }
        if (keys.equals(Set.of("made"))) {
            Object[] ref = recordRef(string(d.get("made"), place + ".made"), place + ".made");
            Rec rec = (Rec) ref[0];
            String name = (String) ref[1];
            Field o = rec.outputs.get(name);
            if (o == null) throw refusal(place + ".made is " + name + ", which is no output of " + rec.template.fullyQualifiedName + " (outputs: " + rec.outputs.keySet() + ")");
            if (!convertible(o, f, null)) throw refusal(place + ": the output " + name + " (" + o.declared + ") cannot be given to " + target + " (" + f.declared + ")");
            Item i = new Item(block, target, f, Kind.AS_MADE);
            i.source = name;
            i.from = "made";
            i.rec = rec;
            i.qualified = records.size() > 1;
            return i;
        }
        if (keys.equals(Set.of("is", "otherwise", "when"))) {
            Map<String, Object> w = map(d.get("when"), place + ".when");
            Object[] ref = w.size() == 1 ? recordRef(string(w.get("made"), place + ".when.made"), place + ".when.made") : null;
            if (ref == null || !((Rec) ref[0]).outputs.containsKey((String) ref[1])) {
                throw refusal(place + ".when is {\"made\": output} with an output of a record's template (" + (ref == null ? "" : ((Rec) ref[0]).outputs.keySet()) + ")");
            }
            Item i = new Item(block, target, f, Kind.AS_MADE);
            i.whenMade = (String) ref[1];
            i.rec = (Rec) ref[0];
            i.qualified = records.size() > 1;
            i.is = constant(f, d.get("is"), place + ".is");
            i.otherwise = constant(f, d.get("otherwise"), place + ".otherwise");
            i.from = "made";
            return i;
        }
        if (keys.equals(Set.of("supplied"))) {
            Item i = new Item(block, target, f, Kind.SUPPLIED);
            i.rule = rule(string(d.get("supplied"), place + ".supplied"), block, f, place);
            return i;
        }
        if (keys.equals(Set.of("argument"))) {
            if (!Boolean.TRUE.equals(d.get("argument"))) throw refusal(place + ".argument is true");
            Item i = new Item(block, target, f, Kind.SUPPLIED);
            i.argument = true;
            return i;
        }
        throw refusal(place + " is \"absent\", or one of {\"constant\": v}, {\"recorded\": value, \"as\": \"text\"}, {\"made\": output}, {\"when\": {\"made\": output}, \"is\": v, \"otherwise\": v}, {\"supplied\": rule}, {\"argument\": true}");
    }

    // ---- pieces --------------------------------------------------------------------------------------------------------------

    /** A value of a record, as a reply names it: {@code record.value}, or {@code value} when the flow has one record. Returns the record and the value's name. */
    private Object[] recordRef(String text, String place) {
        if (text == null) throw refusal(place + " is a text");
        List<String> names = new ArrayList<>();
        for (Rec r : records) names.add(r.name);
        int dot = text.indexOf('.');
        if (dot > 0) {
            String r = text.substring(0, dot);
            for (Rec x : records) if (x.name.equals(r)) return new Object[]{x, text.substring(dot + 1)};
            throw refusal(place + ": " + r + " is no record of the flow (" + names + ")");
        }
        if (records.size() != 1) throw refusal(place + ": " + text + " is ambiguous: the flow makes several records (" + names + "); say record." + text);
        return new Object[]{records.get(0), text};
    }

    private void claim(Map<String, String> accounted, String target, String place, String what) {
        String before = accounted.put(target, place);
        if (before != null) throw refusal("the " + what + " " + target + " is accounted for twice: in " + before + " and in " + place);
    }

    private String rule(String name, String step, Field target, String place) {
        if (name == null || !name.matches("[A-Za-z_][A-Za-z0-9_]*")) throw refusal(place + ": the rule's name is an identifier (not " + name + ")");
        Rule before = rules.get(name);
        if (before != null) throw refusal(place + ": the rule " + name + " is already the rule of " + before.target + " in " + before.step + ": a supplied value has a rule of its own");
        rules.put(name, new Rule(name, step, target.name, target.past));
        return name;
    }

    /** Whether a value can be given to a field: the same kind and PAST type, or a number or a boolean as text. */
    private static boolean convertible(Field from, Field to, String as) {
        if (from.isOtherKeys() || to.isOtherKeys()) return from.isOtherKeys() && to.isOtherKeys() && as == null;
        if (as == null) return from.isNode() == to.isNode() && String.valueOf(from.past).equals(String.valueOf(to.past));
        if (!"text".equals(as)) return false;
        return !to.isNode() && "xsd:string".equals(to.declared) && !from.isNode() && Set.of("xsd:int", "xsd:long", "xsd:float", "xsd:double", "xsd:boolean", "xsd:decimal", "xsd:date").contains(from.declared);   // T49: a decimal and a date have a text too
    }

    /** The type of the value a node's field holds: its {@code @type}, else a text. */
    static String nodeType(Descriptor d) {
        String t = descriptorUtils.getFromDescriptor(d, ad -> null, NameDescriptor::getType);
        return t == null ? "xsd:string" : t;
    }

    private Object constant(Field f, Object c, String place) {
        if (f.isNode()) {
            if ("xsd:string".equals(f.valueType)) {
                if (!(c instanceof String) || ((String) c).isEmpty() || ((String) c).contains(":")) {
                    throw refusal(place + ": the constant of a node is its local part, a text without prefix (not " + c + ")");
                }
                return c;
            }
            String why = SubtypeChecker.misfit(f.valueType, c);
            if (why != null) throw refusal(place + ": the constant " + c + " (for the node " + f.name + ", " + f.valueType + ") " + why);
            return c;
        }
        if (f.isOtherKeys()) throw refusal(place + ": a map of other keys has no constant");
        String why = SubtypeChecker.misfit(f.declared, c);
        if (why != null) throw refusal(place + ": the constant " + c + " (for " + f.name + ", " + f.declared + ") " + why);
        return c;
    }

    private String string(Object o, String place) {
        if (o == null) return null;
        if (!(o instanceof String)) throw refusal(place + " is a text (not " + o + ")");
        return (String) o;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object o, String place) {
        if (!(o instanceof Map)) throw refusal(place + " is an object (not " + o + ")");
        return (Map<String, Object>) o;
    }
}
