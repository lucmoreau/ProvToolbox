package org.openprovenance.prov.service.security.pac;

import com.github.scribejava.apis.GitHubApi;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.pac4j.core.client.Client;
import org.pac4j.core.config.Config;
import org.pac4j.core.config.ConfigFactory;
import org.pac4j.core.exception.CredentialsException;
import org.pac4j.core.profile.CommonProfile;
import org.pac4j.core.profile.UserProfile;
import org.pac4j.http.client.direct.DirectBearerAuthClient;
import org.pac4j.oauth.client.GitHubClient;
import org.pac4j.oauth.config.OAuthConfiguration;
import org.pac4j.oauth.profile.github.GitHubProfileDefinition;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;

/** The filters of the template service (its {@code web-with-security.xml} and {@code web-with-github-security.xml}:
 *  the same classes, parameters and paths), in a Tomcat, in front of a servlet that says who is asking. */
class SecuredServer implements AutoCloseable {

    /** set before the server starts: pac4j builds the factory from its class name, as in web.xml */
    static SecurityConfiguration configuration;
    static FakeProviders providers;

    private final Tomcat tomcat = new Tomcat();
    final String url;

    /** Builds the configuration as the service's SecurityConfigFactory does; GitHub, whose addresses are fixed in
     *  pac4j and in {@link GitHubTokenAuthenticator}, is replaced by the one of {@link FakeProviders}. */
    public static class Factory implements ConfigFactory {
        @Override
        public Config build(Object... parameters) {
            List<Client> clients = new ArrayList<>();
            for (ClientConfiguration c : configuration.configurations.values()) {
                clients.add(c.configureClient());
            }
            Config config = new Config(configuration.getCallbackUrl(), clients);
            for (Client client : clients) {
                if (client instanceof GitHubClient) {
                    ((GitHubClient) client).init();
                    useFakeGitHub(((GitHubClient) client).getConfiguration());
                } else if (client.getName().equals(ClientConfiguration.GITHUB_BEARER_AUTH_CLIENT)) {
                    ((DirectBearerAuthClient) client).setAuthenticator(new GitHubTokenAuthenticator(client.getName(), 300) {
                        @Override
                        CommonProfile lookup(String token) {
                            if (!token.startsWith("ghp_")) throw new CredentialsException("GitHub token rejected: 401");
                            return GitHubProfiles.profile(token.substring(token.lastIndexOf('_') + 1), token.split("_")[1], null, client.getName());
                        }
                    });
                }
            }
            config.addAuthorizer(GitHubAllowlistAuthorizer.NAME, new GitHubAllowlistAuthorizer(configuration));
            return config;
        }

        private static void useFakeGitHub(OAuthConfiguration oauth) {
            String gitHub = providers.base();
            oauth.setApi(new GitHubApi() {
                @Override
                public String getAccessTokenEndpoint() {
                    return gitHub + "/login/oauth/access_token";
                }

                @Override
                protected String getAuthorizationBaseUrl() {
                    return gitHub + "/login/oauth/authorize";
                }
            });
            oauth.setProfileDefinition(new GitHubProfileDefinition() {
                @Override
                public String getProfileUrl(com.github.scribejava.core.model.Token accessToken, OAuthConfiguration configuration) {
                    return gitHub + "/user";
                }
            });
        }
    }

    /** Answers {@code <principal>|<preferred username, as the service finds it>}. */
    static class WhoAmI extends HttpServlet {
        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            Principal principal = request.getUserPrincipal();
            UserProfile profile = principal == null ? null : RoleAuthorizationGenerator.getProfile(principal.getName());
            response.setContentType("text/plain");
            response.getWriter().print((principal == null ? "nobody" : principal.getName())
                    + "|" + (profile == null ? "-" : profile.getAttribute("preferred_username"))
                    + (request.isUserInRole("realm-role") ? "|realm-role" : "") + (request.isUserInRole("client-role") ? "|client-role" : ""));
        }
    }

    /** @param json the security configuration, where {@code SERVER}, {@code PROVIDER} and {@code KEY} are replaced */
    SecuredServer(FakeProviders fake, String json, String clients, String authorizers, String defaultClient) throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        url = "http://localhost:" + port;
        Path directory = Files.createDirectories(Path.of("target", "secured-server"));
        Path file = directory.resolve("security.json");
        Files.writeString(file, json.replace("SERVER", url).replace("PROVIDER", fake.base()).replace("KEY", fake.publicKeyBase64()));
        providers = fake;
        configuration = new Utils().readSecurityConfiguration(file.toString());

        tomcat.setBaseDir(directory.toString());
        tomcat.setPort(port);
        tomcat.getConnector();
        Context context = tomcat.addContext("", directory.toAbsolutePath().toString());
        Tomcat.addServlet(context, "whoami", new WhoAmI());
        context.addServletMappingDecoded("/*", "whoami");

        FilterDef callback = filter(context, "callbackFilter", "org.pac4j.jee.filter.CallbackFilter", "/callback");
        callback.addInitParameter("defaultUrl", "/");
        if (defaultClient != null) callback.addInitParameter("defaultClient", defaultClient);
        FilterDef security = filter(context, "securityFilter", "org.pac4j.jee.filter.SecurityFilter", "/provapi/*");
        security.addInitParameter("configFactory", Factory.class.getName());
        security.addInitParameter("clients", clients);
        security.addInitParameter("authorizers", authorizers);
        tomcat.start();
    }

    private static FilterDef filter(Context context, String name, String className, String path) {
        FilterDef definition = new FilterDef();
        definition.setFilterName(name);
        definition.setFilterClass(className);
        context.addFilterDef(definition);
        FilterMap map = new FilterMap();
        map.setFilterName(name);
        map.addURLPattern(path);
        context.addFilterMap(map);
        return definition;
    }

    /** a client with cookies of its own: one browser */
    static HttpClient browser(HttpClient.Redirect redirect) {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).followRedirects(redirect).build();
    }

    HttpResponse<String> get(HttpClient client, String path, String... headers) throws Exception {
        return send(client, HttpRequest.newBuilder().GET(), path, headers);
    }

    HttpResponse<String> post(HttpClient client, String path, String... headers) throws Exception {
        return send(client, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("a=b")), path, headers);
    }

    private HttpResponse<String> send(HttpClient client, HttpRequest.Builder request, String path, String... headers) throws Exception {
        request.uri(URI.create(path.startsWith("http") ? path : url + path));
        if (headers.length > 0) request.headers(headers);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Override
    public void close() throws LifecycleException {
        tomcat.stop();
        tomcat.destroy();
    }
}
