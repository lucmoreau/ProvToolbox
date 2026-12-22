package org.openprovenance.prov.service.template;

import org.junit.Before;
import org.junit.Test;
import org.openprovenance.prov.service.client.ClientConfig;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Three records in a chain, a file transformed, then filtered, then used in a training, and what can be asked of them. */
public class StoredRecordsIT {
    private static final String TEMPLATES = "org.openprovenance.prov.template.library.plead.";
    private static final String JSON = "application/json", SVG = "image/svg+xml", TEMPLATE_JSON = "application/vnd.kcl.prov-template+json";
    private static final String TIME = "2026-12-22T10:00:00Z";

    private final String api = new ClientConfig(StoredRecordsIT.class).hostURLprefixContext + "/provapi";
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper om = JsonMapper.builderWithJackson2Defaults().build();

    private Map<String, Object> transforming, filtering, training;

    @Before
    public void submitChain() throws Exception {
        transforming = submit("PleadTransforming", Map.of("file", 900001, "method", 2, "n_rows", 5, "n_cols", 6));
        filtering = submit("PleadFiltering", Map.of("file", transforming.get("transformed_file"), "method", 2, "n_rows", 5, "n_cols", 6));
        training = submit("PleadTraining", Map.of("training_dataset", filtering.get("filtered_file")));
    }

    /** T56: what depends on the output of a record is found from this output, as from an input. */
    @Test
    public void forwardFromAnOutput() throws Exception {
        assertEquals("from the file it made", 3, forward(transforming, "plead_transforming", "transformed_file"));
        assertEquals("from the file it used", 3, forward(transforming, "plead_transforming", "file"));
        assertEquals("from all it made", 3, forward(transforming, "plead_transforming", null));
        assertEquals("from the next file", 2, forward(filtering, "plead_filtering", "filtered_file"));
        assertEquals("from the end of the chain", 1, forward(training, "plead_training", "pipeline"));
    }

    /** T61: the address of an element, which HTML explanations give. */
    @Test
    public void elementsHaveAnAddress() throws Exception {
        HttpResponse<String> file = get("/live/file/" + transforming.get("transformed_file") + ".provn");
        assertEquals(file.body(), 200, file.statusCode());
        assertTrue(file.body(), file.body().contains("entity(file:" + transforming.get("transformed_file")));
        assertEquals(200, get("/live/activity/" + training.get("training") + ".svg").statusCode());
    }

    /** T64: the name of a relation cannot add to the query. */
    @Test
    public void relationIsAName() throws Exception {
        assertEquals(200, get("/template/plead_filtering/last/2.json").statusCode());
        assertEquals(404, get("/template/plead_filtering%20--/last/2.json").statusCode());
        assertEquals(404, get("/template/plead_filtering%20--/records/2.json").statusCode());
        assertEquals(404, get("/live/file(1)%20as%20search_record%20where%20false%20--/1.provn").statusCode());
        assertEquals(400, post("/templates/records", JSON, "text/csv", Map.of("base_relation", "file(null,null) as x --")).statusCode());
        assertEquals(200, post("/templates/records", JSON, "text/csv", Map.of("base_relation", "file", "from_date", "2020-01-01", "limit", 5)).statusCode());
    }

    /** The number of records in the picture. */
    private int forward(Map<String, Object> record, String template, String property) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("id", record.get("ID"), "template", template, "style", "template",
                "parameters", Map.of("direction", "forward")));
        if (property != null) request.put("property", property);
        HttpResponse<String> response = post("/templates/viz", JSON, SVG, request);
        assertEquals(response.body(), 200, response.statusCode());
        return response.body().split("class=\"node\"", -1).length - 1;
    }

    private Map<String, Object> submit(String template, Map<String, Object> values) throws Exception {
        Map<String, Object> record = new HashMap<>(Map.of("isA", TEMPLATES + template, "filename", "a.csv", "organization", 3, "engineer", 4,
                "path", "/tmp/a", "time", TIME, "start", TIME, "end", TIME));
        record.putAll(values);
        HttpResponse<String> response = post("/statements", TEMPLATE_JSON, TEMPLATE_JSON, List.of(record));
        assertEquals(response.body(), 200, response.statusCode());
        @SuppressWarnings("unchecked") Map<String, Object> result = (Map<String, Object>) om.readValue(response.body(), List.class).get(0);
        return result;
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(api + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String type, String accept, Object body) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(api + path)).header("Content-Type", type).header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
}
