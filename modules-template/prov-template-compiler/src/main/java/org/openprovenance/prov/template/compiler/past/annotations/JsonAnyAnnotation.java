package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * T49 (H8): a map field that takes the JSON members no other field names, and gives them back among the object's members,
 * {@code @JsonAnySetter @JsonAnyGetter}. Java only: the other emitters ignore it.
 */
public class JsonAnyAnnotation extends JavaAnnotation {

    public static final String NAME = "java:@JsonAny";

    public JsonAnyAnnotation() {
        super(NAME);
    }
}
