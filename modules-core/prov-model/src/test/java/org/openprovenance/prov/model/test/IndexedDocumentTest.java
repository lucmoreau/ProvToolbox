package org.openprovenance.prov.model.test;

import junit.framework.TestCase;
import org.openprovenance.prov.model.*;
import org.openprovenance.prov.model.extension.QualifiedAlternateOf;
import org.openprovenance.prov.model.extension.QualifiedHadMember;
import org.openprovenance.prov.model.extension.QualifiedSpecializationOf;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Merging the qualified forms of specializationOf, alternateOf and hadMember, which are not influences. */
public class IndexedDocumentTest extends TestCase {

    static final String EX_NS = "http://example.org/";

    final ProvFactory pFactory=new org.openprovenance.prov.vanilla.ProvFactory();

    /** Creates one kind of relation, always between the same two entities. */
    interface Maker {
        Statement make(QualifiedName id, Collection<Attribute> attributes);
    }

    final Maker specialization=(id,attrs) -> pFactory.newQualifiedSpecializationOf(id, q("a"), q("b"), attrs);
    final Maker alternate     =(id,attrs) -> pFactory.newQualifiedAlternateOf(id, q("a"), q("b"), attrs);
    final Maker member        =(id,attrs) -> pFactory.newQualifiedHadMember(id, q("a"), List.of(q("b")), attrs);

    QualifiedName q(String n) {
        return pFactory.newQualifiedName(EX_NS, n, "ex");
    }

    List<Attribute> attrs(String... names) {
        return Arrays.stream(names).map(n -> (Attribute) pFactory.newOther(q(n), q("value-" + n), pFactory.getName().PROV_QUALIFIED_NAME)).toList();
    }

    List<StatementOrBundle> merge(Statement... statements) {
        Document doc=pFactory.newDocument();
        doc.getStatementOrBundle().addAll(Arrays.asList(statements));
        doc.setNamespace(Namespace.gatherNamespaces(doc));
        return new IndexedDocument(pFactory, doc, true).toDocument().getStatementOrBundle();
    }

    Set<String> otherNames(StatementOrBundle s) {
        Set<String> names=new HashSet<>();
        for (Other o: ((HasOther) s).getOther()) names.add(o.getElementName().getLocalPart());
        return names;
    }

    void checkSameId(Maker maker, List<Attribute> first, List<Attribute> second, Set<String> expected) {
        List<StatementOrBundle> merged=merge(maker.make(q("r"), first), maker.make(q("r"), second));
        assertEquals(1, merged.size());
        assertEquals(q("r"), ((Identifiable) merged.get(0)).getId());
        assertEquals(expected, otherNames(merged.get(0)));
        assertEquals(expected.size(), ((HasOther) merged.get(0)).getOther().size());
    }

    void checkRelation(Maker maker, Class<?> qualifiedClass) {
        // the same id and the same edge: one statement, with the attributes of both
        checkSameId(maker, attrs(), attrs(), Set.of());
        checkSameId(maker, attrs("k"), attrs(), Set.of("k"));
        checkSameId(maker, attrs(), attrs("k"), Set.of("k"));
        checkSameId(maker, attrs("k"), attrs("k"), Set.of("k"));
        checkSameId(maker, attrs("k"), attrs("k2"), Set.of("k", "k2"));

        // different ids: two statements
        assertEquals(2, merge(maker.make(q("r1"), attrs()), maker.make(q("r2"), attrs())).size());

        // a single statement is not lost, whether it has an id or not
        for (QualifiedName id: new QualifiedName[]{q("r"), null}) {
            List<StatementOrBundle> merged=merge(maker.make(id, attrs("k")));
            assertEquals(1, merged.size());
            assertTrue(qualifiedClass.isInstance(merged.get(0)));
            assertEquals(Set.of("k"), otherNames(merged.get(0)));
        }
    }

    public void testQualifiedSpecialization() {
        checkRelation(specialization, QualifiedSpecializationOf.class);
    }

    public void testQualifiedAlternate() {
        checkRelation(alternate, QualifiedAlternateOf.class);
    }

    public void testQualifiedMembership() {
        checkRelation(member, QualifiedHadMember.class);
    }

    public void testSameIdDifferentEdges() {
        assertEquals(2, merge(pFactory.newQualifiedSpecializationOf(q("r"), q("a"), q("b"), attrs()),
                              pFactory.newQualifiedSpecializationOf(q("r"), q("a"), q("c"), attrs())).size());
        assertEquals(2, merge(pFactory.newQualifiedAlternateOf(q("r"), q("a"), q("b"), attrs()),
                              pFactory.newQualifiedAlternateOf(q("r"), q("a"), q("c"), attrs())).size());
        assertEquals(2, merge(pFactory.newQualifiedAlternateOf(q("r"), q("a"), q("b"), attrs()),
                              pFactory.newQualifiedAlternateOf(q("r"), q("c"), q("b"), attrs())).size());
        assertEquals(2, merge(pFactory.newQualifiedHadMember(q("r"), q("a"), List.of(q("b")), attrs()),
                              pFactory.newQualifiedHadMember(q("r"), q("a"), List.of(q("c")), attrs())).size());
    }

