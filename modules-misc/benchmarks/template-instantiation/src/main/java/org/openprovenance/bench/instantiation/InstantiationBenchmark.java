package org.openprovenance.bench.instantiation;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.vanilla.ProvFactory;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The cost of instantiating a template: the instantiation algorithm applied to a template and its bindings, against
 * the same template compiled. No I/O in the measured path: the template and the bindings are read and built in memory
 * during set-up, and the resulting document is handed to JMH's blackhole, never serialised or saved.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Benchmark)
@Fork(value = 5, jvmArgs = {"-Xms2g", "-Xmx2g", "-XX:+UseG1GC"})
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class InstantiationBenchmark {

    @Param({"file_transforming", "file_splitting", "file_approving"})
    public String template;

    private Case c;
    private Supplier<Document> generator;
    private Supplier<Document> make;

    @Setup(Level.Trial)
    public void setup() throws IOException {
        c = new Case(template, new ProvFactory());
        Check.check(c);
        generator = c.generator;
        make = c.make;
    }

    /** The algorithm: the template document and the bindings, both already in memory. */
    @Benchmark
    public Document algorithm() {
        return c.algorithm();
    }

    /** The compiled template, called with the same values, already qualified names. */
    @Benchmark
    public Document compiled() {
        return generator.get();
    }

    /**
     * The compiled template as an application calls it: raw integers and strings, the names built on each call. Not the
     * same document as the two above: make leaves the relations' identifiers and the activity's times out, and gives the
     * bundle a new UUID on each call. Its cost is not comparable with theirs.
     */
    @Benchmark
    public Document compiledFromValues() {
        return make.get();
    }
}
