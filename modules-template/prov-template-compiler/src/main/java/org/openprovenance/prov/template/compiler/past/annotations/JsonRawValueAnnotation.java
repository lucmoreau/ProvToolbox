package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * T49 (H8): a field holding the JSON text of a {@code json} value, written as that JSON, not as a string
 * ({@code @JsonRawValue}). Java only: the other emitters ignore it.
 */
public class JsonRawValueAnnotation extends JavaAnnotation {

    public static final String NAME = "java:@JsonRawValue";

    public JsonRawValueAnnotation() {
        super(NAME);
    }
}
