package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.configuration.*;
import org.openprovenance.prov.template.compiler.past.Class;
import org.openprovenance.prov.template.compiler.past.Constant;
import org.openprovenance.prov.template.compiler.past.Expression;
import org.openprovenance.prov.template.compiler.past.Method;
import org.openprovenance.prov.template.compiler.past.Variable;
import org.openprovenance.prov.template.compiler.past.Variable.VariableKind;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.compiler.past.type.ParameterizedType;
import org.openprovenance.prov.template.compiler.past.type.TypeName;

import javax.lang.model.element.Modifier;
import java.util.*;
import java.util.function.Supplier;

import static org.openprovenance.prov.template.compiler.common.Constants.GENERATED_VAR_PREFIX;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.*;
import static org.openprovenance.prov.template.compiler.past.Assignment.ASSIGNMENT;
import static org.openprovenance.prov.template.compiler.past.BinaryOp.BINARY_OP;
import static org.openprovenance.prov.template.compiler.past.Constant.CONSTANT;
import static org.openprovenance.prov.template.compiler.past.Definition.DEFINITION;
import static org.openprovenance.prov.template.compiler.past.Field.FIELD;
import static org.openprovenance.prov.template.compiler.past.IfStatement.IF;
import static org.openprovenance.prov.template.compiler.past.Iterator.ITERATOR;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.*;
import static org.openprovenance.prov.template.compiler.past.Parameter.PARAMETER;
import static org.openprovenance.prov.template.compiler.past.Return.RETURN;
import static org.openprovenance.prov.template.compiler.past.ThrowStatement.THROW;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.*;

/**
 * T49 (H2, H3): the record types of the catalogue's {@code records} section, and the typing and conversion of a value that
 * is a record or a list of records (an in-JSON value with {@code @record}, or a field of another record).
 * <p>
 * A record's class has public fields in the declared order and four conversions, all through the runtime {@code JsonText}:
 * {@code toJson()} (a map, the declared fields in order, absent ones left out), static {@code fromJson(map)} (null for null;
 * an absent compulsory field refused by name), and static {@code toJsonList(list)} and {@code fromJsonList(list)} for a
 * list of records. In Rust the class has its fields only: the conversions are not in Rust (design §15.3, H5).
 * <p><b>Experimental:</b> as the rest of T36 and T41.
 */
public class CompilerRecord {

    static final String TO_JSON = "toJson";
    static final String FROM_JSON = "fromJson";
    static final String TO_JSON_LIST = "toJsonList";
    static final String FROM_JSON_LIST = "fromJsonList";

    /** The in-JSON scalar types a record field may have (H1's, as an in-JSON value's); {@code json} with {@code @record} for a record. */
    static final Set<String> SCALARS = Set.of("xsd:int", "xsd:long", "xsd:string", "xsd:boolean", "xsd:float", "xsd:double",
            "xsd:dateTime", "xsd:date", "xsd:decimal");

    private final CompilerUtil compilerUtil;
    private final Map<String, RecordConfig> records = new LinkedHashMap<>();
    private final List<Class> generated = new ArrayList<>();

    public CompilerRecord(ProvFactory pFactory) {
        this.compilerUtil = new CompilerUtil(pFactory);
    }

    public List<Class> getGeneratedClasses() {
        return generated;
    }

    /** Whether the catalogue declares a record. */
    public boolean foundRecord() {
        return !records.isEmpty();
    }

    /**
     * Reads and checks the catalogue's records: names unique, a package each, every field of a known type, every
     * {@code @record} a record of the catalogue, no record containing itself. Called once, before anything is generated.
     */
    public void setRecords(RecordConfig[] declared) {
        records.clear();
        if (declared == null) return;
        for (RecordConfig r : declared) {
            String where = "catalogue records, record " + r.name;
            if (r.name == null || r.name.isBlank()) throw new IllegalArgumentException("T49: catalogue records: a record has no name");
            if (r.package_ == null || r.package_.isBlank()) throw new IllegalArgumentException("T49: " + where + ": no package");
            if (r.fields == null || r.fields.isEmpty()) throw new IllegalArgumentException("T49: " + where + ": no field");
            if (records.put(r.name, r) != null) throw new IllegalArgumentException("T49: " + where + ": declared twice");
        }
        for (RecordConfig r : records.values()) {
            for (Map.Entry<String, RecordConfig.Field> e : r.fields.entrySet()) {
                RecordConfig.Field f = e.getValue();
                String where = "catalogue records, record " + r.name + ", field " + e.getKey();
                if (f == null || f.type == null) throw new IllegalArgumentException("T49: " + where + ": no @type");
                checkTyped(where, f.type, f.record, f.list);
                if (f.input != null && !Set.of("compulsory", "optional").contains(f.input.toLowerCase())) {
                    throw new IllegalArgumentException("T49: " + where + ": @input " + f.input + " is not compulsory or optional");
                }
            }
        }
        for (String name : records.keySet()) noCycle(name, new LinkedHashSet<>());
    }

