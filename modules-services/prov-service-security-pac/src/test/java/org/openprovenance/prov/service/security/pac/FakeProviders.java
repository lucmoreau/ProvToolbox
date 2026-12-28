package org.openprovenance.prov.service.security.pac;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A Keycloak realm and a GitHub, as far as a login needs them, on this machine. Whoever asks to log in is logged in
 *  at once, as {@link #ALICE} (Keycloak) or {@link #GITHUB_LOGIN} (GitHub), so that a client that follows
 *  redirects behaves as a browser whose user already has a session with the provider. */
class FakeProviders implements AutoCloseable {

    static final String REALM = "test";
    static final String KID = "realm-key";
    static final String ALICE = "alice", ALICE_ID = "0b6f7c1e-alice";
    static final String GITHUB_LOGIN = "octo-alice";
    static final int GITHUB_ID = 4242;

    /** the realm's key, and one that is not the realm's */
    final KeyPair realmKey = keyPair(), otherKey = keyPair();
    private final HttpServer server;
    private final Map<String, Map<String, String>> authorizations = new ConcurrentHashMap<>();
    /** the parameters of the last request to each token endpoint, by path */
    final Map<String, Map<String, String>> tokenRequests = new ConcurrentHashMap<>();
    /** Keycloak has not started yet: it answers 503 */
    volatile boolean down = false;
    /** sign the ID token with a key that is not the realm's */
    volatile boolean wrongKey = false;

    FakeProviders() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        String oidc = "/realms/" + REALM;
        on(oidc + "/.well-known/openid-configuration", x -> json(x, discovery()));
        on(oidc + "/protocol/openid-connect/certs", x -> json(x, new JWKSet(new RSAKey.Builder((RSAPublicKey) realmKey.getPublic())
                .keyID(KID).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build()).toString()));
        on(oidc + "/protocol/openid-connect/auth", x -> authorize(x, "&session_state=s1&iss=" + encode(realmUri())));
        on(oidc + "/protocol/openid-connect/token", this::keycloakToken);
        on(oidc + "/protocol/openid-connect/userinfo", x -> json(x, "{\"sub\":\"" + ALICE_ID + "\",\"preferred_username\":\"" + ALICE + "\"}"));
        on("/login/oauth/authorize", x -> authorize(x, ""));
        on("/login/oauth/access_token", x -> {
            Map<String, String> form = form(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            tokenRequests.put("github", form);
            send(x, 200, "application/x-www-form-urlencoded", "access_token=gho_fake&scope=read%3Auser&token_type=bearer");
        });
        on("/user", x -> json(x, "{\"login\":\"" + GITHUB_LOGIN + "\",\"id\":" + GITHUB_ID + ",\"type\":\"User\",\"site_admin\":false,"
                + "\"name\":\"Alice\",\"created_at\":\"2011-01-25T18:44:36Z\",\"public_repos\":2}"));
        server.start();
    }

    String base() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    String realmUri() {
        return base() + "/realms/" + REALM;
    }

    String publicKeyBase64() {
        return Base64.getEncoder().encodeToString(realmKey.getPublic().getEncoded());
    }

    /** The claims of an access token of a direct client, valid for five minutes; add to them, or replace some. */
    JWTClaimsSet.Builder directClaims(String user) {
        long now = System.currentTimeMillis();
        return new JWTClaimsSet.Builder().issuer(realmUri()).subject("id-of-" + user).claim("azp", "direct-client")
                .claim("preferred_username", user).claim("roles", List.of("provwriter"))
                .issueTime(new Date(now)).expirationTime(new Date(now + 300_000));
    }

    static String sign(JWTClaimsSet claims, KeyPair key, String kid) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
            jwt.sign(new RSASSASigner(key.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // what a Keycloak 26 realm publishes, as far as the clients read it
    private String discovery() {
        String p = realmUri() + "/protocol/openid-connect";
        return "{\"issuer\":\"" + realmUri() + "\",\"authorization_endpoint\":\"" + p + "/auth\",\"token_endpoint\":\"" + p + "/token\","
                + "\"userinfo_endpoint\":\"" + p + "/userinfo\",\"jwks_uri\":\"" + p + "/certs\",\"end_session_endpoint\":\"" + p + "/logout\","
                + "\"response_types_supported\":[\"code\",\"none\",\"id_token\",\"token\",\"id_token token\",\"code id_token\",\"code token\",\"code id_token token\"],"
                + "\"response_modes_supported\":[\"query\",\"fragment\",\"form_post\"],\"grant_types_supported\":[\"authorization_code\",\"refresh_token\",\"client_credentials\"],"
                + "\"subject_types_supported\":[\"public\",\"pairwise\"],\"scopes_supported\":[\"openid\",\"profile\",\"email\",\"roles\"],"
                + "\"id_token_signing_alg_values_supported\":[\"PS384\",\"RS384\",\"EdDSA\",\"ES384\",\"HS256\",\"HS512\",\"ES256\",\"RS256\",\"HS384\",\"ES512\",\"PS256\",\"PS512\",\"RS512\"],"
                + "\"token_endpoint_auth_methods_supported\":[\"private_key_jwt\",\"client_secret_basic\",\"client_secret_post\",\"tls_client_auth\",\"client_secret_jwt\"],"
                + "\"code_challenge_methods_supported\":[\"plain\",\"S256\"],\"authorization_response_iss_parameter_supported\":true}";
    }

    private void authorize(HttpExchange x, String more) throws IOException {
        Map<String, String> query = form(x.getRequestURI().getRawQuery());
        String code = UUID.randomUUID().toString();
        authorizations.put(code, query);
        String redirect = query.get("redirect_uri");
        x.getResponseHeaders().add("Location", redirect + (redirect.contains("?") ? "&" : "?") + "code=" + code
                + (query.containsKey("state") ? "&state=" + encode(query.get("state")) : "") + more);
        x.sendResponseHeaders(302, -1);
        x.close();
    }

    private void keycloakToken(HttpExchange x) throws IOException {
        Map<String, String> form = form(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        tokenRequests.put("keycloak", form);
        Map<String, String> asked = authorizations.remove(form.getOrDefault("code", ""));
        // a public client says who it is in the form, and proves with PKCE that it is the one that asked
        if (asked == null || !asked.get("client_id").equals(form.get("client_id")) || !asked.get("redirect_uri").equals(form.get("redirect_uri"))
                || asked.containsKey("code_challenge") && !asked.get("code_challenge").equals(s256(form.get("code_verifier")))) {
            send(x, 400, "application/json", "{\"error\":\"invalid_grant\"}");
            return;
        }
        String clientId = asked.get("client_id");
        long now = System.currentTimeMillis();
        JWTClaimsSet.Builder id = new JWTClaimsSet.Builder().issuer(realmUri()).subject(ALICE_ID).audience(clientId).claim("azp", clientId)
                .claim("typ", "ID").claim("sid", "s1").claim("preferred_username", ALICE).claim("email", "alice@example.org")
                .issueTime(new Date(now)).expirationTime(new Date(now + 300_000));
        if (asked.containsKey("nonce")) id.claim("nonce", asked.get("nonce"));
        JWTClaimsSet access = new JWTClaimsSet.Builder().issuer(realmUri()).subject(ALICE_ID).audience("account").claim("azp", clientId)
                .claim("typ", "Bearer").claim("sid", "s1").claim("preferred_username", ALICE)
                .claim("realm_access", Map.of("roles", List.of("realm-role")))
                .claim("resource_access", Map.of(clientId, Map.of("roles", List.of("client-role"))))
                .issueTime(new Date(now)).expirationTime(new Date(now + 300_000)).build();
        json(x, "{\"access_token\":\"" + sign(access, realmKey, KID) + "\",\"expires_in\":300,\"token_type\":\"Bearer\",\"scope\":\"openid profile email\","
                + "\"id_token\":\"" + sign(id.build(), wrongKey ? otherKey : realmKey, KID) + "\"}");
    }

    private static String s256(String verifier) {
        try {
            return verifier == null ? null : Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    interface Handler {
        void handle(HttpExchange x) throws IOException;
    }

    private void on(String path, Handler handler) {
        server.createContext(path, x -> {
            try {
                if (down) send(x, 503, "text/plain", "starting");
                else handler.handle(x);
            } catch (RuntimeException e) {
                send(x, 500, "text/plain", String.valueOf(e));
            }
        });
    }

    static Map<String, String> form(String encoded) {
        Map<String, String> result = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) return result;
        for (String pair : encoded.split("&")) {
            int i = pair.indexOf('=');
            result.put(URLDecoder.decode(i < 0 ? pair : pair.substring(0, i), StandardCharsets.UTF_8),
                    i < 0 ? "" : URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
        }
        return result;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static void json(HttpExchange x, String body) throws IOException {
        send(x, 200, "application/json", body);
    }

    private static void send(HttpExchange x, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", type);
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }

    private static KeyPair keyPair() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
