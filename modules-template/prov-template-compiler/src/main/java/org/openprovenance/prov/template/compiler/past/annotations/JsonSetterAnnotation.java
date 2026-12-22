package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * T49 (H8): a method Jackson calls with a member's value, {@code @JsonSetter("<key>")}. Java only: a class carrying such a
 * method is the Java class's alone.
 */
public class JsonSetterAnnotation extends JavaAnnotation {

    public static final String NAME = "java:@JsonSetter";

    private final String key;

    public JsonSetterAnnotation(String key) {
        super(NAME);
        this.key = key;
    }

    /** The JSON key whose value the method takes. */
    public String getKey() {
        return key;
    }
}
