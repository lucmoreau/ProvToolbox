package org.openprovenance.prov.template.compiler.configuration;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T49 (H2): a record type of the catalogue, declared once in its {@code records} section and named by the {@code @record}
 * of an in-JSON value (or of another record's field). It is no template: it has no table, no bean and no PROV document;
 * the compiler generates a class for it, with public fields in the declared order and two conversions, {@code toJson()}
 * and {@code fromJson(map)}.
 * <p>
 * In the catalogue: {@code {"name": "Line", "package": "com.example.flows", "fields": {"product": {"@type": "xsd:string",
 * "@input": "compulsory"}, "quantity": {"@type": "xsd:decimal"}}}}.
 * <p><b>Experimental:</b> as the rest of T36 and T41, records may change without notice.
 */
public class RecordConfig {
    public String name;
    @JsonProperty("package")
    public String package_;
    public String documentation;
    public Map<String, Field> fields = new LinkedHashMap<>();

    /** A field of a record: a scalar of the in-JSON types, or a record (a list of records with {@code @list}) when {@code @type} is {@code json}. */
    public static class Field {
        @JsonProperty("@type")
        public String type;
        @JsonProperty("@documentation")
        public String documentation;
        /** {@code compulsory} or {@code optional} (the default): an absent compulsory field is refused by {@code fromJson}. */
        @JsonProperty("@input")
        public String input;
        @JsonProperty("@record")
        public String record;
        @JsonProperty("@list")
        public Boolean list;

        public boolean isCompulsory() {
            return "compulsory".equalsIgnoreCase(input);
        }

        public boolean isList() {
            return Boolean.TRUE.equals(list);
        }
    }

    @Override
    public String toString() {
        return "RecordConfig{name='" + name + "', package='" + package_ + "', fields=" + fields.keySet() + "}";
    }
}
