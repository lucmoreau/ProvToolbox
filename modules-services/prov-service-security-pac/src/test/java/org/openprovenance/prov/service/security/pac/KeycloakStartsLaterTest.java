package org.openprovenance.prov.service.security.pac;

import org.junit.Test;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

/** Started together, by Docker Compose for instance, the service may be ready before Keycloak. */
public class KeycloakStartsLaterTest {

    @Test
    public void theServiceRecovers() throws Exception {
        try (FakeProviders providers = new FakeProviders();
             SecuredServer server = new SecuredServer(providers, KeycloakLoginTest.JSON, "KeycloakOidcClient,DirectBearerAuthClient", "isAuthenticated", null)) {
            HttpClient browser = SecuredServer.browser(HttpClient.Redirect.ALWAYS);
            providers.down = true;
            assertNotEquals(200, server.get(browser, "/provapi/x").statusCode());
            assertNotEquals(200, server.get(browser, "/provapi/x").statusCode());
            providers.down = false;
            // pac4j waits between two attempts to read the configuration of the realm
            HttpResponse<String> response = server.get(browser, "/provapi/x");
            for (int i = 0; i < 24 && response.statusCode() != 200; i++) {
                Thread.sleep(500);
                response = server.get(browser, "/provapi/x");
            }
            assertEquals(200, response.statusCode());
        }
    }
}