    /** Refuses a value whose {@code @record} is not a record of the catalogue (an in-JSON value; the splitter checked the rest). */
    public void checkValue(String where, String type, String record, Boolean list) {
        checkTyped(where, type, record, list);
    }

    private void checkTyped(String where, String type, String record, Boolean list) {
        if (record == null) {
            if (list != null && "json".equals(type)) throw new IllegalArgumentException("T49: " + where + ": @list on json without @record (a list is of records or of a scalar type)");
            if (!SCALARS.contains(type) && !"json".equals(type)) throw new IllegalArgumentException("T49: " + where + ": @type " + type + " is not one of " + new TreeSet<>(SCALARS) + " or json");
            return;
        }
        if (!"json".equals(type)) throw new IllegalArgumentException("T49: " + where + ": @record with @type " + type + ": a record is the content of a json value");
        if (!records.containsKey(record)) throw new IllegalArgumentException("T49: " + where + ": @record " + record + " is not a record of the catalogue's records " + records.keySet());
    }

    private void noCycle(String name, LinkedHashSet<String> path) {
        if (!path.add(name)) throw new IllegalArgumentException("T49: catalogue records: record " + name + " contains itself (" + String.join(" > ", path) + " > " + name + ")");
        for (RecordConfig.Field f : records.get(name).fields.values()) {
            if (f.record != null) noCycle(f.record, path);
        }
        path.remove(name);
    }

    // ---- types ---------------------------------------------------------------------------------------------------------

    public ClassName recordType(String name) {
        RecordConfig r = records.get(name);
        if (r == null) throw new IllegalStateException("T49: no record " + name + " (the check should have refused it)");
        return get(r.name, r.package_);
    }

    /** The PAST type of a value: its in-JSON scalar type (or a list of it, H6), else (a {@code json} value with a record) the record or a list of it. */
    public TypeName typeOf(String type, String record, boolean list) {
        if (record == null) {
            ClassName scalar = compilerUtil.getPastClassForInJsonType(type);
            return list ? ParameterizedType.get(LIST, scalar) : scalar;
        }
        ClassName r = recordType(record);
        return list ? ParameterizedType.get(LIST, r) : r;
    }

    // ---- conversions, as expressions -----------------------------------------------------------------------------------------

    /** What the carrier (or a record's map) keeps for a value: the value itself, its text (decimal, date), its JSON (record, list). */
    Expression toJsonValue(Variable value, String type, String record, boolean list) {
        if (record != null) {
            return list ? METHOD_CALL(recordType(record), TO_JSON_LIST, List.of(value)) : METHOD_CALL(value, TO_JSON, List.of());
        }
        if (list) {   // T49 (H6): a list of scalars as a JSON array, decimals as their digits and dates ISO
            switch (type) {
                case "xsd:decimal": return METHOD_CALL(CompilerSubtype.JSON_TEXT, "decimals", List.of(value));
                case "xsd:date": return METHOD_CALL(CompilerSubtype.JSON_TEXT, "dates", List.of(value));
                default: return value;
            }
        }
        switch (type) {
            case "json": return METHOD_CALL(CompilerSubtype.JSON_TEXT, "parse", List.of(value));
            case "xsd:decimal": return METHOD_CALL(CompilerSubtype.JSON_TEXT, "decimal", List.of(value));
            case "xsd:date": return METHOD_CALL(CompilerSubtype.JSON_TEXT, "date", List.of(value));
            default: return value;
        }
    }

    /** The value read from a map's member. */
    Expression fromJsonValue(Variable map, String key, String type, String record, boolean list) {
        if (record != null) {
            return list
                    ? METHOD_CALL(recordType(record), FROM_JSON_LIST, List.of(METHOD_CALL(CompilerSubtype.JSON_TEXT, "getList", List.of(map, CONSTANT(key)))))
                    : METHOD_CALL(recordType(record), FROM_JSON, List.of(METHOD_CALL(CompilerSubtype.JSON_TEXT, "getObject", List.of(map, CONSTANT(key)))));
        }
        return METHOD_CALL(CompilerSubtype.JSON_TEXT, list ? listGetter(type) : CompilerSubtype.getter(type), List.of(map, CONSTANT(key)));
    }

