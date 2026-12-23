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
 * {@code {"hash": h}}, the hash of the record as its table holds it now.</p>
 */
public class StoreConformanceDriver {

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
                .newInstance(new HashMap<String, String>(), pf);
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
            principalManager.setPrincipal((String) step.get("principal"));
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
