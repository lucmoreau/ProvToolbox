package org.openprovenance.prov.service.core;

import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.model.interop.PrincipalManager;
import org.openprovenance.prov.model.interop.SubmissionKeyManager;
import org.openprovenance.prov.template.log2prov.FileBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Function;

/**
 * The store of the Java service, without the service: its parts assembled as {@link TemplateService} assembles them, on a
 * database given by its JDBC URL, to run a script of submissions and write what each answered.
 *
 * <p>For the conformance tests of the Rust store ({@code modules-rust/provstore/tests/conformance.rs}), which send the same
 * submissions to both stores and compare the answers and the tables. The submissions follow the path of a request posted to
 * {@code /statements}: {@link TemplateLogic#processIncomingJson}, in a transaction, with the principal and the submission key
 * that the service takes from the request.</p>
 *
 * <p>Arguments: the JDBC URL, the user, the package of the catalogue, the file of the script, the file of the answers.
 * The script is a JSON array of steps:
 * {@code {"op": "submit", "principal": p, "key": k or null, "body": [beans]}}, answered by {@code {"ok": [answers], "hashes": [hash records]}} or by
 * {@code {"error": class, "message": m}}; and {@code {"op": "hash", "template": t, "id": n, "principal": p}}, answered by
 * {@code {"hash": h}}, the hash of the record as its table holds it now. The other steps are the questions of the service's
 * reading endpoints, each named in the code beside its step: {@code readers}, {@code csv}, {@code last}, {@code records},
 * {@code search}, {@code search_csv}, {@code live}, {@code stored_hash}, {@code rehash}, {@code query}, a named query from its text, and {@code traverse} and {@code slice}, the connections of a traversal.</p>
 */
public class StoreConformanceDriver {

    /** A value as the service's mapper writes it in a response. */
    private static Object viaMapper(ObjectMapper om, Object value) {
        return om.readValue(om.writeValueAsString(value), Object.class);
    }

