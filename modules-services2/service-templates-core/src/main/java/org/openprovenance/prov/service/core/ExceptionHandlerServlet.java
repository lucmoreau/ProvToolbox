package org.openprovenance.prov.service.core;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The service's error page: what an unhandled exception answers, the same on every servlet container.
 *
 * <p>Mapped in {@code web.xml} to {@code java.lang.Throwable}. Without it, each container answers with its own page
 * (Tomcat's report, Jetty's HTML), so a client that reads the reason of a failure, for instance to tell a database
 * refusing the data (a check or unique constraint violated) from the service being down, had to read two formats.</p>
 *
 * <p>The answer is plain text: the status, then each exception of the cause chain as its class and message, then the
 * request's path. Never a stack trace. A message's lines beginning {@code Detail:} are left out: PostgreSQL's DETAIL
 * line can carry the values of the row it refused, which the error page should not repeat.</p>
 *
 * <p>The attributes are the Jakarta ones ({@link RequestDispatcher#ERROR_EXCEPTION}, …); the {@code javax.servlet.error.*}
 * names this class read before are not set by a Jakarta container. Every method is answered: an error dispatch keeps
 * the request's method, and {@link HttpServlet}'s defaults would answer a failed PUT or DELETE with 405.</p>
 */
public class ExceptionHandlerServlet extends HttpServlet {

    /** The longest answer, in characters. */
    static final int MAX = 4000;

    /** The deepest cause chain described. */
    static final int MAX_CAUSES = 10;

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        Throwable throwable = (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
        Integer status = (Integer) request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        String message = (String) request.getAttribute(RequestDispatcher.ERROR_MESSAGE);
        String uri = (String) request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        int code = status != null ? status : throwable != null ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : HttpServletResponse.SC_NOT_FOUND;
        response.setStatus(code);
        response.setContentType("text/plain");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().print(describe(code, throwable, message, uri));
    }

    /**
     * The answer's text: {@code HTTP <status>}, one line per exception of the chain ({@code exception:} then
     * {@code cause:}), the container's message when there is no exception, and the request's path.
     */
    static String describe(int status, Throwable throwable, String message, String uri) {
        StringBuilder out = new StringBuilder("HTTP ").append(status).append('\n');
        if (throwable == null && status == HttpServletResponse.SC_NOT_FOUND && uri == null && message == null) {
            out.append("no error to report\n");
        }
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        int depth = 0;
        for (Throwable t = throwable; t != null && depth < MAX_CAUSES && seen.put(t, true) == null; t = t.getCause(), depth++) {
            out.append(depth == 0 ? "exception: " : "cause: ").append(t.getClass().getName());
            String m = withoutDetail(t.getMessage());
            if (m != null && !m.isBlank()) {
                out.append(": ").append(m);
            }
            out.append('\n');
        }
        if (throwable == null && message != null && !message.isBlank()) {
            out.append("message: ").append(withoutDetail(message)).append('\n');
        }
        if (uri != null) {
            out.append("request: ").append(uri).append('\n');
        }
        return out.length() > MAX ? out.substring(0, MAX) + "…\n" : out.toString();
    }

    /** A message with its {@code Detail:} lines left out, its other lines joined by a space. */
    static String withoutDetail(String message) {
        if (message == null) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (String line : message.split("\\R")) {
            String l = line.strip();
            if (l.isEmpty() || l.regionMatches(true, 0, "Detail:", 0, 7)) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(l);
        }
        return out.toString();
    }
}
