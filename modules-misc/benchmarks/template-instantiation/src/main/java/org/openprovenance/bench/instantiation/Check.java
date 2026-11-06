package org.openprovenance.bench.instantiation;

import org.openprovenance.prov.model.interop.Formats;
import org.openprovenance.prov.interop.InteropFramework;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.DocumentEquality;
import org.openprovenance.prov.vanilla.ProvFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;

/**
 * What makes the comparison fair, checked before every measurement: the algorithm and the compiled template produce
 * the same document from the same values, repeated calls give the same result, and neither prints anything.
 */
final class Check {
    private Check() {
    }

    static void check(Case c) {
        PrintStream out = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        Document algorithm, again, compiled;
        System.setOut(new PrintStream(printed));
        try {
            algorithm = c.algorithm();
            again = c.algorithm();
            compiled = c.generator.get();
            c.make.get();
        } finally {
            System.setOut(out);
        }
        if (printed.size() > 0) throw new IllegalStateException(c.name + ": printed during instantiation: " + printed);
        if (!new DocumentEquality().check(algorithm, again)) {
            throw new IllegalStateException(c.name + ": the algorithm's second result differs from its first");
        }
        if (!new DocumentEquality().check(algorithm, compiled)) {
            throw new IllegalStateException(c.name + ": the algorithm and the compiled template differ\n--- algorithm\n"
                    + provn(c, algorithm) + "\n--- compiled\n" + provn(c, compiled));
        }
    }

    private static String provn(Case c, Document d) {
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        new InteropFramework(c.pf).writeDocument(os, d, Formats.ProvFormat.PROVN);
        return os.toString();
    }

    public static void main(String[] args) throws IOException {
        for (String name : new String[]{"file_transforming", "file_splitting", "file_approving"}) {
            Case c = new Case(name, new ProvFactory());
            check(c);
            System.out.println(name + ": algorithm and compiled template agree");
            if (args.length > 0) System.out.println(provn(c, c.algorithm()));
        }
    }
}
