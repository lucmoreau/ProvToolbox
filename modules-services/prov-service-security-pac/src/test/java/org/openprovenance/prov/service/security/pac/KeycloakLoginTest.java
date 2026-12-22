package org.openprovenance.prov.service.security.pac;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The service as {@code web-with-security.xml} configures it: people log in with a browser through Keycloak, programs
 *  send an access token. */
public class KeycloakLoginTest {

    static final String DIRECT = "'DirectBearerAuthClient': {'@type': 'DirectBearerAuthClient', 'realm': 'test', 'signaturePublicKey': 'KEY',"
            + " 'role': 'provwriter', 'clientId': 'direct-client', 'baseUri': 'PROVIDER', 'realmUri': 'PROVIDER/realms/test'}";
    static final String JSON = ("{'callbackUrl': 'SERVER/callback', 'configurations': {" + DIRECT + ", 'KeycloakOidcClient': {'@type': 'KeycloakOidcClient',"
            + " 'clientId': 'web-client', 'realm': 'test', 'baseUri': 'PROVIDER', 'callbackUrl': 'SERVER/callback'}}}").replace('\'', '"');

    private static FakeProviders providers;
    private static SecuredServer server;
    private final HttpClient browser = SecuredServer.browser(HttpClient.Redirect.ALWAYS);
    private final HttpClient stepByStep = SecuredServer.browser(HttpClient.Redirect.NEVER);

    @BeforeClass
    public static void start() throws Exception {
        providers = new FakeProviders();
        server = new SecuredServer(providers, JSON, "KeycloakOidcClient,DirectBearerAuthClient", "isAuthenticated", null);
    }

    @AfterClass
    public static void stop() throws Exception {
        server.close();
        providers.close();
    }

    private static String location(HttpResponse<?> response) {
        return response.headers().firstValue("Location").orElse(null);
    }

    @Test
    public void aBrowserIsSentToKeycloak() throws Exception {
        HttpResponse<String> response = server.get(stepByStep, "/provapi/x");
        assertEquals(302, response.statusCode());
        assertTrue(location(response), location(response).startsWith(providers.realmUri() + "/protocol/openid-connect/auth?"));
        Map<String, String> query = FakeProviders.form(location(response).substring(location(response).indexOf('?') + 1));
        assertEquals("web-client", query.get("client_id"));
        assertEquals("code", query.get("response_type"));
        assertEquals(server.url + "/callback?client_name=KeycloakOidcClient", query.get("redirect_uri"));
        assertTrue(query.get("scope"), query.get("scope").contains("openid"));
        assertNotNull("state", query.get("state"));
        assertEquals("S256", query.get("code_challenge_method"));
    }

    @Test
    public void afterTheLoginThePageAskedForIsShown() throws Exception {
        HttpResponse<String> response = server.get(browser, "/provapi/some/page?a=b");
        assertEquals(200, response.statusCode());
        assertEquals(server.url + "/provapi/some/page?a=b", response.uri().toString());
        assertEquals("the preferred username is the principal, with the roles of the access token",
                "alice|-|realm-role|client-role", response.body());
        assertFalse("a public client has no secret", providers.tokenRequests.get("keycloak").containsKey("client_secret"));
    }

    @Test
    public void theSessionIsKeptAndFormsCanBePosted() throws Exception {
        server.get(browser, "/provapi/x");
        HttpResponse<String> again = server.get(browser, "/provapi/y");
        assertEquals(server.url + "/provapi/y", again.uri().toString());
        assertTrue(again.previousResponse().isEmpty());
        // web.xml asks for no protection against CSRF: the forms of the service send no token
        HttpResponse<String> posted = server.post(browser, "/provapi/statements");
        assertEquals(200, posted.statusCode());
        assertTrue(posted.body(), posted.body().startsWith("alice|"));
        assertTrue("another browser has another session", server.get(stepByStep, "/provapi/x").statusCode() == 302);
    }

    @Test
    public void aCallbackNobodyAskedForIsRefused() throws Exception {
        String keycloak = location(server.get(stepByStep, "/provapi/x"));
        String callback = location(server.get(stepByStep, keycloak));
        // the answer to this browser's login, with another state, and in another browser
        assertNotLoggedIn(stepByStep, server.get(stepByStep, callback.replaceAll("&state=[^&]*", "&state=another")));
        HttpClient other = SecuredServer.browser(HttpClient.Redirect.NEVER);
        assertNotLoggedIn(other, server.get(other, callback));
    }

    @Test
    public void anIdTokenThatKeycloakDidNotSignIsRefused() throws Exception {
        try {
            providers.wrongKey = true;
            assertNotLoggedIn(stepByStep, callback(stepByStep));
        } finally {
            providers.wrongKey = false;
        }
    }

    private HttpResponse<String> callback(HttpClient client) throws Exception {
        String keycloak = location(server.get(client, "/provapi/x"));
        return server.get(client, location(server.get(client, keycloak)));
    }

    private void assertNotLoggedIn(HttpClient client, HttpResponse<String> response) throws Exception {
        assertFalse("not sent to the page", (server.url + "/provapi/x").equals(location(response)));
        assertEquals("still has to log in", 302, server.get(client, "/provapi/x").statusCode());
    }

    @Test
    public void aProgramSendsAToken() throws Exception {
        String token = FakeProviders.sign(providers.directClaims("bob").build(), providers.realmKey, FakeProviders.KID);
        for (HttpResponse<String> response : new HttpResponse[]{
                server.get(stepByStep, "/provapi/x", "Authorization", "Bearer " + token),
                server.post(stepByStep, "/provapi/statements", "Authorization", "Bearer " + token)}) {
            assertEquals(200, response.statusCode());
            assertEquals("bob", response.body().split("\\|")[1]);
        }
        assertEquals("the token does not open a session", 302, server.get(stepByStep, "/provapi/x").statusCode());
    }

    @Test
    public void inTheBrowserOfSomebodyLoggedInATokenDoesNotChangeWhoTheyAre() throws Exception {
        server.get(browser, "/provapi/x");
        String token = FakeProviders.sign(providers.directClaims("bob").build(), providers.realmKey, FakeProviders.KID);
        assertTrue(server.get(browser, "/provapi/x", "Authorization", "Bearer " + token).body().startsWith("alice|"));
        assertTrue(server.get(browser, "/provapi/x").body().startsWith("alice|"));
    }

    @Test
    public void aRequestOfAScriptInAPageIsNotRedirected() throws Exception {
        HttpResponse<String> response = server.get(stepByStep, "/provapi/x", "X-Requested-With", "XMLHttpRequest");
        assertEquals(401, response.statusCode());
    }
}
