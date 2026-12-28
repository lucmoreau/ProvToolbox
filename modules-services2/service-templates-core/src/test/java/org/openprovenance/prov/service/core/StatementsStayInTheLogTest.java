package org.openprovenance.prov.service.core;

import org.junit.Test;
import org.openprovenance.prov.model.exception.UncheckedException;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.Assert.*;

/** T82: the answer to a request whose statement fails has the reason, and not the statement. */
public class StatementsStayInTheLogTest {

    private static final String STATEMENT = "SELECT secret_column FROM secret_table WHERE name='a value of the request'";

    /** A storage whose statements all fail. */
    private static Querier failing(String message, String sqlState) {
        return new Querier(new Storage() {
            @Override
            public ResultSet executeQuery(Connection conn, String statements) throws SQLException {
                throw new SQLException(message, sqlState);
            }

            @Override
            public boolean executeStatements(Connection conn, String statements) throws SQLException {
                throw new SQLException(message, sqlState);
            }
        }, null);
    }

    @Test
    public void theAnswerHasTheReasonAndNotTheStatement() {
        Querier querier = failing("ERROR: new row violates check constraint \"c1\"", "23514");
        for (Runnable run : new Runnable[]{
                () -> querier.do_query(null, null, (sb, data) -> sb.append(STATEMENT), (rs, data) -> {}),
                () -> querier.do_read_query(null, null, (sb, data) -> sb.append(STATEMENT), (rs, data) -> {}),
                () -> querier.do_statements(null, null, (sb, data) -> sb.append(STATEMENT))}) {
            UncheckedException e = assertThrows(UncheckedException.class, run::run);
            String answer = ExceptionHandlerServlet.describe(500, e, null, "/x");
            assertFalse(answer, answer.contains("secret") || answer.contains("a value of the request"));
            assertTrue(answer, answer.contains("violates check constraint \"c1\""));
        }
    }

    @Test
    public void aRelationThatCannotBeSearchedIsTheCallersError() {
        Querier undefined = failing("ERROR: function search_records_by_id_for_x(integer) does not exist", "42883");
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> TemplateQuery.searching("x", () ->
                undefined.do_read_query(null, null, (sb, data) -> sb.append(STATEMENT), (rs, data) -> {})));
        assertEquals("not a relation that this catalogue can search: x", refused.getMessage());
        Querier down = failing("the connection is closed", "08003");
        assertThrows("another failure stays one", UncheckedException.class, () -> TemplateQuery.searching("x", () ->
                down.do_read_query(null, null, (sb, data) -> sb.append(STATEMENT), (rs, data) -> {})));
    }
}
