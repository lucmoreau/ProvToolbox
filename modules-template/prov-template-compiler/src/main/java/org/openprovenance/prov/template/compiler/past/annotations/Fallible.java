package org.openprovenance.prov.template.compiler.past.annotations;

/**
 * Rust only: on a method, says that it can refuse what it is given, and that the refusal is an answer for its caller
 * rather than the end of the program.
 *
 * <p>In Rust the method returns {@code Result<T, Box<dyn std::error::Error + Send + Sync>>}: its returns are wrapped in
 * {@code Ok(...)}, a {@code throw} in its body is {@code return Err(...)}, a value of one of its parameters that is absent
 * where one is needed is an {@code Err} too, and a caller that can itself refuse passes the refusal on with {@code ?}.
 *
 * <p>The emitter finds most such methods by itself (a method of a plain class whose body throws, and the methods that
 * call it). The annotation is for a method that has no {@code throw}, yet stops in Rust where Java goes on with
 * {@code null}: the method that gives a composite's element its identifiers reads values that an element may lack.
 * The other languages have exceptions and ignore this annotation.
 */
public class Fallible extends RustAnnotation {
    public static final String NAME = "rust:@Fallible";
    public Fallible() {
        super(NAME);
    }
}
