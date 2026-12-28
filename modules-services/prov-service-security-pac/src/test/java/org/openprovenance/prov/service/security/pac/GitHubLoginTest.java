package org.openprovenance.prov.service.security.pac;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The service as {@code web-with-github-security.xml} configures it: people log in with a browser through GitHub, programs send a
 *  GitHub token, and only those of the allowlist are admitted. */
public class GitHubLoginTest {

    private static final String JSON = ("{'callbackUrl': 'SERVER/callback', 'configurations': {"
            + "'GitHubClient': {'@type': 'GitHubClient', 'clientId': 'app', 'clientSecretEnv': 'test.github.secret', 'callbackUrl': 'SERVER/callback', 'allowlistEnv': 'test.github.allowlist'},"
            + "'GitHubBearerAuthClient': {'@type': 'GitHubBearerAuthClient', 'allowlistEnv': 'test.github.allowlist'}}}").replace('\'', '"');

    private FakeProviders providers;
    private SecuredServer server;
    private final HttpClient browser = SecuredServer.browser(HttpClient.Redirect.ALWAYS);
    private final HttpClient stepByStep = SecuredServer.browser(HttpClient.Redirect.NEVER);

    private void start(String allowlist) throws Exception {
        System.setProperty("test.github.allowlist", allowlist);
        server = new SecuredServer(providers, JSON, "GitHubClient,GitHubBearerAuthClient", "isAuthenticated,githubAllowlist", "GitHubClient");
    }

    @Before
    public void providers() throws Exception {
        System.setProperty("test.github.secret", "s3cret");
        providers = new FakeProviders();
    }

    @After
    public void stop() throws Exception {
        if (server != null) server.close();
        providers.close();
        System.clearProperty("test.github.secret");
        System.clearProperty("test.github.allowlist");
    }

    @Test
    public void aBrowserLogsInThroughGitHub() throws Exception {
        start("octo-alice");
        String location = server.get(stepByStep, "/provapi/x").headers().firstValue("Location").orElseThrow();
        assertTrue(location, location.startsWith(providers.base() + "/login/oauth/authorize?"));
        Map<String, String> query = FakeProviders.form(location.substring(location.indexOf('?') + 1));
        assertEquals("exactly the callback URL that the OAuth App registers", server.url + "/callback", query.get("redirect_uri"));
        assertEquals("read:user", query.get("scope"));
        assertNotNull("state", query.get("state"));

        HttpResponse<String> response = server.get(browser, "/provapi/page?a=b");
        assertEquals(200, response.statusCode());
        assertEquals(server.url + "/provapi/page?a=b", response.uri().toString());
        assertEquals("the numeric id, not the login", "github:4242|-", response.body());
        assertEquals("the session is kept", 200, server.post(browser, "/provapi/statements").statusCode());
    }

    @Test
    public void onlyTheAllowlistIsAdmitted() throws Exception {
        start("somebody-else,github:7");
        assertEquals(403, server.get(browser, "/provapi/x").statusCode());
        assertEquals("by numeric id", "github:7|-", server.get(stepByStep, "/provapi/x", "Authorization", "Bearer ghp_bob_7").body());
        assertEquals("by login", 200, server.get(stepByStep, "/provapi/x", "Authorization", "Bearer ghp_Somebody-Else_8").statusCode());
        assertEquals(403, server.get(stepByStep, "/provapi/x", "Authorization", "Bearer ghp_mallory_9").statusCode());
    }

    @Test
    public void aTokenThatGitHubRefuses() throws Exception {
        start("*");
        assertEquals(302, server.get(stepByStep, "/provapi/x", "Authorization", "Bearer wrong").statusCode());
        assertEquals("a token does not open a session, and may post", 200, server.post(stepByStep, "/provapi/s", "Authorization", "Bearer ghp_bob_7").statusCode());
        assertEquals(302, server.get(stepByStep, "/provapi/x").statusCode());
    }

    @Test
    public void aCallbackWithAnotherStateIsRefused() throws Exception {
        start("*");
        String gitHub = server.get(stepByStep, "/provapi/x").headers().firstValue("Location").orElseThrow();
        String callback = server.get(stepByStep, gitHub).headers().firstValue("Location").orElseThrow();
        server.get(stepByStep, callback.replaceAll("&state=[^&]*", "&state=another"));
        assertNotEquals("not logged in", 200, server.get(stepByStep, "/provapi/x").statusCode());
        HttpClient other = SecuredServer.browser(HttpClient.Redirect.NEVER);
        server.get(other, callback);
        assertNotEquals("nor in another browser", 200, server.get(other, "/provapi/x").statusCode());
    }
}
