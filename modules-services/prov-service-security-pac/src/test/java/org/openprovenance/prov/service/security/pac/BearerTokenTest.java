package org.openprovenance.prov.service.security.pac;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** A service that only takes access tokens: which ones it accepts, and what it answers to the others. */
public class BearerTokenTest {

    private static FakeProviders providers;
    private static SecuredServer server;
    private final HttpClient client = SecuredServer.browser(HttpClient.Redirect.NEVER);

    @BeforeClass
    public static void start() throws Exception {
        providers = new FakeProviders();
        String json = ("{'callbackUrl': 'SERVER/callback', 'configurations': {"
                + KeycloakLoginTest.DIRECT.replace("'role'", "'audience': 'provenance-store', 'role'") + "}}").replace('\'', '"');
        server = new SecuredServer(providers, json, "DirectBearerAuthClient", "isAuthenticated", null);
    }

    @AfterClass
    public static void stop() throws Exception {
        server.close();
        providers.close();
    }

    private static JWTClaimsSet.Builder claims() {
        return providers.directClaims("bob").audience("provenance-store");
    }

    private HttpResponse<String> with(JWTClaimsSet.Builder claims, KeyPair key, String kid) throws Exception {
        return server.get(client, "/provapi/x", "Authorization", "Bearer " + FakeProviders.sign(claims.build(), key, kid));
    }

    private int status(JWTClaimsSet.Builder claims) throws Exception {
        return with(claims, providers.realmKey, FakeProviders.KID).statusCode();
    }

    private static Date in(int seconds) {
        return new Date(System.currentTimeMillis() + seconds * 1000L);
    }

    @Test
    public void aTokenOfTheRealmIsAccepted() throws Exception {
        HttpResponse<String> response = with(claims(), providers.realmKey, FakeProviders.KID);
        assertEquals(200, response.statusCode());
        assertEquals("id-of-bob|bob", response.body());
        assertEquals("without a key id, the configured key", 200, with(claims(), providers.realmKey, null).statusCode());
        assertTrue("no session", response.headers().firstValue("Set-Cookie").isEmpty());
    }

    @Test
    public void noTokenOrOneThatIsNotOne() throws Exception {
        assertEquals(401, server.get(client, "/provapi/x").statusCode());
        assertEquals(401, server.get(client, "/provapi/x", "Authorization", "Bearer abc").statusCode());
        assertEquals(401, server.get(client, "/provapi/x", "Authorization", "Basic YTpi").statusCode());
    }

    @Test
    public void signedWithAnotherKey() throws Exception {
        assertEquals(401, with(claims(), providers.otherKey, FakeProviders.KID).statusCode());
        assertEquals(401, with(claims(), providers.otherKey, null).statusCode());
        assertEquals(401, with(claims(), providers.otherKey, "unknown").statusCode());
        // a JWT without a signature (alg none)
        assertEquals(401, server.get(client, "/provapi/x", "Authorization", "Bearer " + new com.nimbusds.jwt.PlainJWT(claims().build()).serialize()).statusCode());
    }

    @Test
    public void claimsThatAreNotTheRightOnes() throws Exception {
        assertEquals("another realm", 401, status(claims().issuer("https://elsewhere.example")));
        assertEquals("another client", 401, status(claims().claim("azp", "web-client")));
        assertEquals("another service", 401, status(claims().audience("agent-gateway")));
    }

    @Test
    public void timeLimits() throws Exception {
        assertEquals("expired", 401, status(claims().expirationTime(in(-300))));
        assertEquals("not valid yet", 401, status(claims().notBeforeTime(in(300))));
        // since pac4j 6.6.1, the clocks may differ by 60 s
        assertEquals("expired 20 s ago", 200, status(claims().expirationTime(in(-20))));
        assertEquals("valid in 20 s", 200, status(claims().notBeforeTime(in(20))));
    }

    @Test
    public void withoutTheRole() throws Exception {
        assertEquals(500, status(claims().claim("roles", List.of("reader"))));
        assertEquals(500, status(claims().claim("roles", null)));
    }
}
