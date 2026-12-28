import org.openprovenance.prov.model.*;
import org.openprovenance.prov.viz.QualifiedFormats;

import javax.xml.datatype.XMLGregorianCalendar;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Writes random documents, in a neutral form and as Java serialises them, for the tests of the Rust crate prov-model.
 * Arguments: the file, how many sets of documents, the seed (or "random"), and maybe "small", for sets small
 * enough for the repository. Every other set names the same few things, with prefixes that clash.
 *
 * <p>A set is one to three documents. Its files are those of the first document alone, and those of all of them merged, as the template
 * service does (TemplateQuery.constructDocument).
 */
public class Documents {
    static final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();
    static final Name name = pf.getName();

    static final String[] NAMESPACES = {"http://a.org/", "http://b.org/ns#", "urn:x:", "https://openprovenance.org/ns/openprov#", NamespacePrefixMapper.PROV_NS, "http://example.org/very/long/namespace/"};
    static final String[] PREFIXES = {"a", "bb", "x", "openprov", "prov", "ex"};
    static final String[] LOCALS = {"e1", "e2", "entity/12", "Aa", "BB", "\\=q", "été", "z.", "activity", "hadActivity", "generation", "asItem", "n-1", "42", "p%20q", "type2", "hadUsage", "usage", "hadPreviousEntity", "p_back%5Cslash", "x\\(y%3Cz%3e", "u\\u0041\\u1F600", "a\\qb%2F", "a\\/b"};
    static final String[] TEXTS = {"", "plain", "two words", "q\"uote", "back\\slash", "line\nbreak", "tab\there", "é ü 日本", "emoji 😀", "</script>", "ctrl\u0001", "\u2028sep", "\u007f", "1", "Aa", "BB", "AaAa", "BBBB", "AaBB", "cr\r\nlf", "a long text, of more than a hundred characters, which the box of a drawing cuts: and at a cut, pair\ud83d\ude00\ud83d\ude00\ud83d\ude00"};
    static final String[] TIMES = {"2026-12-24T16:26:25.005Z", "2026-07-01T10:00:00Z", "2024-02-29T23:59:59.9+05:30", "2020-01-01T00:00:00"};
    static final double[] DOUBLES = {0.1, 1e10, 1.0, 1e-5, 3.0E100, 123456789.125, -0.0, 1e7, 1e-3, 9999999.0};

    static Random random;
    static boolean small;
    static boolean colliding;
    static boolean looks;

    public static void main(String[] args) throws IOException {
        final int sets = Integer.parseInt(args[1]);
        final long seed = args[2].equals("random") ? System.nanoTime() : Long.parseLong(args[2]);
        System.out.println("prov-model: " + sets + " sets of documents, seed " + seed);
        random = new Random(seed);
        small = args.length > 3 && args[3].equals("small");
        final StringJoiner result = new StringJoiner(",\n", "[\n", "\n]\n");
        for (int i = 0; i < sets; i++) {
            colliding = i % 2 == 1;
            looks = i % 3 == 0; // the documents ask for colours, styles, sizes
            final List<Document> documents = new ArrayList<>();
            for (int n = 1 + random.nextInt(3); n > 0; n--) documents.add(document(1 + random.nextInt(small ? 6 : i % 10 == 0 ? 300 : 25)));
            result.add(set(documents));
        }
        Files.createDirectories(Path.of(args[0]).toAbsolutePath().getParent());
        Files.writeString(Path.of(args[0]), result.toString());
    }

    /** The set in its neutral form, and what Java writes of it */
    static String set(List<Document> documents) throws IOException {
        final StringJoiner neutral = new StringJoiner(",\n", "[", "]");
        for (Document document : documents) neutral.add(neutral(document));
        final String direct = files(documents.get(0));
        final IndexedDocument merged = new IndexedDocument(pf, pf.newDocument());
        for (Document document : documents) merged.merge(document);
        return "{\"documents\": " + neutral + ",\n \"direct\": " + direct + ",\n \"merged\": " + files(merged.toDocument()) + "}";
    }

