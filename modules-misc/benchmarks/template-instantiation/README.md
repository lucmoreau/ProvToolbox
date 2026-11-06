# Template instantiation benchmark

What it costs to instantiate a template: the instantiation algorithm (`Instantiater.instantiate`) applied to a template
and its bindings, against the same template compiled (the generated `…Builder.generator`). JMH, single-threaded,
in memory: the template and the bindings are read and built during set-up, the resulting document goes to JMH's
blackhole, never serialised or saved. Logging is off, and set-up fails if anything prints during instantiation.

A self-contained project, not a module of the ProvToolbox build: it depends on `provenance-templates-library`, which
the ProvToolbox build must not. Install that library first (`mvn install` in `provenance-templates`), then:

```bash
mvn -q -DskipTests package
```

```bash
java -cp target/instantiation-benchmarks.jar org.openprovenance.bench.instantiation.Check
```

```bash
java -jar target/instantiation-benchmarks.jar -prof gc
```

The second command checks that the algorithm and the compiled template produce equal documents from the same values,
as every measurement's set-up does. The third runs the benchmarks (5 JVMs, 5 s warm-up and 5 s measured in each, about
8 min) and prints the results; nothing is written to a file.

| benchmark | what it measures |
|---|---|
| `algorithm` | `Instantiater.instantiate(template, bindings)`, both in memory |
| `compiled` | the generated `generator(…)`, the same values already as qualified names; an equal document |
| `compiledFromValues` | the generated `make(…)`, from raw integers and strings: a smaller document (no relation identifiers, no activity times), so not comparable with the other two |

Not measured: parsing a template or bindings, and generating and compiling the template's code at build time. The
algorithm also does more than the compiled template: it expands variables bound to several values, where a generated
generator takes exactly one value per variable.

The generator's parameters are in the compiler's own order, so `Case` writes each call out by hand; the equality check
catches a wrong order. `Instantiater` is built with its warnings off: by default it prints them, and removes the bound
variables from the bindings it is given.
