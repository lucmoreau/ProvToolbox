package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * Rust only: on a method that returns a value, says that there can be none, as Java's {@code null} is: it returns {@code Option<T>}.
 *
 * <p>Used for the getters of the interfaces that a catalogue declares, and for those of the beans that implement them: a variable of a
 * template can be without a value. A trait's method has no body from which the emitter could tell. The other languages have
 * {@code null} and ignore this annotation.
 */
public class MaybeAbsent extends RustAnnotation {
    public static final String NAME = "rust:@MaybeAbsent";
    public MaybeAbsent() {
        super(NAME);
    }
}