    static final org.openprovenance.prov.core.jsonld11.serialization.ProvSerialiser jsonld = new org.openprovenance.prov.core.jsonld11.serialization.ProvSerialiser();
    static final org.openprovenance.prov.notation.ProvSerialiser provn = new org.openprovenance.prov.notation.ProvSerialiser(pf);

    interface Writer {
        void write(OutputStream out) throws IOException;
    }

    static String files(Document document) throws IOException {
        return "{\"jsonld\": " + written(out -> jsonld.serialiseDocument(out, document, true))
                + ",\n  \"provn\": " + written(out -> provn.serialiseDocument(out, document, true))
                + ",\n  \"dot\": " + drawn(document, 100, false, false)
                + ",\n  \"dot-whole\": " + drawn(document, null, false, false)
                + ",\n  \"qualified\": " + drawn(document, QualifiedFormats.QUALIFIED_MAX_STRING_LENGTH, true, false)
                + ",\n  \"qualified-inv\": " + drawn(document, QualifiedFormats.QUALIFIED_MAX_STRING_LENGTH, true, true) + "}";
    }

    /** The document for Graphviz; null when Java fails: a dot:size that is not a number, a name with an escape that is none, a reference
     *  to a statement that is not a name */
    static String drawn(Document document, Integer longest, boolean qualified, boolean invalidation) throws IOException {
        try {
            return written(out -> new org.openprovenance.prov.dot.ProvSerialiser(pf, "dot", longest, qualified, invalidation).serialiseDocument(out, document, true));
        } catch (IllegalArgumentException | ClassCastException e) {
            return "null";
        }
    }

