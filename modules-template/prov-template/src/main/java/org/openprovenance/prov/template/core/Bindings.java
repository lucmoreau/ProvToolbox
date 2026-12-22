package org.openprovenance.prov.template.core;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;
import org.openprovenance.prov.model.exception.UncheckedException;
import org.openprovenance.prov.template.json.Descriptors;
import org.openprovenance.prov.template.json.QDescriptor;
import tools.jackson.core.JacksonException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class Bindings {
    public Map<String, Descriptors> var;
    public Map<String, Descriptors> vargen;
    public Map<String, String> context;


    @Override
    public String toString() {
        return "Bindings{" +
                "var=" + var +
                ", vargen=" + vargen +
                ", context=" + context +
                ", linked=" + linked +
                ", template='" + template + '\'' +
                '}';
    }

    public Map<String, String> linked;
    public String template;



    public static final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();

    public static Bindings importBindings(JsonNode json) {

        try {
            return mapper.treeToValue(json,Bindings.class);

        } catch (JacksonException e) {
            e.printStackTrace();
            throw new UncheckedException("JSON conversion to bean failed", e);
        }
    }

    public static final String JSON = "json";
    public static final String YAML = "yaml";
    private static final ObjectMapper yamlMapper = YAMLMapper.builder().configureForJackson2().build();

    /** The format of a bindings file, by its extension: yaml for .yaml and .yml, json for any other. */
    public static String formatOf(String filename) {
        String name = filename.toLowerCase(Locale.ROOT);
        return (name.endsWith(".yaml") || name.endsWith(".yml")) ? YAML : JSON;
    }

    /**
     * Reads bindings, in json or in yaml (T21).
     * @param format {@link #JSON}, {@link #YAML} or yml
     */
    public static Bindings read(InputStream is, String format) {
        switch (format.toLowerCase(Locale.ROOT)) {
            case JSON:
                return mapper.readValue(is, Bindings.class);
            case YAML:
            case "yml":
                return yamlMapper.readValue(is, Bindings.class);
            default:
                throw new IllegalArgumentException("unknown format of bindings: " + format + ", expected " + JSON + " or " + YAML);
        }
    }

    /** The JSON of bindings in yaml, as they are, for a tool that reads JSON only. */
    public static String yamlToJson(InputStream is) {
        return mapper.writeValueAsString(yamlMapper.readTree(is));
    }

    /** Reads bindings given as text, without their format: a JSON object starts with a brace; any other is taken for yaml. */
    public static Bindings read(String text) {
        return read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), text.stripLeading().startsWith("{") ? JSON : YAML);
    }

    public static Bindings fromStream(ObjectMapper om, InputStream is) throws IOException {
        return om.readValue(is, Bindings.class);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Bindings bindings = (Bindings) o;
        return Objects.equals(var, bindings.var) && Objects.equals(vargen, bindings.vargen) && Objects.equals(context, bindings.context) && Objects.equals(linked, bindings.linked) && Objects.equals(template, bindings.template);
    }

    @Override
    public int hashCode() {
        return Objects.hash(var, vargen, context, linked, template);
    }

    public void addVargen(String var, QDescriptor qDescriptor) {

        if (vargen==null) {
            vargen= new java.util.HashMap<>();
        }
        if (!vargen.containsKey(var)) {
            Descriptors value = new Descriptors();
            value.values = new java.util.ArrayList<>();
            value.values.add(qDescriptor);
            vargen.put(var, value);
        } else {
            if (vargen.get(var).values==null) {
                vargen.get(var).values = new java.util.ArrayList<>();
            }
            vargen.get(var).values.add(qDescriptor);
        }
    }
}