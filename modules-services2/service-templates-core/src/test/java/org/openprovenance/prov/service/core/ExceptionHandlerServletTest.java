package org.openprovenance.prov.service.core;

import org.junit.Test;

import java.sql.SQLException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExceptionHandlerServletTest {

    @Test
    public void theCauseChainIsDescribedWithoutTheDetailLine() {
        SQLException refused = new SQLException("ERROR: new row for relation \"orders\" violates check constraint "
                + "\"orders_buyer_p0123456789ab\"\n  Detail: Failing row contains (42, secret value).", "23514");
        RuntimeException wrapped = new RuntimeException("could not insert", refused);

        String text = ExceptionHandlerServlet.describe(500, wrapped, null, "/service/template/x");

        assertEquals("HTTP 500\n"
                + "exception: java.lang.RuntimeException: could not insert\n"
                + "cause: java.sql.SQLException: ERROR: new row for relation \"orders\" violates check constraint "
                + "\"orders_buyer_p0123456789ab\"\n"
                + "request: /service/template/x\n", text);
        assertFalse(text.contains("secret value"));
    }

    @Test
    public void aContainerMessageIsGivenWhenThereIsNoException() {
        assertEquals("HTTP 503\nmessage: unavailable\nrequest: /x\n", ExceptionHandlerServlet.describe(503, null, "unavailable", "/x"));
    }

    @Test
    public void reachedDirectlyThereIsNothingToReport() {
        assertEquals("HTTP 404\nno error to report\n", ExceptionHandlerServlet.describe(404, null, null, null));
    }

    @Test
    public void aCycleInTheChainEnds() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);
        String text = ExceptionHandlerServlet.describe(500, b, null, null);
        assertEquals("HTTP 500\nexception: java.lang.RuntimeException: b\ncause: java.lang.RuntimeException: a\n", text);
    }

    @Test
    public void theAnswerIsBounded() {
        String text = ExceptionHandlerServlet.describe(500, new RuntimeException("x".repeat(10_000)), null, null);
        assertTrue(text.length() <= ExceptionHandlerServlet.MAX + 2);
        assertTrue(text.endsWith("…\n"));
    }
}
