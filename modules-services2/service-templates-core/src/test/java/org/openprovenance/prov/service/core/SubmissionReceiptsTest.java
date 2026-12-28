package org.openprovenance.prov.service.core;

import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.openprovenance.prov.service.core.SubmissionReceipts.Receipt;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.Assert.*;
import static org.openprovenance.prov.service.core.TemplateLogic.*;

/** The receipts in a response are those of its own records, all of them (T59). */
public class SubmissionReceiptsTest {

    static Receipt receipt(int i, String signature) {
        return new Receipt("{\"SHA3-512\":\"" + i + "\"}", signature, "http://localhost/provapi/template/t/" + i);
    }

    static Response response(List<Receipt> receipts, String acceptHash, String acceptSignature) {
        return addReceipts(Response.ok(), receipts, acceptHash, acceptSignature).build();
    }

    static List<Object> header(Response r, String name) {
        List<Object> values = r.getHeaders().get(name);
        return values == null ? List.of() : values;
    }

    @Test
    public void nothingIsLeftForTheNextSubmission() {
        SubmissionReceipts.begin();
        SubmissionReceipts.add(receipt(1, null));
        assertEquals(1, SubmissionReceipts.end().size());
        SubmissionReceipts.begin();
        assertEquals("a submission that stores nothing has no receipt", List.of(), SubmissionReceipts.end());
        SubmissionReceipts.add(receipt(2, null)); // outside a submission
        SubmissionReceipts.begin();
        assertEquals(List.of(), SubmissionReceipts.end());
    }

    @Test
    public void arrivesWithoutTheReceiptsOfARolledBackRecord() {
        SubmissionReceipts.begin();
        SubmissionReceipts.add(receipt(1, null));
        int size = SubmissionReceipts.size();
        SubmissionReceipts.add(receipt(2, null));
        SubmissionReceipts.rollback(size);
        assertEquals(List.of(receipt(1, null)), SubmissionReceipts.end());
    }

    @Test
    public void aCompositeHasOneReceiptItsOwn() {
        SubmissionReceipts.begin();
        SubmissionReceipts.add(receipt(1, null));
        String result = SubmissionReceipts.ofOneRecord(() -> {
            for (int element = 2; element < 5; element++) SubmissionReceipts.add(receipt(element, null));
            SubmissionReceipts.add(receipt(9, null)); // the composite, after its elements
            return "stored";
        });
        assertEquals("stored", result);
        assertEquals(List.of(receipt(1, null), receipt(9, null)), SubmissionReceipts.end());
    }

    @Test
    public void eachRecordHasItsHashAndSignatureInOrder() {
        Response r = response(List.of(receipt(1, "a.b.c"), receipt(2, "d.e.f")), "SHA3-512", "Ed25519");
        assertEquals(2, header(r, HTTP_HEADER_CONTENT_PROV_HASH).size());
        assertEquals(List.of("a.b.c", "d.e.f"), header(r, HTTP_HEADER_CONTENT_PROV_SIGNATURE));
        assertTrue(r.getLocation().toString().endsWith("/2"));
    }

    @Test
    public void onlyWhatWasAskedForIsReturned() {
        List<Receipt> one = List.of(receipt(1, "a.b.c"));
        assertEquals(List.of(), header(response(one, "SHA3-512", null), HTTP_HEADER_CONTENT_PROV_SIGNATURE));
        assertEquals(List.of(), header(response(one, null, "Ed25519"), HTTP_HEADER_CONTENT_PROV_HASH));
        assertEquals("an algorithm that the service does not have", List.of(), header(response(one, null, "ES256"), HTTP_HEADER_CONTENT_PROV_SIGNATURE));
        assertEquals(List.of("a.b.c"), header(response(one, null, "ES256, ed25519"), HTTP_HEADER_CONTENT_PROV_SIGNATURE));
        assertNotNull("the location is always given", response(one, null, null).getLocation());
        assertNull(response(List.of(), "SHA3-512", "Ed25519").getLocation());
    }

    @Test
    public void aRecordWithoutASignatureLeavesThemAllOut() {
        Response r = response(List.of(receipt(1, null), receipt(2, "d.e.f")), "SHA3-512", "Ed25519");
        assertEquals("the n-th signature is always that of the n-th record", List.of(), header(r, HTTP_HEADER_CONTENT_PROV_SIGNATURE));
        assertEquals(2, header(r, HTTP_HEADER_CONTENT_PROV_HASH).size());
    }

    @Test
    public void tooManyForHeadersAreCountedInstead() {
        List<Receipt> many = IntStream.range(0, 40).mapToObj(i -> receipt(i, "x".repeat(600))).toList();
        Response r = response(many, "SHA3-512", "Ed25519");
        assertEquals(List.of(40), header(r, HTTP_HEADER_PROV_RECEIPTS_OMITTED));
        assertEquals(List.of(), header(r, HTTP_HEADER_CONTENT_PROV_HASH));
        assertEquals(List.of(), header(r, HTTP_HEADER_CONTENT_PROV_SIGNATURE));
    }
}
