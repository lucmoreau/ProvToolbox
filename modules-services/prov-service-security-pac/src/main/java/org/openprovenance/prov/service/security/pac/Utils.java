package org.openprovenance.prov.service.security.pac;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;


import org.pac4j.core.credentials.extractor.BearerAuthExtractor;
import org.pac4j.core.http.callback.NoParameterCallbackUrlResolver;
import org.pac4j.http.client.direct.DirectBearerAuthClient;
import org.pac4j.jwt.config.signature.RSASignatureConfiguration;
import org.pac4j.jwt.credentials.authenticator.JwtAuthenticator;
import org.pac4j.oauth.client.GitHubClient;
import org.pac4j.oidc.client.KeycloakOidcClient;
import org.pac4j.oidc.config.KeycloakOidcConfiguration;


public class Utils {

    private static final org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager.getLogger(Utils.class);

    static RSAPublicKey getRsaPublicKey(String publicKeyString) {
        KeyFactory kf = null;
        RSAPublicKey pubKey = null;
        try {
            kf = KeyFactory.getInstance("RSA");
            X509EncodedKeySpec keySpecX509 = new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyString));
            pubKey = (RSAPublicKey) kf.generatePublic(keySpecX509);

        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        } catch (InvalidKeySpecException e) {
            throw new RuntimeException(e);
        }
        return pubKey;
    }

    ObjectMapper om = JsonMapper.builderWithJackson2Defaults().build();

    public SecurityConfiguration readSecurityConfiguration(String configFileName) {
        try {
            return om.readValue(new File(configFileName), SecurityConfiguration.class);
        } catch (tools.jackson.core.JacksonException e) { // Jackson 3: unchecked, also for I/O errors (was IOException)
            throw new RuntimeException(e);
        }
    }
    /*
    public SecurityConfiguration readSecurityConfiguration(String configFileName) {
        try {
            if (TemplateService.NO_SECURITY_CONFIG.equals(configFileName)) {
                return null;
            }
            return om.readValue(new File(configFileName), SecurityConfiguration.class);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

     */


    static public DirectBearerAuthClient configureDirectBearerAuthClient(DirectBearerAuthClientConfiguration config) {
        DirectBearerAuthClient client = new DirectBearerAuthClient();
        JwtAuthenticator tokenAuthenticator = new JwtAuthenticator();
        tokenAuthenticator.setRealmName(config.getRealm());
        RSASignatureConfiguration signatureConfiguration;
        signatureConfiguration= new ClaimAndSignatureConfiguration(config.getClientId(), config.getRealmUri(), config.getAudience());
        signatureConfiguration.setPublicKey(Utils.getRsaPublicKey(config.getSignaturePublicKey()));
        signatureConfiguration.setPrivateKey(null);
        tokenAuthenticator.addSignatureConfiguration(signatureConfiguration);
        client.setRealmName(config.getRealm());
        client.setAuthenticator(tokenAuthenticator);
        client.setCredentialsExtractor(new BearerAuthExtractor());
        client.addAuthorizationGenerator(new RoleAuthorizationGenerator(config.getRole()));

        logger.info("DirectBearerAuthClient created: " + client);
        return client;
    }



    static public KeycloakOidcClient configureKeycloakOidcClient(KeycloakOidcClientConfiguration config) {
        KeycloakOidcConfiguration keycloakOidcConfiguration = new KeycloakOidcConfiguration();
        //keycloakOidcConfiguration.setDiscoveryURI("https://openprovenance.org/auth/realms/xplain/.well-known/openid-configuration");
        //keycloakOidcConfiguration.setDiscoveryURI(tplKeycloak);

        keycloakOidcConfiguration.setClientId(config.getClientId());
        keycloakOidcConfiguration.setRealm(config.getRealm());
        keycloakOidcConfiguration.setBaseUri(config.getBaseUri());

        KeycloakOidcClient client = new KeycloakOidcClient(keycloakOidcConfiguration);
        client.setCallbackUrl(config.getCallbackUrl());


        logger.info("KeycloakOidcClient created " + keycloakOidcConfiguration);

        return client;
    }


    /** the system property of that name, or else the environment variable, or else null */
    static public String systemOrEnvironment(String name) {
        String value = System.getProperty(name);
        if (value == null) {
            value = System.getenv(name);
        }
        return value;
    }

    /** the comma-separated allowlist held by the system property or environment variable named by variable */
    static public List<String> readAllowlist(String clientName, String variable) {
        if (variable == null || variable.isBlank()) {
            throw new IllegalStateException(clientName + ": allowlistEnv must name the system property or environment variable holding the allowlist");
        }
        String value = systemOrEnvironment(variable);
        if (value == null) {
            throw new IllegalStateException(clientName + ": no allowlist in system property or environment variable " + variable);
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(entry -> !entry.isEmpty()).collect(Collectors.toList());
    }

    static public GitHubClient configureGitHubClient(GitHubClientConfiguration config) {
        String variable = config.getClientSecretEnv();
        if (variable == null || variable.isBlank()) {
            throw new IllegalStateException("GitHubClient: clientSecretEnv must name the system property or environment variable holding the client secret");
        }
        String secret = systemOrEnvironment(variable);
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("GitHubClient: no client secret in system property or environment variable " + variable);
        }
        GitHubClient client = new GitHubClient(config.getClientId(), secret);
        client.setScope(config.getScope());
        // pac4j's default is no state: a callback would then be accepted in a browser that did not ask for it
        client.getConfiguration().setWithState(true);
        if (config.getCallbackUrl() != null) {
            client.setCallbackUrl(config.getCallbackUrl());
        }
        // GitHub requires the redirect_uri to equal the App's registered callback URL (unless the App
        // enables wildcard matching): no ?client_name= parameter is appended, and the CallbackFilter
        // finds this client through its defaultClient init-param instead
        client.setCallbackUrlResolver(new NoParameterCallbackUrlResolver());
        client.addAuthorizationGenerator(new GitHubProfiles.PrincipalGenerator());

        logger.info("GitHubClient created " + config);
        return client;
    }

    static public DirectBearerAuthClient configureGitHubBearerAuthClient(GitHubBearerAuthClientConfiguration config) {
        DirectBearerAuthClient client = new DirectBearerAuthClient();
        client.setName(ClientConfiguration.GITHUB_BEARER_AUTH_CLIENT);
        client.setRealmName(config.getRealm());
        client.setCredentialsExtractor(new BearerAuthExtractor());
        client.setAuthenticator(new GitHubTokenAuthenticator(ClientConfiguration.GITHUB_BEARER_AUTH_CLIENT, config.getCacheTtlSeconds()));

        logger.info("GitHubBearerAuthClient created " + config);
        return client;
    }

}
