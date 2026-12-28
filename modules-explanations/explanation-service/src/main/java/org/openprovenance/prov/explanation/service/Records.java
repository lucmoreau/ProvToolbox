package org.openprovenance.prov.explanation.service;

import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.IndexedDocument;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.template.log2prov.FileBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** From records in the store's JSON, {@code {"template", "id", "values": {variable: value}}}, to one PROV document. */
public final class Records {
    private static final Set<Class<?>> TYPES = Set.of(Integer.class, Long.class, Double.class, Float.class, Boolean.class, String.class);

    private final ProvFactory factory = new org.openprovenance.prov.vanilla.ProvFactory();
    private final Map<String, FileBuilder> builders;
    private final Map<String, String[]> order;
    private final Map<String, Function<Object[], ?>> beans;
    private final Map<String, String> names = new HashMap<>();
    /** By template, the type of each variable in the order of the record; the first place, the template's name, is null. */
    private final Map<String, Class<?>[]> types = new HashMap<>();

    /** "template.variable" of the values that the store does not keep, such as a person's name: a record need not have them. */
    private final Set<String> notStored;

    /** @param catalogue the package of the catalogue's generated {@code CatalogueDispatcher}, as the Java service's {@code catalogue.package}
     *  @param provHost the host in the documents' identifiers
     *  @param provApi  the address of the store's service, in the links that a document holds
     *  @param notStored "template.variable" of the values that the store does not keep */
    public Records(String catalogue, String provHost, String provApi, Set<String> notStored) {
        this.notStored = Set.copyOf(notStored);
        CatalogueDispatcherInterface<FileBuilder> dispatcher = dispatcher(catalogue, new HashMap<>(Map.of("PROV_HOST", provHost, "PROV_API", provApi)));
        builders = dispatcher.getDocumentBuilderDispatcher();
        order = dispatcher.getPropertyOrder();
        beans = dispatcher.getBeanConverter();
        JsonNode shortNames = JsonMapper.shared().readTree(dispatcher.getShortNames());
        for (String template : order.keySet()) names.put(template, shortNames.get(template).asString().replace('_', '-'));
        // a composite has no values of its own: its records are those of other templates
        Set<String> composites = dispatcher.getCsvConverter4OutputsComposite().keySet();
        for (String template : order.keySet()) if (!composites.contains(template)) types.put(template, typesOf(template));
    }

    @SuppressWarnings("unchecked")
    private CatalogueDispatcherInterface<FileBuilder> dispatcher(String catalogue, Map<String, String> settings) {
        String name = catalogue + ".CatalogueDispatcher";
        try {
            return (CatalogueDispatcherInterface<FileBuilder>) Class.forName(name).getConstructor(Map.class, ProvFactory.class).newInstance(settings, factory);
        } catch (ReflectiveOperationException | ClassCastException | LinkageError e) {
            throw new IllegalStateException("no catalogue " + catalogue + ": " + name + " cannot be loaded (is its jar on the class path?): " + e, e);
        }
    }

    public Set<String> templates() {
        return Set.copyOf(names.keySet());
    }

    /** A template's short name with "-" for "_", which is the name of the plan written for it; null for an unknown template. */
    public String nameOf(String template) {
        return names.get(template);
    }

    /** One document of all the records, in their order; an empty one of none. */
    public Document document(List<JsonNode> records) throws UnreadableRecord {
        IndexedDocument document = new IndexedDocument(factory, factory.newDocument());
        for (JsonNode record : records) {
            String template = record.path("template").asString("");
            document.merge(builders.get(template(template)).make(values(template, record.path("values"))));
        }
        return document.toDocument();
    }

    private String template(String template) throws UnreadableRecord {
        if (!types.containsKey(template)) throw new UnreadableRecord("no template " + template + " with values of its own in this catalogue");
        return template;
    }

    /** The values in the order of the template's builder, the template's name first, each in its variable's type. */
    Object[] values(String template, JsonNode values) throws UnreadableRecord {
        String[] names = order.get(template(template));
        Class<?>[] expected = types.get(template);
        if (!values.isObject()) throw new UnreadableRecord(template + ": the record has no values");
        Object[] record = new Object[names.length];
        record[0] = template;
        int absent = 0;
        for (int i = 1; i < names.length; i++) {
            JsonNode value = values.get(names[i]);
            String where = template + "." + names[i];
            if (value == null && notStored.contains(where)) {
                absent++;
                continue;
            }
            if (value == null) throw new UnreadableRecord(where + " is missing (a value that is not set is sent as null)");
            if (value.isNull()) continue;
            if (expected[i] == Integer.class) {
                if (!value.isIntegralNumber() || !value.canConvertToInt()) throw new UnreadableRecord(where + " is not an integer");
                record[i] = value.intValue();
            } else if (expected[i] == Long.class) {
                if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new UnreadableRecord(where + " is not a long integer");
                record[i] = value.longValue();
            } else if (expected[i] == Double.class || expected[i] == Float.class) {
                if (!value.isNumber()) throw new UnreadableRecord(where + " is not a number");
                record[i] = expected[i] == Double.class ? (Object) value.asDouble() : (Object) value.asFloat();
            } else if (expected[i] == Boolean.class) {
                if (!value.isBoolean()) throw new UnreadableRecord(where + " is not true or false");
                record[i] = value.booleanValue();
            } else {
                if (!value.isString()) throw new UnreadableRecord(where + " is not a text");
                record[i] = value.stringValue();
            }
        }
        if (values.size() != names.length - 1 - absent) {
            Set<String> unknown = new HashSet<>(values.propertyNames());
            Arrays.asList(names).forEach(unknown::remove);
            throw new UnreadableRecord(template + " has no variable " + String.join(", ", unknown));
        }
        return record;
    }

    /** Each template's variables in the order of the record, with their types' simple names; none for a composite. */
    Map<String, List<String>> variables() {
        Map<String, List<String>> all = new HashMap<>();
        for (String template : order.keySet()) {
            List<String> variables = new ArrayList<>();
            for (int i = 1; types.containsKey(template) && i < order.get(template).length; i++) {
                variables.add(order.get(template)[i] + " " + types.get(template)[i].getSimpleName());
            }
            all.put(template, variables);
        }
        return all;
    }

    /** The generated bean has a public field for each variable: its type is the one that the builder expects. */
    private Class<?>[] typesOf(String template) {
        String[] names = order.get(template);
        Object[] empty = new Object[names.length];
        empty[0] = template;
        Class<?> bean = beans.get(template).apply(empty).getClass();
        Class<?>[] found = new Class<?>[names.length];
        for (int i = 1; i < names.length; i++) {
            try {
                found[i] = bean.getField(names[i]).getType();
            } catch (NoSuchFieldException e) {
                throw new IllegalStateException(template + ": the bean has no variable " + names[i], e);
            }
            if (!TYPES.contains(found[i])) {
                throw new IllegalStateException(template + "." + names[i] + " is of a type not provided for: " + found[i]);
            }
        }
        return found;
    }
}