    static String written(Writer writer) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.write(out);
        return json(out.toString(StandardCharsets.UTF_8));
    }

    // ---- the neutral form: {"kind", "names": [id, arguments], "times", "attributes": [[element, type, value]]}, a name being [namespace, local, prefix]

    static String neutral(Document document) {
        final StringJoiner items = new StringJoiner(",\n  ", "[", "]");
        for (StatementOrBundle item : document.getStatementOrBundle()) {
            if (item instanceof Bundle) {
                final StringJoiner statements = new StringJoiner(",\n  ", "[", "]");
                for (Statement statement : ((Bundle) item).getStatement()) statements.add(neutral(statement));
                items.add("{\"kind\": \"Bundle\", \"names\": [" + json(((Bundle) item).getId()) + "], \"statements\": " + statements + "}");
            } else items.add(neutral((Statement) item));
        }
        return items.toString();
    }

    static String neutral(Statement statement) {
        final List<QualifiedName> names = new ArrayList<>();
        final List<XMLGregorianCalendar> times = new ArrayList<>();
        names.add(statement instanceof Identifiable ? ((Identifiable) statement).getId() : null);
        if (statement instanceof Activity) {
            times.add(((Activity) statement).getStartTime());
            times.add(((Activity) statement).getEndTime());
        } else if (statement instanceof Used) {
            final Used s = (Used) statement;
            names.addAll(Arrays.asList(s.getActivity(), s.getEntity()));
            times.add(s.getTime());
        } else if (statement instanceof WasGeneratedBy) {
            final WasGeneratedBy s = (WasGeneratedBy) statement;
            names.addAll(Arrays.asList(s.getEntity(), s.getActivity()));
            times.add(s.getTime());
        } else if (statement instanceof WasInvalidatedBy) {
            final WasInvalidatedBy s = (WasInvalidatedBy) statement;
            names.addAll(Arrays.asList(s.getEntity(), s.getActivity()));
            times.add(s.getTime());
        } else if (statement instanceof WasStartedBy) {
            final WasStartedBy s = (WasStartedBy) statement;
            names.addAll(Arrays.asList(s.getActivity(), s.getTrigger(), s.getStarter()));
            times.add(s.getTime());
        } else if (statement instanceof WasEndedBy) {
            final WasEndedBy s = (WasEndedBy) statement;
            names.addAll(Arrays.asList(s.getActivity(), s.getTrigger(), s.getEnder()));
            times.add(s.getTime());
        } else if (statement instanceof WasDerivedFrom) {
            final WasDerivedFrom s = (WasDerivedFrom) statement;
            names.addAll(Arrays.asList(s.getGeneratedEntity(), s.getUsedEntity(), s.getActivity(), s.getGeneration(), s.getUsage()));
        } else if (statement instanceof WasAssociatedWith) {
            final WasAssociatedWith s = (WasAssociatedWith) statement;
            names.addAll(Arrays.asList(s.getActivity(), s.getAgent(), s.getPlan()));
        } else if (statement instanceof WasAttributedTo) {
            final WasAttributedTo s = (WasAttributedTo) statement;
            names.addAll(Arrays.asList(s.getEntity(), s.getAgent()));
        } else if (statement instanceof ActedOnBehalfOf) {
            final ActedOnBehalfOf s = (ActedOnBehalfOf) statement;
            names.addAll(Arrays.asList(s.getDelegate(), s.getResponsible(), s.getActivity()));
        } else if (statement instanceof WasInformedBy) {
            final WasInformedBy s = (WasInformedBy) statement;
            names.addAll(Arrays.asList(s.getInformed(), s.getInformant()));
        } else if (statement instanceof WasInfluencedBy) {
            final WasInfluencedBy s = (WasInfluencedBy) statement;
            names.addAll(Arrays.asList(s.getInfluencee(), s.getInfluencer()));
        } else if (statement instanceof SpecializationOf) {
            final SpecializationOf s = (SpecializationOf) statement;
            names.addAll(Arrays.asList(s.getSpecificEntity(), s.getGeneralEntity()));
        } else if (statement instanceof AlternateOf) {
            final AlternateOf s = (AlternateOf) statement;
            names.addAll(Arrays.asList(s.getAlternate1(), s.getAlternate2()));
        } else if (statement instanceof HadMember) {
            final HadMember s = (HadMember) statement;
            names.add(s.getCollection());
            names.addAll(s.getEntity());
        } else if (!(statement instanceof Element)) throw new UnsupportedOperationException(statement.getClass().getName());

        final StringJoiner attributes = new StringJoiner(", ", "[", "]");
        if (statement instanceof org.openprovenance.prov.vanilla.HasAttributes)
            for (Attribute a : ((org.openprovenance.prov.vanilla.HasAttributes) statement).getAttributes())
                attributes.add("[" + json(a.getElementName()) + ", " + json(a.getType()) + ", " + value(a.getValue()) + "]");
        final StringJoiner namesText = new StringJoiner(", ", "[", "]");
        for (QualifiedName n : names) namesText.add(json(n));
        final StringJoiner timesText = new StringJoiner(", ", "[", "]");
        for (XMLGregorianCalendar t : times) timesText.add(json(t == null ? null : t.toString()));
        return "{\"kind\": " + json(statement.getClass().getSimpleName()) + ", \"names\": " + namesText + ", \"times\": " + timesText + ", \"attributes\": " + attributes + "}";
    }

    static String value(Object value) {
        if (value instanceof QualifiedName) return "{\"name\": " + json((QualifiedName) value) + "}";
        if (value instanceof LangString) return "{\"text\": " + json(((LangString) value).getValue()) + ", \"lang\": " + json(((LangString) value).getLang()) + "}";
        return json(value.toString());
    }

    static String json(QualifiedName n) {
        return n == null ? "null" : "[" + json(n.getNamespaceURI()) + ", " + json(n.getLocalPart()) + ", " + json(n.getPrefix()) + "]";
    }

    static String json(String text) {
        if (text == null) return "null";
        final StringBuilder result = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < 32 || c > 126) result.append(String.format("\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }

    // ---- random documents

    static String pick(String[] from) {
        return from[random.nextInt(from.length)];
    }

    static QualifiedName aName() {
        if (colliding) return pf.newQualifiedName(NAMESPACES[random.nextInt(2)], "e" + random.nextInt(2), pick(new String[]{"a", "a", "a", "bb"}));
        final int i = random.nextInt(NAMESPACES.length);
        final String local = random.nextInt(3) == 0 ? pick(LOCALS) : "id/" + random.nextInt(small ? 8 : 400);
        final int odd = random.nextInt(80); // sometimes another prefix than usual, sometimes one that another namespace has, sometimes none
        final String prefix = odd < 2 ? "alt" : odd == 2 ? "a" : odd == 3 ? null : PREFIXES[i];
        return pf.newQualifiedName(NAMESPACES[i], local, prefix);
    }

    static QualifiedName maybe() {
        return random.nextInt(4) == 0 ? null : aName();
    }

    static XMLGregorianCalendar aTime() {
        return random.nextInt(3) == 0 ? null : pf.newISOTime(pick(TIMES));
    }

    static Attribute attribute(QualifiedName element) {
        switch (random.nextInt(8)) {
            case 0: return pf.newAttribute(element, aName(), name.PROV_QUALIFIED_NAME);
            case 1: return pf.newAttribute(element, random.nextInt(100) - 50, name.XSD_INT);
            case 2: return pf.newAttribute(element, pf.newInternationalizedString(pick(TEXTS), random.nextBoolean() ? "en" : "fr"), name.PROV_LANG_STRING);
            case 3: return pf.newAttribute(element, DOUBLES[random.nextInt(DOUBLES.length)], name.XSD_DOUBLE);
            case 4: return pf.newAttribute(element, random.nextBoolean(), name.XSD_BOOLEAN);
            case 5: return pf.newAttribute(element, pick(TEXTS), aName()); // a text of any type
            default: return pf.newAttribute(element, pick(TEXTS), name.XSD_STRING);
        }
    }

    static final String[] HINTS = {"fillcolor", "color", "style", "url", "tooltip"};
    static final String[] LOOKS = {"red", "#00FF00", "dotted", "dashed , bold,, filled,dashed", " , ", "http://a.org/?x=1&y=<2>", "<b>", "q\"uote", "back\\", "", "\u00a0,\u001c,bold"};

    /** What a document asks of its drawing */
    static Attribute look() {
        final String hint = pick(HINTS);
        if (random.nextInt(small ? 60 : 400) == 0) return pf.newAttribute(NAMESPACES[0], "\\u00g1", "a", 1, name.XSD_INT);
        if (random.nextInt(8) == 0) return pf.newAttribute(NamespacePrefixMapper.SUMMARY_NS, "size", "sum", random.nextInt(50), name.XSD_INT);
        if (random.nextInt(4) == 0) return random.nextInt(small ? 8 : 60) == 0
                ? pf.newAttribute(NamespacePrefixMapper.DOT_NS, "size", "dot", pick(new String[]{"2", "large"}), name.XSD_STRING)
                : pf.newAttribute(NamespacePrefixMapper.DOT_NS, "size", "dot", DOUBLES[random.nextInt(DOUBLES.length)], name.XSD_DOUBLE);
        if (random.nextInt(6) == 0) return pf.newAttribute(NamespacePrefixMapper.DOT_NS, hint, "dot", aName(), name.PROV_QUALIFIED_NAME);
        return pf.newAttribute(NamespacePrefixMapper.DOT_NS, hint, "dot", random.nextInt(20) == 0 ? "long\ud83d\ude00".repeat(400) : pick(LOOKS), name.XSD_STRING);
    }

    static final String[] REFERRING = {NamespacePrefixMapper.OPENPROV_NS, NamespacePrefixMapper.PROV_EXT_NS, NamespacePrefixMapper.LEGACY_PROV_EXT_NS};
    static final String[] REFERENCES = {"generation", "usage", "association", "hadUsage", "hadGeneration", "Aa", "BB"};

    /** An attribute of a relation: one of a namespace whose attributes refer to statements has a name for value, but for a few, with which
     *  Java's qualified drawings fail */
    static Attribute ofRelation() {
        final boolean refers = random.nextInt(5) == 0;
        final QualifiedName element = refers ? pf.newQualifiedName(REFERRING[random.nextInt(3)], pick(REFERENCES), "ref" + random.nextInt(2)) : aName();
        if ((refers || element.getNamespaceURI().equals(NamespacePrefixMapper.OPENPROV_NS)) && random.nextInt(small ? 60 : 1000) > 0) return pf.newAttribute(element, aName(), name.PROV_QUALIFIED_NAME);
        return attribute(element);
    }

    /** @param own the attributes that the statement has beside the common ones: L a location, R a role, V a value */
    static List<Attribute> attributes(String own) {
        final List<Attribute> result = new LinkedList<>();
        final boolean relation = own.isEmpty() || own.contains("R");
        for (int n = random.nextInt(6); n > 0; n--) {
            switch (random.nextInt(6)) {
                case 0: result.add(pf.newAttribute(name.PROV_LABEL, pf.newInternationalizedString(pick(TEXTS), random.nextBoolean() ? "en" : null), name.XSD_STRING)); break;
                case 1: if (own.contains("L")) result.add(attribute(name.PROV_LOCATION)); break;
                case 2: if (own.contains("R")) result.add(attribute(name.PROV_ROLE)); break;
                case 3: if (own.contains("V")) result.add(attribute(name.PROV_VALUE)); break;
                case 4: result.add(attribute(name.PROV_TYPE)); break;
                default: result.add(relation ? ofRelation() : attribute(aName()));
            }
        }
        if (looks) for (int n = random.nextInt(4); n > 0; n--) result.add(look());
        if (random.nextInt(small ? 60 : 12) == 0) // enough of them for Java's tables to grow
            for (int i = 0; i < 20; i++) {
                result.add(attribute(name.PROV_TYPE));
                result.add(relation ? ofRelation() : attribute(aName()));
            }
        return result;
    }

    static Statement statement() {
        switch (random.nextInt(19)) {
            case 0: case 1: case 2: return pf.newEntity(aName(), attributes("LV"));
            case 3: case 4: return pf.newActivity(aName(), aTime(), aTime(), attributes("L"));
            case 5: return pf.newAgent(aName(), attributes("L"));
            case 6: return pf.newUsed(maybe(), aName(), maybe(), aTime(), attributes("LR"));
            case 7: return pf.newWasGeneratedBy(maybe(), aName(), maybe(), aTime(), attributes("LR"));
            case 8: return pf.newWasInvalidatedBy(maybe(), aName(), maybe(), aTime(), attributes("LR"));
            case 9: return pf.newWasStartedBy(maybe(), aName(), maybe(), maybe(), aTime(), attributes("LR"));
            case 10: return pf.newWasEndedBy(maybe(), aName(), maybe(), maybe(), aTime(), attributes("LR"));
            case 11: return pf.newWasDerivedFrom(maybe(), aName(), aName(), maybe(), maybe(), maybe(), attributes(""));
            case 12: return pf.newWasAssociatedWith(maybe(), aName(), maybe(), maybe(), attributes("R"));
            case 13: return pf.newWasAttributedTo(maybe(), aName(), aName(), attributes(""));
            case 14: return pf.newActedOnBehalfOf(maybe(), aName(), aName(), maybe(), attributes(""));
            case 15: return random.nextBoolean() ? pf.newWasInformedBy(maybe(), aName(), aName(), attributes("")) : pf.newWasInfluencedBy(maybe(), aName(), aName(), attributes(""));
            case 16: return random.nextBoolean() ? pf.newSpecializationOf(aName(), aName()) : pf.newQualifiedSpecializationOf(maybe(), aName(), aName(), attributes(""));
            case 17: return random.nextBoolean() ? pf.newAlternateOf(aName(), aName()) : pf.newQualifiedAlternateOf(maybe(), aName(), aName(), attributes(""));
            default: return random.nextBoolean() ? pf.newHadMember(aName(), random.nextBoolean() ? List.of(aName()) : List.of(aName(), aName(), aName())) : pf.newQualifiedHadMember(maybe(), aName(), new LinkedList<>(List.of(aName(), aName())), attributes(""));
        }
    }

    static Document document(int statements) {
        final Document document = pf.newDocument();
        for (int bundles = random.nextInt(3); bundles > 0; bundles--) {
            final Bundle bundle = pf.newNamedBundle(aName(), pf.newNamespace(), null);
            document.getStatementOrBundle().add(bundle);
            for (int i = 0; i < statements; i++) bundle.getStatement().add(statement());
        }
        if (document.getStatementOrBundle().isEmpty() || random.nextInt(4) == 0)
            for (int i = 0; i < statements; i++) document.getStatementOrBundle().add(statement());
        new ProvUtilities().updateNamespaces(document);
        return document;
    }
}
