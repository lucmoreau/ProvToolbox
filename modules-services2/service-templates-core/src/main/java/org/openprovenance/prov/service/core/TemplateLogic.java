package org.openprovenance.prov.service.core;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.openprovenance.prov.model.BeanTraversal;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.model.interop.PrincipalManager;
import org.openprovenance.prov.scala.iface.Explainer;
import org.openprovenance.prov.scala.iface.XFactory;
import org.openprovenance.prov.service.core.dispatch.EnactCsvRecords;
import org.openprovenance.prov.service.core.progress.ProgressListener;
import org.openprovenance.prov.service.core.readers.TemplatesSliceConfig;
import org.openprovenance.prov.service.core.readers.TemplatesVizConfig;
import org.openprovenance.prov.template.log2prov.FileBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.openprovenance.prov.model.interop.InteropMediaType.MEDIA_TEXT_CSV;
import static org.openprovenance.prov.service.core.TemplateService.*;
import static org.openprovenance.prov.template.compiler.common.Constants.*;

public class TemplateLogic {


    public static final String HTTP_HEADER_CONTENT_PROV_HASH = "PROV-Hash";
    public static final String HTTP_HEADER_LOCATION = "Location";
    public static final String HTTP_HEADER_ACCEPT_PROV_HASH = "Accept-PROV-hash";
    /** Asks for the signed receipt of each record; the value lists the algorithms accepted ({@code Ed25519}). */
    public static final String HTTP_HEADER_ACCEPT_PROV_SIGNATURE = "Accept-PROV-Signature";
    /** The signed receipt of a record (see {@link ReceiptSigner}); one header per record, in the order of the records. */
    public static final String HTTP_HEADER_CONTENT_PROV_SIGNATURE = "PROV-Signature";
    /** Instead of the hashes and signatures of a submission whose records are too many for headers: their number. */
    public static final String HTTP_HEADER_PROV_RECEIPTS_OMITTED = "PROV-Receipts-Omitted";
    public static final String HTTP_HEADER_ACCEPT_PROV_EXPLANATION = "Accept-PROV-explanation";
    public static final String HTTP_HEADER_IDEMPOTENCY_KEY = "Idempotency-Key";
    static Logger logger = LogManager.getLogger(TemplateLogic.class);
    private final ProvFactory pf;
    private final CatalogueDispatcherInterface<FileBuilder> templateDispatcher;
    private final Map<String, FileBuilder> documentBuilderDispatcher;
    private final ServiceUtils utils;
    private final ObjectMapper om;

    private final EnactCsvRecords<Object> enactCsvRecords= new EnactCsvRecords<>();
    private final TemplateQuery templateQuery;
    private final Map<String, Map<String, Set<String>>> typeAssignment;
    private final Map<String, Map<String, List<String>>> successors;
    private final PrincipalManager principalManager;
    private final Map<String, String> shortNames;
    private final Map<String, String> semanticType;
    private final String nlgXplanStrategy;
    /** Signs the receipts of the records submitted; null if this service does not. */
    private ReceiptSigner receiptSigner;

    /** Thread-scoped Idempotency-Key set by the service per request; the
     *  duplicate-recovery path below consults it. State is a static
     *  thread-local, so this instance mirrors the one in TemplateService. */
    private final org.openprovenance.prov.model.interop.SubmissionKeyManager submissionKeyManager =
            new org.openprovenance.prov.model.interop.SubmissionKeyManager();


