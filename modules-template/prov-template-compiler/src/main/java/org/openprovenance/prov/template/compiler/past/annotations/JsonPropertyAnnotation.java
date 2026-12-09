package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * T49 (H8): a field named by its JSON key, {@code @JsonProperty("<key>")}, where the field's name (a template variable's) is
 * not the key. Java only: the other emitters ignore it.
 */
public class JsonPropertyAnnotation extends JavaAnnotation {

    public static final String NAME = "java:@JsonProperty";

    private final String key;

    public JsonPropertyAnnotation(String key) {
        super(NAME);
        this.key = key;
    }

    /** The JSON key the field is read from and written to. */
    public String getKey() {
        return key;
    }
}