    /** T49 (H6): the runtime's reader of a list of a scalar type. */
    static String listGetter(String type) {
        switch (type) {
            case "xsd:int": return "getIntegers";
            case "xsd:long": return "getLongs";
            case "xsd:double": return "getDoubles";
            case "xsd:float": return "getFloats";
            case "xsd:boolean": return "getBooleans";
            case "xsd:decimal": return "getDecimals";
            case "xsd:date": return "getDates";
            default: return "getStrings";   // xsd:string, xsd:dateTime
        }
    }

    // ---- the record classes ----------------------------------------------------------------------------------------------

    public List<SpecificationFile> generateRecords(TemplatesProjectConfiguration configs, Locations locations) {
        List<SpecificationFile> res = new ArrayList<>();
        for (RecordConfig r : records.values()) res.add(generateRecord(configs, locations, r));
        return res;
    }

    private SpecificationFile generateRecord(TemplatesProjectConfiguration configs, Locations locations, RecordConfig r) {
        StackTraceElement stackTraceElement = compilerUtil.thisMethodAndLine();
        ClassName self = recordType(r.name);
        String where = "record " + r.name;

        Class pastClass = compilerUtil.getPastFactory().CLASS(self.simpleName).MODIFIERS(Modifier.PUBLIC)
                .COMMENT("The record $N of the catalogue$L.\n", r.name, r.documentation == null ? "" : ": " + r.documentation)
                .COMMENT("It is kept as a JSON object inside a text variable; $N and $N convert it to and from the object.\n", TO_JSON, FROM_JSON);
        Class rustClass = compilerUtil.getPastFactory().CLASS(self.simpleName).MODIFIERS(Modifier.PUBLIC)
                .COMMENT("The record $N of the catalogue$L. Its conversions are not in Rust (T49, H5).\n", r.name, r.documentation == null ? "" : ": " + r.documentation);
        for (Map.Entry<String, RecordConfig.Field> e : r.fields.entrySet()) {
            RecordConfig.Field f = e.getValue();
            TypeName t = typeOf(f.type, f.record, f.isList());
            String doc = String.format("%s: %s (%s)\n", e.getKey(), f.documentation == null ? CompilerBeanGenerator.JAVADOC_NO_DOCUMENTATION : f.documentation, f.isCompulsory() ? "compulsory" : "optional");
            pastClass.FIELDS(FIELD(e.getKey(), t).MODIFIERS(Modifier.PUBLIC).COMMENT("$L", doc));
            rustClass.FIELDS(FIELD(e.getKey(), t).MODIFIERS(Modifier.PUBLIC).COMMENT("$L", doc));
        }

        // toJson
        String map = GENERATED_VAR_PREFIX + "map";
        Method toJson = METHOD(TO_JSON).MODIFIERS(Modifier.PUBLIC).RETURNS(MAP_STRING_OBJECT)
                .COMMENT("This record as a JSON object: its fields in the declared order, an absent (null) field left out.\n")
                .commentFileLocation();
        toJson.BODY(DEFINITION(MAP_STRING_OBJECT, VARIABLE(map), METHOD_CALL(CompilerSubtype.JSON_TEXT, "newObject", List.of())));
        for (Map.Entry<String, RecordConfig.Field> e : r.fields.entrySet()) {
            RecordConfig.Field f = e.getValue();
            Variable field = VARIABLE(e.getKey(), VariableKind.FIELD_VARIABLE);
            toJson.BODY(IF(BINARY_OP(VARIABLE(e.getKey(), VariableKind.FIELD_VARIABLE), "!=", Constant.getNull()),
                    List.of(METHOD_CALL(VARIABLE(map), "put", List.of(CONSTANT(e.getKey()), toJsonValue(field, f.type, f.record, f.isList())))), List.of()));
        }
        toJson.BODY(RETURN(VARIABLE(map)));

        // fromJson
        String rec = GENERATED_VAR_PREFIX + "record";
        Method fromJson = METHOD(FROM_JSON).MODIFIERS(Modifier.PUBLIC, Modifier.STATIC).RETURNS(self).PARAMETER(MAP_STRING_OBJECT, map)
                .COMMENT("The record a JSON object holds; null for null. Refused when a compulsory field is absent.\n")
                .commentFileLocation();
        fromJson.BODY(IF(BINARY_OP(VARIABLE(map), "==", Constant.getNull()), List.of(RETURN(Constant.getNull())), List.of()));
        fromJson.BODY(DEFINITION(self, VARIABLE(rec), CONSTRUCTOR_CALL(self, List.of())));
        for (Map.Entry<String, RecordConfig.Field> e : r.fields.entrySet()) {
            RecordConfig.Field f = e.getValue();
            fromJson.BODY(ASSIGNMENT(METHOD_CALL(VARIABLE(rec), e.getKey()), fromJsonValue(VARIABLE(map), e.getKey(), f.type, f.record, f.isList())));
        }
        for (Map.Entry<String, RecordConfig.Field> e : r.fields.entrySet()) {
            if (!e.getValue().isCompulsory()) continue;
            fromJson.BODY(IF(BINARY_OP(METHOD_CALL(VARIABLE(rec), e.getKey()), "==", Constant.getNull()),
                    List.of(THROW(CONSTRUCTOR_CALL(ILLEGAL_ARGUMENT_EXCEPTION, List.of(CONSTANT("T49: " + where + ": the compulsory field " + e.getKey() + " is absent"))))),
                    List.of()));
        }
        fromJson.BODY(RETURN(VARIABLE(rec)));

        // toJsonList, fromJsonList
        TypeName listOfSelf = ParameterizedType.get(LIST, self);
        TypeName listOfObject = ParameterizedType.get(LIST, OBJECT);
        String list = GENERATED_VAR_PREFIX + "list";
        String res = GENERATED_VAR_PREFIX + "res";
        String element = GENERATED_VAR_PREFIX + "element";
        Method toJsonList = METHOD(TO_JSON_LIST).MODIFIERS(Modifier.PUBLIC, Modifier.STATIC).RETURNS(listOfObject).PARAMETER(listOfSelf, list)
                .COMMENT("A list of these records as a JSON array; null for null.\n")
                .commentFileLocation();
        toJsonList.BODY(IF(BINARY_OP(VARIABLE(list), "==", Constant.getNull()), List.of(RETURN(Constant.getNull())), List.of()));
        toJsonList.BODY(DEFINITION(listOfObject, VARIABLE(res), CONSTRUCTOR_CALL(ARRAY_LIST_GENERICS, List.of())));
        toJsonList.BODY(ITERATOR(PARAMETER(element, self), VARIABLE(list))
                .BODY(METHOD_CALL(VARIABLE(res), "add", METHOD_CALL(VARIABLE(element), TO_JSON, List.of()))));
        toJsonList.BODY(RETURN(VARIABLE(res)));

        Method fromJsonList = METHOD(FROM_JSON_LIST).MODIFIERS(Modifier.PUBLIC, Modifier.STATIC).RETURNS(listOfSelf).PARAMETER(listOfObject, list)
                .COMMENT("The records of a JSON array; null for null. Refused when an element is not an object or lacks a compulsory field.\n")
                .commentFileLocation();
        fromJsonList.BODY(IF(BINARY_OP(VARIABLE(list), "==", Constant.getNull()), List.of(RETURN(Constant.getNull())), List.of()));
        fromJsonList.BODY(DEFINITION(listOfSelf, VARIABLE(res), CONSTRUCTOR_CALL(ARRAY_LIST_GENERICS, List.of())));
        fromJsonList.BODY(ITERATOR(PARAMETER(element, OBJECT), VARIABLE(list))
                .BODY(METHOD_CALL(VARIABLE(res), "add",
                        METHOD_CALL(self, FROM_JSON, List.of(METHOD_CALL(CompilerSubtype.JSON_TEXT, "element", List.of(VARIABLE(element), CONSTANT(where))))))));
        fromJsonList.BODY(RETURN(VARIABLE(res)));

        pastClass.METHOD(toJson);
        pastClass.METHOD(fromJson);
        pastClass.METHOD(toJsonList);
        pastClass.METHOD(fromJsonList);
        generated.add(pastClass);

        String packge = self.packge;
        String directory = locations.convertToDirectory(packge);
        Supplier<Boolean> pythonGenerator = () -> generatePython(pastClass, packge, locations, stackTraceElement);
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, packge, configs, directory, stackTraceElement, compilerUtil);
        Supplier<Boolean> jsGenerator = () -> generateJavaScript(pastClass, packge, locations, stackTraceElement);
        Supplier<Boolean> rustGenerator = () -> generateRust(rustClass, packge, locations, stackTraceElement);
        return new SpecificationFile(javaGenerator, pythonGenerator, jsGenerator, rustGenerator);
    }
}