    public TemplateLogic(ProvFactory pf, TemplateQuery templateQuery, Map<String, String> shortNames, CatalogueDispatcherInterface<FileBuilder> templateDispatcher, PrincipalManager principalManager, ServiceUtils utils, ObjectMapper om, String nlgXplanStrategy) {
        this.pf = pf;
        this.templateDispatcher = templateDispatcher;
        this.documentBuilderDispatcher = templateDispatcher.getDocumentBuilderDispatcher();
        this.utils = utils;
        // Jackson 3: mappers are immutable; a copy of om with NON_NULL inclusion (was set on om itself)
        this.om = om.rebuild().changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)).build();
        this.templateQuery = templateQuery;
        this.typeAssignment = templateDispatcher.getTypeAssignment();
        this.successors = templateDispatcher.getSuccessors();
        this.principalManager = principalManager;
        this.shortNames=shortNames;
        this.semanticType=templateDispatcher.getSemanticType();
        this.nlgXplanStrategy = nlgXplanStrategy;
    }

    public void setReceiptSigner(ReceiptSigner receiptSigner) {
        this.receiptSigner = receiptSigner;
    }

    /**
     * Stores the records of a request, each under its own template ({@code isA}): a request can have records of several
     * templates, simple and composite (T65).
     * @throws UnknownTemplateException before anything is stored, if a record or an element names no template of the catalogue
     */
    public List<Object> processIncomingJson(List<Map<String, Object>> entries, String acceptHeader) {
        entries.forEach(this::checkTemplates);
        List<Object> recordsResult=new LinkedList<>();
        for (Map<String, Object> entry : entries) {
            final String isA=(String) entry.get(IS_A);
            if (templateDispatcher.getEnactorConverter().get(isA)!=null) {
                recordsResult.add(enactSimple(isA, entry, acceptHeader));
            } else {
                recordsResult.addAll(enactComposite(isA, entry, acceptHeader));
            }
        }
        return recordsResult;
    }

    private Object enactSimple(String isA, Map<String, Object> entry, String acceptHeader) {
        Function<Object[],?> enactor=templateDispatcher.getEnactorConverter().get(isA);
        Object[] array = convertToArray(entry, templateDispatcher.getPropertyOrder().get(isA));
        if (acceptHeader.equals(APPLICATION_VND_KCL_PROV_TEMPLATE_JSON)) {
            return enactWithDuplicateRecovery(() -> templateQuery.inTransaction(() -> enactor.apply(array)), -1);
        }
        return templateDispatcher.getCsvConverter4Outputs().get(isA).apply(templateQuery.inTransaction(() -> enactor.apply(array)));
    }

    private List<Object> enactComposite(String isA, Map<String, Object> composite, String acceptHeader) {
        Map<String, String[]> properties= templateDispatcher.getPropertyOrder();
        List<Object[]> objects = new LinkedList<>();
        objects.add(convertToArray(composite, properties.get(isA)));
        for (Map<String, Object> composee: elements(composite)) {
            objects.add(convertToArray(composee, properties.get((String) composee.get(IS_A))));
        }
        Function<List<Object[]>,?> compositeEnactor = templateDispatcher.getCompositeEnactorConverter().get(isA);
        if (acceptHeader.equals(APPLICATION_VND_KCL_PROV_TEMPLATE_JSON)) {
            return List.of(SubmissionReceipts.ofOneRecord(() -> enactWithDuplicateRecovery(() -> templateQuery.inTransaction(() -> compositeEnactor.apply(objects)), objects.size() - 1)));
        }
        String csvLines = templateDispatcher.getCsvConverter4OutputsComposite().get(isA).apply(SubmissionReceipts.ofOneRecord(() -> templateQuery.inTransaction(() -> compositeEnactor.apply(objects))));
        logger.info(csvLines);
        return List.of((Object[]) EnactCsvRecords.csvLines(csvLines));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> elements(Map<String, Object> composite) {
        Object elements = composite.get(ELEMENTS);
        if (!(elements instanceof List)) throw new UnknownTemplateException("a composite record without " + ELEMENTS + ": " + composite.get(IS_A));
        return (List<Map<String, Object>>) elements;
    }

    private void checkTemplates(Map<String, Object> entry) {
        Object isA = entry.get(IS_A);
        if (isA instanceof String && templateDispatcher.getEnactorConverter().get(isA) != null) return;
        if (!(isA instanceof String) || templateDispatcher.getCompositeEnactorConverter().get(isA) == null) {
            throw new UnknownTemplateException("no template " + isA + " in this catalogue (the " + IS_A + " of a record)");
        }
        for (Map<String, Object> composee : elements(entry)) {
            Object is2A = composee.get(IS_A);
            if (!(is2A instanceof String) || templateDispatcher.getPropertyOrder().get(is2A) == null) {
                throw new UnknownTemplateException("no template " + is2A + " in this catalogue (the " + IS_A + " of an element of a " + isA + ")");
            }
        }
    }

    /** A record of a template that the catalogue does not have (answered 400 Bad Request; nothing is stored). */
    public static class UnknownTemplateException extends RuntimeException {
        public UnknownTemplateException(String message) {
            super(message);
        }
    }

    /**
     * Statement-POST idempotency (the {@code Idempotency-Key} header): a keyed
     * duplicate raises a unique violation on {@code record_index_submission_key},
     * which aborts the whole composed statement — template insert included — so
     * nothing was duplicated and the original submission's rows are intact.
     * This catches exactly that violation and replays the original response
     * from the store ({@link TemplateQuery#recoverBySubmissionKey}); every
     * other failure propagates unchanged, as does every failure of a keyless
     * enactment.
     *
     * <p>A re-shaped resend is refused, never answered with the first response:
     * a composite resent under its key with another number of elements than the
     * one the store holds raises {@link ReshapedResendException} (the service
     * answers 409 Conflict). Replaying the stored response would hand the client
     * fewer (or more) elements than it sent, and a client reading them by
     * position reads past the end — nextgen T-518, where a ledger posting gained
     * lines after it was first posted.</p>
     *
     * @param sentElements the composite's element count, or -1 for a simple template
     */
    private Object enactWithDuplicateRecovery(Supplier<Object> enactment, int sentElements) {
        String submissionKey = submissionKeyManager.getSubmissionKey();
        if (submissionKey == null) {
            return enactment.get();
        }
        int receipts = SubmissionReceipts.size();
        try {
            return enactment.get();
        } catch (RuntimeException e) {
            SubmissionReceipts.rollback(receipts);
            if (!isSubmissionKeyConflict(e)) {
                throw e;
            }
            Map<String, Object> original = templateQuery.recoverBySubmissionKey(submissionKey);
            if (sentElements >= 0) {
                Object stored = original.get(ELEMENTS);
                int held = stored instanceof List ? ((List<?>) stored).size() : 0;
                if (held != sentElements) {
                    logger.warn("re-shaped resend for key '" + submissionKey + "': " + sentElements
                            + " element(s) sent, " + held + " held — refused");
                    throw new ReshapedResendException("submission key '" + submissionKey + "' names a composite of " + held
                            + " element(s); this resend carries " + sentElements
                            + " — a re-shaped resend is refused, never answered with the first response");
                }
            }
            logger.info("duplicate submission for key '" + submissionKey
                    + "' — replaying the original response");
            replayReceipt(original);
            return original;
        }
    }

    /** A keyed resend whose shape differs from the submission the store holds under that key (answered 409 Conflict). */
    public static class ReshapedResendException extends RuntimeException {
        public ReshapedResendException(String message) {
            super(message);
        }
    }

    private static boolean isSubmissionKeyConflict(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.sql.SQLException) {
                java.sql.SQLException sql = (java.sql.SQLException) t;
                if ("23505".equals(sql.getSQLState())
                        && String.valueOf(sql.getMessage()).contains("record_index_submission_key")) {
                    return true;
                }
            }
        }
        return false;
    }

    public Object[] convertToArray(Map<String, Object> entry, String[] props) {
        Object[] array = new Object[props.length];
        for (int i = 0; i < props.length; i++) {
            String prop = props[i];
            array[i] = entry.getOrDefault(prop, null);
        }

        return array;
    }

    private void debugDisplay(String msg, Object object) {
        try {
            System.out.println(msg + om.writeValueAsString(object));
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public List<Object> processIncomingCsv(CSVParser csv, String acceptHeader) {
        Collection<CSVRecord> collection=csv.getRecords();
        Map<String, Function<Object[],?>> enactors = templateDispatcher.getEnactorConverter();
        Map<String, Function<Object[],Object>> enactors2= enactors.entrySet().stream().filter(e->e.getValue()!=null).collect(Collectors.toMap(Map.Entry::getKey, e -> (Function<Object[],Object>) e.getValue()));

        Map<String, Function<List<Object[]>,?>> compositeEnactors= templateDispatcher.getCompositeEnactorConverter();
        Map<String, Function<Object,String>> csvConverter4Outputs= templateDispatcher.getCsvConverter4Outputs();
        Map<String, Function<Object,String>> csvConverter4OutputsComposite= templateDispatcher.getCsvConverter4OutputsComposite();

        Map<String, Function<List<Object[]>,Object>> compositeEnactors2= compositeEnactors.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> records -> SubmissionReceipts.ofOneRecord(() -> e.getValue().apply(records))));
        return switch (acceptHeader) {
            case MEDIA_TEXT_CSV ->
                    enactCsvRecords.process(collection, enactors2, compositeEnactors2, csvConverter4Outputs, csvConverter4OutputsComposite);
            case APPLICATION_VND_KCL_PROV_TEMPLATE_JSON ->
                    enactCsvRecords.process(collection, enactors2, compositeEnactors2);
            default -> throw new IllegalStateException("Unsupported accept header " + acceptHeader);
        };
    }

    @NotNull
    public StreamingOutput streamOutRecordsToCSV(List<Object> newRecords) {
        return out -> newRecords.forEach(record -> {
            try {
                out.write(((String)record).getBytes(StandardCharsets.UTF_8));
                out.write('\n');
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
    }


    public void generateViz(TemplatesVizConfig config, String principal, String iconsFolderForGraphviz, OutputStream out, ProgressListener listener) {

        Map<String,Map<String,String>> baseTypes = computeBaseTypes();

        //logger.info("baseTypes " + baseTypes);
        templateQuery.generateViz(config.id, config.template, config.property, config.style, config.parameters, baseTypes, iconsFolderForGraphviz, semanticType, principal, out, listener);
    }

    /**
     * Renders the slice between the config's upstream anchor ({@code id}/{@code template}/
     * {@code property}, an input variable) and its downstream anchor
     * ({@code downstreamId}/{@code downstreamTemplate}/{@code downstreamProperty}, an
     * output variable).
     *
     * @see TemplateQuery#generateSlice
     */
    public void generateSlice(TemplatesSliceConfig config, String principal, String iconsFolderForGraphviz, OutputStream out, ProgressListener listener) {

        Map<String,Map<String,String>> baseTypes = computeBaseTypes();

        templateQuery.generateSlice(config.id, config.template, config.property,
                                    config.downstreamId, config.downstreamTemplate, config.downstreamProperty,
                                    config.style, config.parameters, baseTypes, iconsFolderForGraphviz,
                                    semanticType, principal, out, listener);
    }

    /** Template → variable → preferred base type, as the dot renderer colours nodes by. */
    private Map<String,Map<String,String>> computeBaseTypes() {

        typeAssignment.entrySet().removeIf(entry -> entry.getValue() ==null || entry.getValue().isEmpty());

        //logger.info("typeAssignment " + typeAssignment);

        return typeAssignment
                .keySet()
                .stream()
                .collect(Collectors
                        .toMap(tpl -> tpl,
                                tpl ->
                                        typeAssignment
                                                .get(tpl)
                                                .keySet()
                                                .stream()
                                                .collect(Collectors
                                                        .toMap(var->var,
                                                                var -> preferredType(typeAssignment
                                                                        .get(tpl)
                                                                        .get(var))))));
    }


    private int colorValue(String s) {
        if (s==null) return 0;
        switch (s) {
            case "http://www.w3.org/ns/prov#Entity":
                return 1;
            case "http://www.w3.org/ns/prov#Activity":
                return 2;
            case "http://www.w3.org/ns/prov#Agent":
                return 3;
            default:
                return 0;
        }
    }

    private String preferredType(Set<String> value) {
        if (value==null) return "none";
        return value.stream().max(Comparator.comparingInt(this::colorValue)).orElse("none");
    }


    public List<TemplateQuery.RecordEntry2> generateLiveNode(String relation, Integer id, String principal) {
        List<TemplateQuery.RecordEntry2> records=templateQuery.queryTemplatesRecordsById(relation, id, 30, principal);
        //System.out.println("records " + records);
        return records;
    }

    public Object submitPostProcessing(int id, String templateFullyQualifiedName) {
        logger.debug("postProcessing " + id + " " + templateFullyQualifiedName);

        String principal=principalManager.getPrincipal();
        // a unique value registered again is the record of its first registration (T73): one row of record_index for each
        // principal, its relations written once, and its hash that of the one record
        boolean registeredAgain = templateQuery.registeredAgain(shortNames.get(templateFullyQualifiedName), id, principal);
        List<Object[]> records = templateQuery.query(templateFullyQualifiedName, id, false, principal);
        if (records.size() > 1 && !templateQuery.isComposite(templateFullyQualifiedName)) {
            // a record that is not a composite, read once for each row of record_index that lets this principal read it
            records = records.subList(0, 1);
        }

        logger.debug("PROV_API " + provAPI);
        logger.debug("records " + records.size() + " " + records.stream().map(Arrays::toString).collect(Collectors.joining(",")));
        if (!records.isEmpty()) {
            Map<String, String> hash;
            if (records.size()>1) {
                hash = templateQuery.computeHash(templateFullyQualifiedName, id, records);
            } else {
                Object[] record = records.get(0);
                hash = templateQuery.computeHash(templateFullyQualifiedName, id, record);
                if (!registeredAgain) {
                    templateQuery.getRelationMapping().mapGraphToRelations(templateFullyQualifiedName,id,record);
                }
            }
            String location = location(templateFullyQualifiedName, id);
            String signature = (receiptSigner == null) ? null
                    : receiptSigner.sign(location, UNKNOWN_PRINCIPAL.equals(principal) ? null : principal, hash.get(TemplateQuery.SHA_3_512), Instant.now());
            templateQuery.updateHash(shortNames.get(templateFullyQualifiedName), id, hash, signature, principal);
            logger.debug("update hash for " + id + " " + templateFullyQualifiedName + ": " + hash);
            SubmissionReceipts.add(new SubmissionReceipts.Receipt(templateQuery.makeHashRecord(hash), signature, location));
        }
        return null;
    }

    private static String location(String templateFullyQualifiedName, int id) {
        return provAPI + "/template/" + templateFullyQualifiedName + "/" + id;
    }

    /** A repeated submission gets the receipt that the store kept for the first one, if it is the same user's. */
    private void replayReceipt(Map<String, Object> original) {
        if (!(original.get(IS_A) instanceof String template) || !(original.get("ID") instanceof Integer id)) return;
        String principal = principalManager.getPrincipal();
        Map<String, String> hash = templateQuery.retrieveHash(template, id, principal);
        if (hash.isEmpty()) return;
        String signature = (receiptSigner == null) ? null : templateQuery.retrieveSignature(template, id, principal);
        SubmissionReceipts.add(new SubmissionReceipts.Receipt(templateQuery.makeHashRecord(hash), signature, location(template, id)));
    }

    /** Tomcat refuses a response whose headers take more than 8 KB in all, by default. */
    static final int MAX_RECEIPT_HEADERS = 6 * 1024;

    /**
     * Adds the receipts of a submission to its response: the location of its (last) record, and, if the client asked for
     * them, the hash and the signature of each record, in the order of the records. When they are too many for headers,
     * none is given but their number: the client gets them at {@code /hash} and {@code /signature}.
     */
    static Response.ResponseBuilder addReceipts(Response.ResponseBuilder response, List<SubmissionReceipts.Receipt> receipts,
                                                String acceptHash, String acceptSignature) {
        if (receipts.isEmpty()) return response;
        response.location(URI.create(receipts.get(receipts.size() - 1).location()));
        List<String> hashes = (acceptHash == null) ? List.of()
                : receipts.stream().map(r -> encoder.encodeToString(r.hash().getBytes(StandardCharsets.UTF_8))).toList();
        List<String> signatures = !acceptsSignature(acceptSignature) ? List.of()
                : receipts.stream().map(SubmissionReceipts.Receipt::signature).filter(Objects::nonNull).toList();
        int size = hashes.stream().mapToInt(h -> h.length() + HTTP_HEADER_CONTENT_PROV_HASH.length() + 4).sum()
                + signatures.stream().mapToInt(s -> s.length() + HTTP_HEADER_CONTENT_PROV_SIGNATURE.length() + 4).sum();
        if (size > MAX_RECEIPT_HEADERS) return response.header(HTTP_HEADER_PROV_RECEIPTS_OMITTED, receipts.size());
        hashes.forEach(h -> response.header(HTTP_HEADER_CONTENT_PROV_HASH, h));
        // all of them or none, so that the n-th signature is always that of the n-th record
        if (signatures.size() == receipts.size()) signatures.forEach(s -> response.header(HTTP_HEADER_CONTENT_PROV_SIGNATURE, s));
        return response;
    }

    private static boolean acceptsSignature(String accept) {
        return accept != null && Arrays.stream(accept.split(",")).map(String::trim)
                .anyMatch(a -> a.equals("*") || a.equalsIgnoreCase(ReceiptSigner.ALGORITHM));
    }

    private static final Base64.Encoder encoder = Base64.getEncoder();

    final ProvFactory pFactoryS = org.openprovenance.prov.scala.immutable.ProvFactory.pf();
    final XFactory factory = new XFactory();
    final Explainer explainer=factory.makeExplainer();
    final org.openprovenance.prov.scala.iface.Narrator narrator=factory.makeNarrator();

    public Map<String, String> generateExplanation(String templateFullyQualifiedName, Integer id, String headerAcceptExplanation, Document doc, int format_option) {

        String template=shortNames.get(templateFullyQualifiedName).replace("_","-");

        org.openprovenance.prov.scala.immutable.Document sdoc = (org.openprovenance.prov.scala.immutable.Document) new BeanTraversal(pFactoryS, pFactoryS).doAction(doc);

        XplainerConfig config = (Objects.equals(nlgXplanStrategy, "template-based"))? makeXplainerConfig(template,format_option): makeXplainerConfig(format_option);

        logger.info("generateExplanation " + id + " " + template + " " + config + " " +  headerAcceptExplanation + " " + nlgXplanStrategy);

        scala.collection.immutable.Map<String, scala.collection.immutable.List<String>> result = narrator.getTextOnly(explainer.explain(sdoc, config));

        // convert result to java map
        Map<String, String> javaResult = new HashMap<>();
        for (Map.Entry<String, scala.collection.immutable.List<String>> entry : scala.jdk.CollectionConverters.MapHasAsJava(result).asJava().entrySet()) {
            javaResult.put(entry.getKey(), entry.getValue().mkString("\n"));
        }

        //result.put("default", "No explanation available for " + template + " " + id);
        return javaResult;
    }

    /** @param format_option 0 for plain text, 1 for HTML, with the markup of the plans */
    public @NonNull XplainerConfig makeXplainerConfig(int format_option) {
        return new XplainerConfig(format_option);
    }

    /** The configuration for the plan that has the name of a template (strategy {@code template-based}). */
    public @NonNull XplainerConfig makeXplainerConfig(String template,  int format_option) {
        return new XplainerConfig(format_option);
    }
}