    /** A document, as the service writes it in the two notations, and the text that Graphviz draws. */
    private static void write(Map<String, Object> answer, org.openprovenance.prov.model.Document document) throws Exception {
        java.io.ByteArrayOutputStream jsonld = new java.io.ByteArrayOutputStream(), provn = new java.io.ByteArrayOutputStream();
        new org.openprovenance.prov.core.jsonld11.serialization.ProvSerialiser().serialiseDocument(jsonld, document, true);
        new org.openprovenance.prov.notation.ProvSerialiser(new org.openprovenance.prov.vanilla.ProvFactory()).serialiseDocument(provn, document, true);
        answer.put("jsonld", jsonld.toString(java.nio.charset.StandardCharsets.UTF_8));
        java.io.ByteArrayOutputStream dot = new java.io.ByteArrayOutputStream();
        new org.openprovenance.prov.dot.ProvSerialiser(new org.openprovenance.prov.vanilla.ProvFactory(), "dot", 100).serialiseDocument(dot, document, true);
        answer.put("dot", dot.toString(java.nio.charset.StandardCharsets.UTF_8));
        for (boolean invalidation : new boolean[]{false, true}) {   // the formats qualified.svg and qualified-inv.svg, as text
            java.io.ByteArrayOutputStream qualified = new java.io.ByteArrayOutputStream();
            new org.openprovenance.prov.dot.ProvSerialiser(new org.openprovenance.prov.vanilla.ProvFactory(), "dot",
                    org.openprovenance.prov.viz.QualifiedFormats.QUALIFIED_MAX_STRING_LENGTH, true, invalidation).serialiseDocument(qualified, document, true);
            answer.put(invalidation ? "qualified-inv" : "qualified", qualified.toString(java.nio.charset.StandardCharsets.UTF_8));
        }
        answer.put("provn", provn.toString(java.nio.charset.StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        String jdbcUrl = args[0], user = args[1], cataloguePackage = args[2];
        Path script = Path.of(args[3]), answers = Path.of(args[4]);

        ObjectMapper om = JsonMapper.builderWithJackson2Defaults()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
                .build();
        ProvFactory pf = new org.openprovenance.prov.vanilla.ProvFactory();
        Storage storage = new Storage();
        PrincipalManager principalManager = new PrincipalManager();
        SubmissionKeyManager submissionKeyManager = new SubmissionKeyManager();

        // as the service with a pool of connections: each submission one transaction
        Connection conn = storage.setup(jdbcUrl, user, "");
        PooledConnections pool = new PooledConnections(() -> storage.setup(jdbcUrl, user, ""), 2);
        Querier querier = new Querier(storage, conn, pool, () -> storage.setup(jdbcUrl, user, ""));
        Function<String, ResultSet> queryExecutor = statement -> {
            try {
                return storage.executeQuery(querier.currentConnection(), statement);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        };

        TemplateLogic[] logic = new TemplateLogic[1];
        @SuppressWarnings("unchecked")
        CatalogueDispatcherInterface<FileBuilder> dispatcher = (CatalogueDispatcherInterface<FileBuilder>) Class.forName(cataloguePackage + ".CatalogueDispatcher")
                .getConstructor(Map.class, ProvFactory.class)
                .newInstance(new HashMap<>(Map.of(TemplateService.PROV_API, "http://localhost:8080/ems/provapi")), pf);
        dispatcher.initEnactorConverter(queryExecutor, (id, template) -> logic[0].submitPostProcessing(id, template), principalManager::getPrincipal);
        dispatcher.initCompositeEnactorConverter(queryExecutor, (id, template) -> logic[0].submitPostProcessing(id, template), principalManager::getPrincipal);
        Map<String, TemplateService.Linker> linkers = om.readValue(dispatcher.getLinkers(), om.getTypeFactory().constructMapType(HashMap.class, String.class, TemplateService.Linker.class));

        // (the constructor installs in the database what the service installs when it starts)
        TemplateQuery templateQuery = new TemplateQuery(querier, dispatcher, principalManager, linkers, om);
        logic[0] = new TemplateLogic(pf, templateQuery, templateQuery.getShortNames(), dispatcher, principalManager, null, om, null);

        List<Map<String, Object>> steps = om.readValue(Files.readString(script), new TypeReference<List<Map<String, Object>>>() {});
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            Map<String, Object> answer = new LinkedHashMap<>();
            String principal = (String) step.get("principal");
            principalManager.setPrincipal(principal);
            try {
                if ("submit".equals(step.get("op"))) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> body = (List<Map<String, Object>>) step.get("body");
                    String key = (String) step.get("key");
                    if (key != null) submissionKeyManager.setSubmissionKey(key);
                    SubmissionReceipts.begin();
                    List<SubmissionReceipts.Receipt> receipts;
                    try {
                        List<Object> result = logic[0].processIncomingJson(body, TemplateService.APPLICATION_VND_KCL_PROV_TEMPLATE_JSON);
                        // through the service's own mapper, as the response is written
                        answer.put("ok", om.readValue(om.writeValueAsString(result), Object.class));
                    } finally {
                        submissionKeyManager.clearSubmissionKey();
                        receipts = SubmissionReceipts.end();
                    }
                    List<Object> hashes = new ArrayList<>();
                    for (SubmissionReceipts.Receipt receipt : receipts) hashes.add(om.readValue(receipt.hash(), Object.class));
                    answer.put("hashes", hashes);
                } else if ("hash".equals(step.get("op"))) {
                    String template = (String) step.get("template");
                    int id = ((Number) step.get("id")).intValue();
                    List<Object[]> records = templateQuery.query(template, id, false, (String) step.get("principal"));
                    Map<String, String> hash = records.isEmpty() ? null
                            : records.size() > 1 ? templateQuery.computeHash(template, id, records) : templateQuery.computeHash(template, id, records.get(0));
                    answer.put("hash", hash == null ? null : hash.get(TemplateQuery.SHA_3_512));
                    answer.put("records", records.size());
                } else if ("query".equals(step.get("op"))) {
                    // POST /query/{query}/post, from the text of the query's file: the body of the service's answer
                    org.openprovenance.prov.service.core.readers.QueryParameters parameters = new org.openprovenance.prov.service.core.readers.QueryParameters();
                    @SuppressWarnings("unchecked")
                    Map<String, Object> given = (Map<String, Object>) step.get("parameters");
                    if (given != null) given.forEach(parameters::put);
                    String sql = QueryService.substituteParams((String) step.get("sql"), parameters);
                    answer.put("sql", sql);
                    answer.put("body", tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build().writeValueAsString(templateQuery.queryFromSql(sql, true)));
                } else if ("traversal_sql".equals(step.get("op"))) {
                    // the texts of the traversal functions that do not depend on the catalogue, as the store holds them
                    Map<String, String> texts = new LinkedHashMap<>();
                    for (String field : TemplateQuery.TRAVERSAL_TEXTS) {
                        java.lang.reflect.Field f = TemplateQuery.class.getDeclaredField(field);
                        f.setAccessible(true);
                        texts.put(field, (String) f.get(templateQuery));
                    }
                    texts.put("backward_traversal", templateQuery.generateBackwardTemplateTraversal(null));
                    texts.put("forward_traversal", templateQuery.generateForwardTemplateTraversal());
                    answer.put("texts", texts);
                } else if ("traverse".equals(step.get("op")) || "slice".equals(step.get("op"))) {
                    // the connections that the service's traversals are drawn from, and whether the walk was cut
                    Set<org.openprovenance.prov.model.StatementOrBundle.Kind> kinds = new HashSet<>();
                    @SuppressWarnings("unchecked")
                    List<Number> ordinals = (List<Number>) step.get("relations");
                    for (Number ordinal : ordinals) kinds.add(org.openprovenance.prov.model.StatementOrBundle.Kind.values()[ordinal.intValue()]);
                    TraversalBounds bounds = new TraversalBounds(
                            step.get("max_depth") == null ? null : ((Number) step.get("max_depth")).intValue(),
                            step.get("max_nodes") == null ? null : ((Number) step.get("max_nodes")).intValue());
                    java.util.concurrent.atomic.AtomicBoolean cut = new java.util.concurrent.atomic.AtomicBoolean(false);
                    List<TemplateQuery.TemplateConnection> connections = "traverse".equals(step.get("op"))
                            ? templateQuery.recursiveTraversal(((Number) step.get("id")).intValue(), (String) step.get("template"), (String) step.get("property"),
                                    kinds, Boolean.TRUE.equals(step.get("forward")), principal, bounds, cut)
                            : templateQuery.sliceTraversal(((Number) step.get("id")).intValue(), (String) step.get("template"), (String) step.get("property"),
                                    ((Number) step.get("to_id")).intValue(), (String) step.get("to_template"), (String) step.get("to_property"),
                                    kinds, principal, bounds, cut);
                    answer.put("connections", viaMapper(om, connections));
                    answer.put("cut", cut.get());
                } else if ("semantic_type".equals(step.get("op"))) {
                    // what a drawing says of the record it starts from, when no connection brings it; the step names the column of
                    // the type, as the templates of the library have none
                    java.lang.reflect.Field types = TemplateQuery.class.getDeclaredField("semanticType");
                    types.setAccessible(true);
                    types.set(templateQuery, Map.of((String) step.get("full_name"), (String) step.get("column")));
                    answer.put("type", templateQuery.semanticTypeOf((String) step.get("template"), ((Number) step.get("id")).intValue(), principal));
                } else if ("readers".equals(step.get("op"))) {
                    @SuppressWarnings("unchecked")
                    List<String> readers = (List<String>) step.get("readers");
                    templateQuery.setReaders(readers);
                    answer.put("readers", readers);
                } else if ("csv".equals(step.get("op"))) {
                    // GET /template/{template}/{id}.csv
                    List<String> lines = new ArrayList<>();
                    for (Object[] record : templateQuery.query((String) step.get("template"), ((Number) step.get("id")).intValue(), false, principal)) {
                        lines.add(RecordCsv.line(dispatcher.getCsvConverter(), record));
                    }
                    answer.put("lines", lines);
                } else if ("document".equals(step.get("op"))) {
                    // GET /template/{template}/{id}.jsonld and .provn; or, with "key", POST /templates.jsonld and .provn
                    List<Object[]> records = step.get("key") == null
                            ? templateQuery.query((String) step.get("template"), ((Number) step.get("id")).intValue(), false, principal)
                            : templateQuery.queryTemplates(om.readValue(om.writeValueAsString(Map.of("key", step.get("key"))), org.openprovenance.prov.service.core.readers.TableKeyList.class), false, principal);
                    write(answer, templateQuery.constructDocument(dispatcher.getDocumentBuilderDispatcher(), records));
                } else if ("node".equals(step.get("op")) || "live_node".equals(step.get("op"))) {
                    // GET /template/{template}/{id}/{variable}, and GET /live/{relation}/{id}, as TemplateService answers them
                    boolean live = "live_node".equals(step.get("op"));
                    List<Object[]> records;
                    List<TemplateQuery.RecordEntry2> entries = null;
                    if (live) {
                        entries = logic[0].generateLiveNode((String) step.get("relation"), ((Number) step.get("id")).intValue(), principal);
                        org.openprovenance.prov.service.core.readers.TableKeyList keys = new org.openprovenance.prov.service.core.readers.TableKeyList();
                        for (TemplateQuery.RecordEntry2 entry : entries) {
                            org.openprovenance.prov.service.core.readers.TableKey tableKey = new org.openprovenance.prov.service.core.readers.TableKey();
                            tableKey.isA = templateQuery.getLongNames().getOrDefault(entry.table_name, entry.table_name);
                            tableKey.ID = entry.key;
                            keys.key.add(tableKey);
                        }
                        records = templateQuery.queryTemplates(keys, false, principal);
                    } else {
                        records = templateQuery.query((String) step.get("template"), ((Number) step.get("id")).intValue(), false, principal);
                    }
                    org.openprovenance.prov.model.Document all = templateQuery.constructDocument(dispatcher.getDocumentBuilderDispatcher(), records);
                    Collection<Object> selections = live ? new HashSet<>() : new LinkedList<>();
                    for (int i = 0; i < records.size(); i++) {
                        Object[] record = records.get(i);
                        String template = live ? (String) record[0] : (String) step.get("template");
                        int index = Arrays.asList(dispatcher.getPropertyOrder().get(template)).indexOf(live ? entries.get(i).property : (String) step.get("variable"));
                        selections.add(dispatcher.getRecordMaker().get(template).apply(record)[index]);
                    }
                    org.openprovenance.prov.model.Document selected = pf.newDocument();
                    selected.setNamespace(all.getNamespace());
                    org.openprovenance.prov.model.ProvUtilities u = new org.openprovenance.prov.model.ProvUtilities();
                    for (Object selection : selections) {
                        String uri = ((org.openprovenance.prov.model.QualifiedName) selection).getUri();
                        u.getEntity(all).stream().filter(e -> uri.equals(e.getId().getUri())).forEach(e -> selected.getStatementOrBundle().add(e));
                        u.getAgent(all).stream().filter(e -> uri.equals(e.getId().getUri())).forEach(e -> selected.getStatementOrBundle().add(e));
                        u.getActivity(all).stream().filter(e -> uri.equals(e.getId().getUri())).forEach(e -> selected.getStatementOrBundle().add(e));
                    }
                    write(answer, selected);
                } else if ("last".equals(step.get("op"))) {
                    // GET /template/{relation}/last/{count}.json
                    answer.put("ids", templateQuery.queryIds4MostRecentTemplatesRecords((String) step.get("relation"), ((Number) step.get("count")).intValue(), principal));
                } else if ("records".equals(step.get("op"))) {
                    // GET /template/{relation}/records/{count}.json
                    answer.put("rows", viaMapper(om, templateQuery.queryMostRecentTemplatesRecords((String) step.get("relation"), ((Number) step.get("count")).intValue(), principal)));
                } else if ("search".equals(step.get("op"))) {
                    // POST /templates/records
                    org.openprovenance.prov.service.core.readers.SearchConfig config = new org.openprovenance.prov.service.core.readers.SearchConfig();
                    config.base_relation = (String) step.get("base_relation");
                    config.from_date = (String) step.get("from_date");
                    config.to_date = (String) step.get("to_date");
                    config.limit = step.get("limit") == null ? null : ((Number) step.get("limit")).intValue();
                    answer.put("entries", viaMapper(om, templateQuery.queryTemplatesRecords(config, principal, Boolean.TRUE.equals(step.get("composite")))));
                } else if ("search_csv".equals(step.get("op"))) {
                    // POST /templates/records: the body of the service's answer, written as TemplateService.getTemplatesRecords writes it
                    org.openprovenance.prov.service.core.readers.SearchConfig config = new org.openprovenance.prov.service.core.readers.SearchConfig();
                    config.base_relation = (String) step.get("base_relation");
                    config.from_date = (String) step.get("from_date");
                    config.to_date = (String) step.get("to_date");
                    config.limit = step.get("limit") == null ? null : ((Number) step.get("limit")).intValue();
                    java.io.StringWriter text = new java.io.StringWriter();
                    ObjectMapper om2 = JsonMapper.builderWithJackson2Defaults().build();
                    org.apache.commons.csv.CSVPrinter printer = new org.apache.commons.csv.CSVPrinter(text, org.apache.commons.csv.CSVFormat.DEFAULT.withHeader());
                    printer.printComment("Generated by TemplateService");
                    printer.printRecord("id", "created_at", "base_relation", "table_name", "key", "principal", "authorized", "hash");
                    for (TemplateQuery.RecordEntry2 record : templateQuery.queryTemplatesRecords(config, principal, true)) {
                        printer.printRecord(record.id, record.created_at, record.base_relation, record.table_name, record.key, record.principal, record.authorized, om2.writeValueAsString(record.hash));
                    }
                    printer.flush();
                    answer.put("body", text.toString());
                } else if ("live".equals(step.get("op"))) {
                    // the records of GET /live/{relation}/{id}
                    Integer limit = step.get("limit") == null ? null : ((Number) step.get("limit")).intValue();
                    answer.put("entries", viaMapper(om, templateQuery.queryTemplatesRecordsById((String) step.get("relation"), ((Number) step.get("id")).intValue(), limit, principal)));
                } else if ("stored_hash".equals(step.get("op"))) {
                    // GET /hash/template/{template}/{id}
                    answer.put("hash", templateQuery.retrieveHash((String) step.get("template"), ((Number) step.get("id")).intValue(), principal));
                } else if ("rehash".equals(step.get("op"))) {
                    // GET /rehash/template/{template}/{id}, as the service computes it
                    String template = (String) step.get("template");
                    int id = ((Number) step.get("id")).intValue();
                    List<Object[]> records = templateQuery.query(template, id, false, principal);
                    if (records.size() != 1) {
                        answer.put("not_found", records.size());
                    } else {
                        Map<String, String> hash = templateQuery.computeHash(template, id, records.get(0));
                        Map<String, String> stored = templateQuery.retrieveHash(template, id, principal);
                        for (String key : stored.keySet()) {
                            if (key.equals("csv")) continue;
                            hash.put(key + ".check", String.valueOf(stored.get(key).equals(hash.get(key))));
                        }
                        answer.put("rehash", hash);
                    }
                } else {
                    throw new IllegalArgumentException("unknown op " + step.get("op"));
                }
            } catch (Throwable e) {
                answer.clear();
                answer.put("error", e.getClass().getSimpleName());
                answer.put("message", String.valueOf(e.getMessage()));
                Throwable cause = e.getCause();
                if (cause != null) answer.put("cause", cause.getClass().getSimpleName() + ": " + cause.getMessage());
            }
            out.add(answer);
        }
        // a null is an answer too
        Files.writeString(answers, JsonMapper.builderWithJackson2Defaults().build().writeValueAsString(out));
        System.exit(0);   // the pool's threads would keep the JVM
    }
}
