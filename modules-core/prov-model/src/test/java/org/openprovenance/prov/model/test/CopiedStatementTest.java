package org.openprovenance.prov.model.test;

import junit.framework.TestCase;
import org.openprovenance.prov.model.*;

import javax.xml.datatype.XMLGregorianCalendar;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;

/** T78: a copied statement keeps every attribute of its original, its labels and types included, whatever its kind; and so does the merge of documents. */
public class CopiedStatementTest extends TestCase {

    static final String EX = "http://example.org/";
    final ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();
    final Name name = pf.getName();
    final XMLGregorianCalendar time = pf.newISOTime("2026-07-01T10:00:00Z");

    QualifiedName q(String local) {
        return pf.newQualifiedName(EX, local, "ex");
    }

    /** @param own the attributes that this kind of statement has beside its labels, types and others: L a location, R a role, V a value */
    Collection<Attribute> attributes(String own) {
        List<Attribute> result = new LinkedList<>();
        result.add(pf.newAttribute(name.PROV_LABEL, "a label", name.XSD_STRING));
        result.add(pf.newAttribute(name.PROV_LABEL, pf.newInternationalizedString("une étiquette", "fr"), name.XSD_STRING));
        result.add(pf.newAttribute(name.PROV_TYPE, q("Type"), name.PROV_QUALIFIED_NAME));
        if (own.contains("L")) result.add(pf.newAttribute(name.PROV_LOCATION, "here", name.XSD_STRING));
        if (own.contains("V")) result.add(pf.newAttribute(name.PROV_VALUE, 12, name.XSD_INT));
        if (own.contains("R")) result.add(pf.newAttribute(name.PROV_ROLE, "a role", name.XSD_STRING));
        result.add(pf.newAttribute(EX, "other", "ex", "a value", name.XSD_STRING));
        return result;
    }

    List<Statement> elements() {
        return List.of(
                pf.newEntity(q("e"), attributes("LV")),
                pf.newActivity(q("a"), time, time, attributes("L")),
                pf.newAgent(q("ag"), attributes("L")));
    }

    List<Statement> relations() {
        return List.of(
                pf.newUsed(q("r1"), q("a"), q("e"), time, attributes("LR")),
                pf.newWasGeneratedBy(q("r2"), q("e"), q("a"), time, attributes("LR")),
                pf.newWasInvalidatedBy(q("r3"), q("e"), q("a"), time, attributes("LR")),
                pf.newWasStartedBy(q("r4"), q("a"), q("e"), q("b"), time, attributes("LR")),
                pf.newWasEndedBy(q("r5"), q("a"), q("e"), q("b"), time, attributes("LR")),
                pf.newWasDerivedFrom(q("r6"), q("e2"), q("e"), q("a"), q("g"), q("u"), attributes("")),
                pf.newWasAssociatedWith(q("r7"), q("a"), q("ag"), q("plan"), attributes("R")),
                pf.newWasAttributedTo(q("r8"), q("e"), q("ag"), attributes("")),
                pf.newActedOnBehalfOf(q("r9"), q("ag"), q("ag2"), q("a"), attributes("")),
                pf.newWasInformedBy(q("r10"), q("a"), q("b"), attributes("")),
                pf.newWasInfluencedBy(q("r11"), q("a"), q("b"), attributes("")),
                pf.newQualifiedSpecializationOf(q("r12"), q("e2"), q("e"), attributes("")),
                pf.newQualifiedAlternateOf(q("r13"), q("e2"), q("e"), attributes("")),
                pf.newQualifiedHadMember(q("r14"), q("e2"), new LinkedList<>(List.of(q("e"))), attributes("")));
    }

    public void testACopyEqualsItsOriginal() {
        List<Statement> all = new LinkedList<>(elements());
        all.addAll(relations());
        for (Statement s : all) {
            Statement copy = pf.newStatement(s);
            assertNotSame(s, copy);
            assertEquals(s, copy);
            assertEquals(s.getKind() + ": labels, with their languages", ((HasLabel) s).getLabel(), ((HasLabel) copy).getLabel());
        }
    }

    public void testACopyOfARelationWithoutAttributes() {
        for (Statement s : List.of(pf.newSpecializationOf(q("e2"), q("e")), pf.newAlternateOf(q("e2"), q("e")), pf.newHadMember(q("e2"), q("e")))) {
            assertEquals(s, pf.newStatement(s));
        }
    }

    public void testMergedDocumentsKeepTheAttributesOfTheirRelations() {
        for (Statement s : relations()) {
            Document document = pf.newDocument();
            document.getStatementOrBundle().add(s);
            IndexedDocument indexed = new IndexedDocument(pf, pf.newDocument());
            indexed.merge(document);
            List<StatementOrBundle> merged = indexed.toDocument().getStatementOrBundle();
            assertEquals(1, merged.size());
            assertEquals(s.getKind() + " merged", s, merged.get(0));
        }
    }
}
