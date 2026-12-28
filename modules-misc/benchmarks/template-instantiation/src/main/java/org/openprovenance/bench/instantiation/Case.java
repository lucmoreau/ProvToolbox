package org.openprovenance.bench.instantiation;

import org.openprovenance.book.fs.File_approvingBuilder;
import org.openprovenance.book.fs.File_splittingBuilder;
import org.openprovenance.book.fs.File_transformingBuilder;
import org.openprovenance.prov.interop.InteropFramework;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.model.interop.Formats;
import org.openprovenance.prov.template.core.Bindings;
import org.openprovenance.prov.template.core.Instantiater;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * One template and one set of values, held in memory: the template as a {@link Document}, its bindings, the values as
 * the compiled template takes them. Everything is read and built here, before any measurement.
 * <p>
 * A generated generator's parameters are in the order of the compiler's variable tables: the calls below are written
 * out by hand, without reflection, and {@link #check} proves them right by comparing documents.
 */
final class Case {
    private static final String TEMPLATES =
            "META-INF/resources/webjars/provenance-templates-library/0.1.0-SNAPSHOT/templates/org/openprovenance/templates/fs/";
    private static final String TIME = "2026-11-06T10:15:30Z";
    private static final String START = "2026-11-06T10:00:00Z";
    private static final String END = "2026-11-06T10:15:00Z";
    private static final Map<String, String> PREFIXES = Map.of(
            "file", "http://example.org/file/", "act", "http://example.org/activity/", "ag", "http://example.org/agent/",
            "method", "http://example.org/method/", "rel", "http://example.org/relation/", "doc", "http://example.org/doc/",
            "score", "http://example.org/score/", "rec", "http://example.org/record/",
            "xsd", "http://www.w3.org/2001/XMLSchema#");

    final String name;
    final ProvFactory pf;
    final Document template;
    final Bindings bindings;
    /** No warnings to print (I/O), and none that remove the bound variables from the bindings, as the default does. */
    final Instantiater instantiater;
    /** The compiled template, on the same values as {@link #bindings}: already qualified names. */
    final Supplier<Document> generator;
    /** The compiled template as applications call it, from raw integers and strings; a smaller document (see the benchmark). */
    final Supplier<Document> make;

    private final Map<String, String> ids = new LinkedHashMap<>();
    private final Map<String, String> texts = new LinkedHashMap<>();

    Case(String name, ProvFactory pf) throws IOException {
        this.name = name;
        this.pf = pf;
        this.instantiater = new Instantiater(pf, false, false, false, false, false);
        switch (name) {
            case "file_transforming": {
                ids("file:1", "file", "file:2", "transformed_file", "method:3", "method", "ag:4", "engineer",
                        "act:5", "transforming", "rel:6", "asc", "rel:7", "attr", "rel:8", "gen");
                texts.put("filename", "out.csv");
                texts.put("path", "/data/out.csv");
                texts.put("time", TIME);
                activityTimes();
                File_transformingBuilder b = new File_transformingBuilder(pf);
                QualifiedName method = q("method"), engineer = q("engineer"), asc = q("asc"), file = q("file"),
                        attr = q("attr"), bundle = bundle(), gen = q("gen"), transforming = q("transforming"),
                        transformed = q("transformed_file");
                generator = () -> b.generator(method, engineer, asc, file, attr, bundle, gen, transforming, transformed,
                        START, null, null, END, "/data/out.csv", TIME, "out.csv", null, null);
                make = () -> b.make(2, "out.csv", 1, 3, 4, 5, "/data/out.csv", TIME, START, END);
                break;
            }
            case "file_splitting": {
                ids("file:1", "file", "file:2", "split_file1", "file:3", "split_file2", "method:4", "method",
                        "ag:5", "engineer", "act:6", "splitting");
                texts.put("filename1", "train.csv");
                texts.put("filename2", "test.csv");
                texts.put("path1", "/data/train.csv");
                texts.put("path2", "/data/test.csv");
                activityTimes();
                File_splittingBuilder b = new File_splittingBuilder(pf);
                QualifiedName method = q("method"), engineer = q("engineer"), file = q("file"), bundle = bundle(),
                        splitting = q("splitting"), split2 = q("split_file2"), split1 = q("split_file1");
                generator = () -> b.generator(method, engineer, file, bundle, splitting, split2, split1,
                        null, "/data/train.csv", null, END, START, null, "test.csv", null, null, "train.csv", null, "/data/test.csv");
                make = () -> b.make(2, "train.csv", 3, "test.csv", 1, 4, 5, 6, "/data/train.csv", "/data/test.csv", TIME, START, END);
                break;
            }
            case "file_approving": {
                ids("file:1", "pipeline", "file:2", "approved_pipeline", "score:3", "score", "rec:4", "approval_record",
                        "method:5", "approval_method", "ag:6", "manager", "act:7", "approving",
                        "rel:8", "der1", "rel:9", "der2", "rel:10", "der3", "rel:11", "der4");
                texts.put("filename", "pipeline.bin");
                texts.put("path", "/models/pipeline.bin");
                texts.put("signature", "c2lnbmF0dXJl");
                texts.put("time", TIME);
                activityTimes();
                File_approvingBuilder b = new File_approvingBuilder(pf);
                QualifiedName der3 = q("der3"), approving = q("approving"), record = q("approval_record"), bundle = bundle(),
                        approved = q("approved_pipeline"), pipeline = q("pipeline"), der4 = q("der4"), der1 = q("der1"),
                        score = q("score"), method = q("approval_method"), der2 = q("der2"), manager = q("manager");
                generator = () -> b.generator(der3, approving, record, bundle, approved, pipeline, der4, der1, score, method, der2, manager,
                        null, null, END, "/models/pipeline.bin", "pipeline.bin", START, null, null, null, TIME, null, "c2lnbmF0dXJl");
                make = () -> b.make(2, "pipeline.bin", 1, 4, 3, 5, 6, 7, "c2lnbmF0dXJl", "/models/pipeline.bin", TIME, START, END);
                break;
            }
            default:
                throw new IllegalArgumentException("no case for template " + name);
        }
        this.template = readTemplate(name.replace('_', '-') + ".provn");
        this.bindings = Bindings.fromStream(Bindings.mapper,
                new ByteArrayInputStream(bindingsJson().getBytes(StandardCharsets.UTF_8)));
    }

    Document algorithm() {
        return instantiater.instantiate(template, bindings);
    }

    private void activityTimes() {
        // Times as text: a binding's value is xsd:string, xsd:int or xsd:boolean (DescriptorUtils.newValue).
        texts.put("startTime", START);
        texts.put("endTime", END);
    }

    private void ids(String... idThenVariable) {
        for (int i = 0; i < idThenVariable.length; i += 2) ids.put(idThenVariable[i + 1], idThenVariable[i]);
    }

    private QualifiedName qn(String id) {
        int colon = id.indexOf(':');
        String prefix = id.substring(0, colon);
        return pf.newQualifiedName(PREFIXES.get(prefix), id.substring(colon + 1), prefix);
    }

    private QualifiedName q(String variable) {
        return qn(ids.get(variable));
    }

    private QualifiedName bundle() {
        return qn("doc:b");
    }

    private Document readTemplate(String resource) throws IOException {
        try (InputStream is = Case.class.getClassLoader().getResourceAsStream(TEMPLATES + resource)) {
            if (is == null) throw new IOException("no template " + TEMPLATES + resource);
            return new InteropFramework(pf).readDocument(is, Formats.ProvFormat.PROVN);
        }
    }

    private String bindingsJson() {
        StringBuilder var = new StringBuilder();
        ids.forEach((v, id) -> var.append(var.length() == 0 ? "" : ",").append(quote(v))
                .append(":[{\"@id\":").append(quote(id)).append("}]"));
        texts.forEach((v, text) -> var.append(",").append(quote(v))
                .append(":[[{\"@value\":").append(quote(text)).append(",\"@type\":\"xsd:string\"}]]"));
        StringBuilder context = new StringBuilder();
        PREFIXES.forEach((p, uri) -> context.append(context.length() == 0 ? "" : ",").append(quote(p)).append(":").append(quote(uri)));
        return "{\"var\":{" + var + "},\"vargen\":{\"b\":[{\"@id\":\"doc:b\"}]},\"context\":{" + context + "}}";
    }

    private static String quote(String s) {
        return '"' + s + '"';
    }
}
