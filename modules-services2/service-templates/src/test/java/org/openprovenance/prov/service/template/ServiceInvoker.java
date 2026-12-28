package org.openprovenance.prov.service.template;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/** Calls a template service, with the token of a direct client when there is one. (With the JDK's client: Spring's, used before,
 *  brought its own versions of libraries of pac4j.) */
public class ServiceInvoker {
    static Logger logger = LogManager.getLogger(ServiceInvoker.class);
    public static final String APPLICATION_VND_KCL_PROV_TEMPLATE_JSON = "application/vnd.kcl.prov-template+json";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper om = new ObjectMapper();

    public String getAccessTokenValue(String url, String name, String password, String clientid) {
        String form = Map.of("grant_type", "password", "username", name, "password", password, "client_id", clientid).entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build());
        if (response.statusCode() != 200) throw new IllegalStateException("no token: " + response.statusCode() + " " + response.body());
        JsonNode token = om.readTree(response.body()).get("access_token");
        return Objects.requireNonNull(token, "access_token").asString();
    }

    /** Posts data as JSON, and reads the answer; an error status is an {@link IllegalStateException}. */
    public <Tin, Tout> Optional<Tout> postInstructionsInOut(String serviceEndpoint, Tin data, TypeReference<Tout> type, String accessTokenValue) {
        String json = om.writeValueAsString(data);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(serviceEndpoint)).timeout(TIMEOUT)
                .header("Content-Type", APPLICATION_VND_KCL_PROV_TEMPLATE_JSON)
                .header("Accept", APPLICATION_VND_KCL_PROV_TEMPLATE_JSON)
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (accessTokenValue != null) request.header("Authorization", "Bearer " + accessTokenValue);
        HttpResponse<String> response = send(request.build());
        int status = response.statusCode();
        if (status >= 400) {
            logger.error("Response status: {}, headers: {}, body: {}", status, response.headers().map(), response.body());
            throw new IllegalStateException(String.format("%s %d for input data:\n %s\n", status < 500 ? "4xxClientError" : "5xxServerError", status, json));
        }
        return response.body().isBlank() ? Optional.empty() : Optional.of(om.readValue(response.body(), type));
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}