    /** Two triangles that share version 2: the first says what it derives from, the second only that it is a version. */
    public void testChainOfThreeVersions() {
        Statement spec1=pFactory.newQualifiedSpecializationOf(q("spec1"), q("v1"), q("plot"), attrs());
        Statement spec2=pFactory.newQualifiedSpecializationOf(q("spec2"), q("v2"), q("plot"), attrs("previousEntity", "derivation"));
        Statement spec2again=pFactory.newQualifiedSpecializationOf(q("spec2"), q("v2"), q("plot"), attrs());
        Statement spec3=pFactory.newQualifiedSpecializationOf(q("spec3"), q("v3"), q("plot"), attrs("previousEntity", "derivation"));

        for (List<StatementOrBundle> merged: List.of(merge(spec1, spec2, spec2again, spec3), merge(spec2again, spec3, spec1, spec2))) {
            assertEquals(3, merged.size());
            for (StatementOrBundle s: merged) {
                boolean first=((Identifiable) s).getId().equals(q("spec1"));
                assertEquals(first ? Set.of() : Set.of("previousEntity", "derivation"), otherNames(s));
            }
        }
    }

    /** Relations of several kinds, all on one activity, one agent and one entity: every other one is said twice. */
    private IndexedDocument manyOnTheSameNodes(int n) {
        IndexedDocument doc=new IndexedDocument(pFactory, pFactory.newDocument());
        for (int i=0; i<n; i++) {
            for (int time=0; time<=i%2; time++) {
                doc.add(pFactory.newUsed(q("activity"), q("e"+i)));
                doc.add(pFactory.newUsed(q("a"+i), q("config")));
                doc.add(pFactory.newWasAttributedTo(null, q("e"+i), q("agent")));
                doc.add(pFactory.newWasAttributedTo(null, q("config"), q("agent"), attrs("k"+i)));
                doc.add(pFactory.newActedOnBehalfOf(null, q("agent"), q("boss"), q("a"+i)));
                doc.add(pFactory.newWasAssociatedWith(q("waw"+i), q("activity"), q("agent"), q("plan")));
                doc.add(pFactory.newWasAssociatedWith(null, q("activity"), q("agent"), q("plan"+i)));
            }
        }
        return doc;
    }

    /** T51: the same relation is kept once, wherever it is, and one that differs by an attribute is another. */
    public void testRepeatedRelations() {
        IndexedDocument doc=manyOnTheSameNodes(10);
        assertEquals(20, doc.getUsed().size());
        assertEquals(20, doc.getWasAttributedTo().size());
        assertEquals(10, doc.getActedOnBehalfOf().size());
        // with the same ends: 10 differ by their id, 10 by their plan
        assertEquals(20, doc.toDocument().getStatementOrBundle().stream().filter(x -> x instanceof WasAssociatedWith).count());
        assertEquals(10, doc.getUsed(pFactory.newActivity(q("activity"))).size());
        assertEquals(10, doc.getUsed(pFactory.newEntity(q("config"))).size());
    }

    /** T51: a relation was compared with all those of its nodes. With 1,000 on a node, a new one took a thousand comparisons. */
    public void testRelationsAreComparedWithFewOthers() {
        final int[] comparisons={0};
        ProvFactory counting=new org.openprovenance.prov.vanilla.ProvFactory() {
            @Override
            public <A extends Statement> A newStatement(A s) {
                org.openprovenance.prov.vanilla.Used u=(org.openprovenance.prov.vanilla.Used) s;
                @SuppressWarnings("unchecked") A copy=(A) new org.openprovenance.prov.vanilla.Used(u.getId(), u.getActivity(), u.getEntity(), List.of()) {
                    @Override
                    public boolean equals(Object o) {
                        comparisons[0]++;
                        return super.equals(o);
                    }
                };
                return copy;
            }
        };
        IndexedDocument doc=new IndexedDocument(counting, counting.newDocument());
        for (int i=0; i<1000; i++) doc.add(pFactory.newUsed(q("activity"), q("e"+i)));
        for (int i=0; i<1000; i++) doc.add(pFactory.newUsed(q("activity"), q("e"+i)));
        assertEquals(1000, doc.getUsed().size());
        assertTrue("comparisons: "+comparisons[0], comparisons[0]<=2000);
    }
}
