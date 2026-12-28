package org.openprovenance.prov.service.core;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.FilterHolder;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.jboss.resteasy.plugins.server.servlet.HttpServletDispatcher;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * The Java service itself, {@link ProvapiApplication}, over HTTP on a port of the loopback interface, for the tests of the Rust
 * server ({@code modules-rust/catalogue-tests/tests/java_service.rs}), which ask both the same questions.
 *
 * <p>It needs neither Redis nor MongoDB: the documents that a user uploads, which are not a store's, have no storage. There is no login:
 * the principal is the one that the header of the request says, as behind a proxy.</p>
 *
 * <p>Arguments: the port, the header that names the principal, and the file to write when the service is there. The service reads
 * its own settings: TEMPLATE_CONFIG, PROV_STORAGE_CONFIG, TPL_SECURITY_CONFIG (for its readers), TPL_DB_USER, PROV_API. It ends with
 * its standard input, so that it does not outlive the test that started it.</p>
 */
public class StoreServiceDriver {

    public static void main(String[] args) throws Exception {
        // the service looks for its SQL as "/utils.sql", which the class loader of a servlet container finds, and Java's own does not
        List<URL> urls = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) urls.add(new File(entry).toURI().toURL());
        ClassLoader loader = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader()) {
            @Override
            public URL getResource(String name) {
                return super.getResource(name.startsWith("/") ? name.substring(1) : name);
            }
        };
        Thread.currentThread().setContextClassLoader(loader);
        loader.loadClass(StoreServiceDriver.class.getName()).getMethod("serve", String[].class).invoke(null, (Object) args);
    }

    public static void serve(String[] args) throws Exception {
        String header = args[1];
        Server server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setPort(Integer.parseInt(args[0]));
        server.addConnector(connector);

        ServletContextHandler context = new ServletContextHandler();
        context.setContextPath("/");
        context.setClassLoader(Thread.currentThread().getContextClassLoader());
        context.addFilter(new FilterHolder(new HttpFilter() {
            @Override
            protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
                String name = request.getHeader(header);
                Principal principal = name == null ? null : () -> name;
                chain.doFilter(new HttpServletRequestWrapper(request) {
                    @Override
                    public Principal getUserPrincipal() {
                        return principal;
                    }
                }, response);
            }
        }), "/*", EnumSet.of(DispatcherType.REQUEST));
        ServletHolder service = new ServletHolder(new HttpServletDispatcher());
        service.setInitParameter("jakarta.ws.rs.Application", ProvapiApplication.class.getName());
        service.setInitParameter("resteasy.servlet.mapping.prefix", "/provapi");
        service.setInitOrder(1);
        context.addServlet(service, "/provapi/*");
        server.setHandler(context);
        server.start();
        Files.writeString(Path.of(args[2]), String.valueOf(connector.getLocalPort()));
        while (System.in.read() >= 0) {
            // (nothing is said to it)
        }
        System.exit(0);
    }
}
