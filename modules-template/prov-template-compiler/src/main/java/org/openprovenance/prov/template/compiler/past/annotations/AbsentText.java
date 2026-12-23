package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * Rust only: on a method, says that a text it is given, or gives on, can be absent, as Java's {@code null} is.
 *
 * <p>Without it, a text parameter of a trait's method is {@code &str}, and a field {@code Option<String>} of the receiver
 * is passed as {@code self.x.as_deref().unwrap_or_default()}: an absent text arrives as the empty text, and the method
 * cannot tell the two apart. With it:
 * <ul>
 *   <li>on a trait's method, each text parameter is {@code Option<&str>};</li>
 *   <li>on a method that passes fields of its receiver to such a method, an {@code Option<String>} field is passed as
 *       {@code self.x.as_deref()}.</li>
 * </ul>
 * Used for a processor, which takes one argument for each variable of a template, and for the bean's method that calls it:
 * a variable without a value is absent, whatever its type (the other types were already {@code Option<T>}).
 * The other languages have {@code null} and ignore this annotation.
 */
public class AbsentText extends RustAnnotation {
    public static final String NAME = "rust:@AbsentText";
    public AbsentText() {
        super(NAME);
    }
}
