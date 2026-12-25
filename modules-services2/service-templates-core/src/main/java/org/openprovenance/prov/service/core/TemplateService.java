package org.openprovenance.prov.service.core;


import tools.jackson.databind.json.JsonMapper;
import org.openprovenance.prov.configuration.Fatal;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.model.interop.PrincipalManager;
import org.openprovenance.prov.service.core.dispatch.EnactorException;
import org.openprovenance.prov.service.core.readers.*;
import org.openprovenance.prov.service.security.pac.RoleAuthorizationGenerator;
import org.openprovenance.prov.service.security.pac.SecurityConfiguration;
import org.openprovenance.prov.service.security.pac.Utils;
import org.openprovenance.prov.template.log2prov.FileBuilder;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.vanilla.ProvUtilities;
import org.pac4j.core.profile.UserProfile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.security.Principal;
import java.sql.Connection;
import java.time.Instant;
import java.util.stream.Collectors;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.openprovenance.prov.service.core.progress.LoggingProgressListener;
import org.openprovenance.prov.service.core.progress.ProgressListener;
import org.openprovenance.prov.service.core.progress.sse.SseProgressListener;
import jakarta.ws.rs.sse.Sse;
import jakarta.ws.rs.sse.SseEventSink;

import org.openprovenance.prov.service.core.activity.ActivityLogger;
import org.openprovenance.prov.service.core.activity.ActivityQuery;
import org.openprovenance.prov.service.core.activity.JdbcActivitySink;

import static org.openprovenance.prov.model.interop.InteropMediaType.*;
import static org.openprovenance.prov.service.core.Storage.getStringFromClasspath;
import static org.openprovenance.prov.service.core.TemplateLogic.*;
import static org.openprovenance.prov.service.core.ServiceUtils.getSystemOrEnvironmentVariableOrDefault;



@Path("")
public class TemplateService {
    static Logger logger = LogManager.getLogger(TemplateService.class);
    public static final String APPLICATION_VND_KCL_PROV_TEMPLATE_JSON = "application/vnd.kcl.prov-template+json";
    public static final String TPL_HOST = "TPL_HOST";
    public static final String PROV_API = "PROV_API";
    public static final String provAPI =getSystemOrEnvironmentVariableOrDefault(PROV_API, "http://localhost:8080/ems/provapi");
    public static final String DB_USER = "TPL_DB_USER";
    public static final String DB_PASS = "TPL_DB_PASS";

    public static final String TPL_SECURITY_CONFIG = "TPL_SECURITY_CONFIG";
    public static final String NO_SECURITY_CONFIG = "no-security-config";
    public static final String tplSecurityConfig=getSystemOrEnvironmentVariableOrDefault(TPL_SECURITY_CONFIG, NO_SECURITY_CONFIG);
    public static final Utils secUtils=new Utils();
    public static final SecurityConfiguration securityConfiguration=(NO_SECURITY_CONFIG.equals(tplSecurityConfig))?null:secUtils.readSecurityConfiguration(tplSecurityConfig);
    public static final String TEMPLATE_CONFIG = "TEMPLATE_CONFIG";
    public static final String NO_TEMPLATE_CONFIG = "no-template-config";
    public static final String templateConfig=getSystemOrEnvironmentVariableOrDefault(TEMPLATE_CONFIG, NO_TEMPLATE_CONFIG);
    public static final List<String> sqlFilesToExecute = List.of("/utils.sql");

    /** Activity kinds counted by this service (see {@link ActivityLogger}): one per message posted to {@code /statements} ... */
    public static final String KIND_STATEMENTS = "ps.statements";
    /** ... one per template record those messages wrote ... */
    public static final String KIND_RECORDS = "ps.records";
    /** ... and one per message whose processing failed. */
    public static final String KIND_STATEMENTS_FAILED = "ps.statements.failed";



    protected final PostService ps;
    protected final ServiceUtils utils;
    protected final CatalogueDispatcherInterface<FileBuilder> catalogueDispatcher;
    protected final ObjectMapper om;
    protected final Storage storage;
    protected final ProvFactory pf;
    protected final Map<String, FileBuilder> documentBuilderDispatcher;
    protected final TemplateLogic templateLogic;
    protected final TemplateQuery queryTemplate;
    protected final Map<String, Linker> compositeLinker;
    protected final Map<String, Function<Object[], Object[]>> recordMaker;
    protected final PrincipalManager principalManager;
    protected final org.openprovenance.prov.model.interop.SubmissionKeyManager submissionKeyManager;
    protected final Map<String, Object> templateConfiguration;
    protected final Querier querier;
    protected final HashMap<String, String> map;
    protected final String postgresUsername=getSystemOrEnvironmentVariableOrDefault(DB_USER, "user");
    protected final String postgresPassword=getSystemOrEnvironmentVariableOrDefault(DB_PASS,"password");
    protected final String provHost =getSystemOrEnvironmentVariableOrDefault(TPL_HOST, "http://localhost:8080/ems");
    private final String iconsFolderForGraphviz;
    /** Counts this service's activity; {@link ActivityLogger#NOOP} without a store. */
    protected final ActivityLogger activity;
    /** Reads the activity table for the dashboard; null without a store. */
    protected final ActivityQuery activityQuery;

    /**
     * Lazily-built JSON-record list backing {@link #getBackwardDispatch}.
     * The catalogue is immutable post-service-startup, so the rows derived
     * from the underlying {@link TemplateQuery#getBackwardDispatchRows()}
     * cache never change without a JVM restart.  We additionally cache the
     * mapped record list (and the ETag below) so neither the row→record
     * mapping nor the content-hash is recomputed on every request.
     */
    private volatile List<BackwardDispatchRow> cachedDispatchPayload;

    /**
     * Content-hash ETag for {@link #cachedDispatchPayload} — computed once
     * alongside the payload and reused for every {@code GET} on
     * {@code /catalogue/backward-dispatch}.  Stable across requests within a
     * JVM; differs whenever a service restart brings up a different catalogue.
     */
    private volatile String cachedDispatchEtag;


    public static class Linker {
        public String table;
        public String linked;

        @Override
        public String toString() {
            return "Linker{" +
                    "table='" + table + '\'' +
                    ", linked='" + linked + '\'' +
                    '}';
        }

        public Linker() {}

        public Linker(String table, String linked) {
            this.table = table;
            this.linked = linked;
        }
    }


    /** The file of the private key that signs receipts (see {@link ReceiptSigner}), if {@code receipt.key} is not configured. */
    public static final String RECEIPT_KEY = "RECEIPT_KEY";
    /** The files of its retired public keys, if {@code receipt.retired.keys} is not configured. */
    public static final String RECEIPT_RETIRED_KEYS = "RECEIPT_RETIRED_KEYS";
    /** The principal of a request without a login. */
    static final String UNKNOWN_PRINCIPAL = "nil";
    /** Signs the receipts of the records submitted; null if the service is not configured to. */
    protected final ReceiptSigner receiptSigner;

    public TemplateService(PostService ps) {
        this.pf = new org.openprovenance.prov.vanilla.ProvFactory();
        this.ps = ps;
        this.utils = ps.getServiceUtils();
        /* Jackson 3: immutable mapper, configured on its builder (Jackson 2 defaults, D2); java.time
         * support is built into databind 3 (was JavaTimeModule). NON_NULL inclusion was set on this
         * (shared) mapper by the TemplateLogic constructor; it is now set here. */
        this.om=JsonMapper.builderWithJackson2Defaults()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
                .build();

        this.storage=new Storage();
        this.principalManager =new PrincipalManager();
        this.submissionKeyManager =new org.openprovenance.prov.model.interop.SubmissionKeyManager();

        // configuration

        ps.addToConfiguration("security.config", securityConfiguration);
        this.templateConfiguration=(NO_TEMPLATE_CONFIG.equals(templateConfig))?new HashMap<>():readTemplateConfiguration(templateConfig);
        String fullClassName=templateConfiguration.get("catalogue.package")+".CatalogueDispatcher";
        String sqlInitializer= (String) templateConfiguration.get("sql.initializer");
        String jdbcURL= (String) templateConfiguration.get("jdbc.url");
        String nlgXplanLibary= (String) templateConfiguration.get("nlg.xplan.library");
        String nlgXplanStrategy= (String) templateConfiguration.get("nlg.xplan.strategy");
        List<String> nlgPlanSelection= (List<String>) templateConfiguration.get("nlg.xplan.selection");
        this.iconsFolderForGraphviz=(String) templateConfiguration.get("icons.folder.for.graphviz");


        Connection conn=storageSetup(jdbcURL);
        // Requests on connections of their own when configured (jdbc.pool.size, or JDBC_POOL_SIZE): reads side by side,
        // and each submission ONE transaction — its insert, record index, hash and relations committed together. Without
        // a pool every request shares the connection above, as before.
        int poolSize = poolSize(templateConfiguration.get("jdbc.pool.size"));
        PooledConnections pool = poolSize > 0 ? new PooledConnections(() -> storageSetup(jdbcURL), poolSize) : null;
        logger.info("connection pool: " + (pool == null ? "none (requests share one connection)" : poolSize + " connection(s)"));
        this.querier = new Querier(storage, conn, pool, () -> storageSetup(jdbcURL));   // reopened when it breaks (T-531)
        Function<String, ResultSet> queryExecutor = statement -> {
            try {
                return storage.executeQuery(querier.currentConnection(), statement);   // a submission's own connection
            } catch (SQLException e) {
                e.printStackTrace();
                throw new RuntimeException(e);
            }
        };

        this.map= createMapForVariableSubstitution();


        // dynamically load class org.openprovenance.bk.physical.CatalogueDispatcher with map and pf as arguments;
        BiFunction<Object, ProvFactory, CatalogueDispatcherInterface> factory=dynamicallyLoadClass(fullClassName, CatalogueDispatcherInterface.class);

        this.catalogueDispatcher = getCatalogueDispatcher(factory, this.map, queryExecutor);


        try {
            this.compositeLinker= om.readValue(this.catalogueDispatcher.getLinkers(), om.getTypeFactory().constructMapType(HashMap.class, String.class, Linker.class));


        } catch (JacksonException e) {
            logger.error("Failed to read linker table from catalogue", this.catalogueDispatcher.getLinkers());
            throw new RuntimeException("Failed to read linker table from catalogue", e);
        }

        storageInitialize(conn, sqlInitializer);
        this.receiptSigner = receiptSigner(conn);

        this.activity = newActivityLogger(jdbcURL);
        ActivityLogger.setShared(this.activity);
        this.activityQuery = (conn == null) ? null : new ActivityQuery(querier::serviceConnection);
        this.activity.register(KIND_STATEMENTS, "messages posted to /statements (one per request)");
        this.activity.register(KIND_RECORDS, "template records written by the messages posted to /statements");
        this.activity.register(KIND_STATEMENTS_FAILED, "messages posted to /statements whose processing failed");

        this.documentBuilderDispatcher=catalogueDispatcher.getDocumentBuilderDispatcher();
        this.recordMaker=catalogueDispatcher.getRecordMaker();
        this.queryTemplate=new TemplateQuery(querier, this.catalogueDispatcher, principalManager, compositeLinker, om);
        if (securityConfiguration != null) {
            this.queryTemplate.setReaders(securityConfiguration.getReaders());
        }
        // T57: logged at start; without its lexicon, each explanation would fail, but the service does everything else
        Lexicon.problem();
        this.templateLogic=new TemplateLogicWithConfig(pf,queryTemplate, this.queryTemplate.getShortNames(), this.catalogueDispatcher, principalManager, utils, om, nlgXplanLibary, nlgPlanSelection, nlgXplanStrategy);
        this.templateLogic.setReceiptSigner(receiptSigner);


    }

    /** The signer of the receipts, null without a key. A key that cannot be used is fatal: a service that was asked to
     *  sign must not store records without a receipt. */
    private ReceiptSigner receiptSigner(Connection conn) {
        String key = configured("receipt.key", RECEIPT_KEY);
        try {
            ReceiptSigner signer = ReceiptSigner.make(provAPI, key, configured("receipt.retired.keys", RECEIPT_RETIRED_KEYS));
            if (signer != null && conn != null) storage.executeStatements(conn, TemplateQuery.ADD_SIGNATURE_COLUMN);
            logger.info("signed receipts: " + (signer == null ? "none (no receipt.key)" : signer.keySet()));
            return signer;
        } catch (SQLException | RuntimeException e) {
            Fatal.exit(FATAL_SERVICE, "the receipts cannot be signed with the key " + key, e, 1);
            return null;
        }
    }

    /** A value of the template configuration, else of the environment, else null. */
    private String configured(String name, String variable) {
        Object value = templateConfiguration.get(name);
        return value != null ? value.toString() : getSystemOrEnvironmentVariableOrDefault(variable, null);
    }

    static class TemplateLogicWithConfig extends TemplateLogic {
        private final String nlgXplanLibrary;
        private final List<String> nlgXplanSelection;
        private final String nlgXplanStrategy;


        public TemplateLogicWithConfig(ProvFactory pf, TemplateQuery queryTemplate, Map<String, String> shortNames, CatalogueDispatcherInterface<FileBuilder> catalogueDispatcher, PrincipalManager principalManager, ServiceUtils utils, ObjectMapper om, String nlgXplanLibrary, List<String> nlgXplanSelection, String nlgXplanStrategy) {
            super(pf, queryTemplate, shortNames, catalogueDispatcher, principalManager, utils, om, nlgXplanStrategy);
            this.nlgXplanLibrary = nlgXplanLibrary;
            this.nlgXplanSelection = nlgXplanSelection;
            this.nlgXplanStrategy = nlgXplanStrategy;
        }

        @Override
        public @NonNull XplainerConfig makeXplainerConfig(int format_option) {
            return new XplainerConfig(nlgXplanLibrary, nlgXplanSelection, nlgXplanStrategy, format_option);
        }

        @Override
        public @NonNull XplainerConfig makeXplainerConfig(String template, int format_option) {
            return new XplainerConfig(nlgXplanLibrary,
                    Objects.equals(nlgXplanStrategy, "template-based") ? List.of(template) : nlgXplanSelection,
                    nlgXplanStrategy, format_option);
        }
    }

    /** The database's init SQL (sql.initializer, then the files of getSqlFilesToExecute()); a script that cannot be
     *  loaded or run is fatal: the process reports it in one FATAL line and ends, rather than serve a database it could
     *  not set up (T-548). Without a database (no connection) nothing is run, as before. */
    public void storageInitialize(Connection conn, String sqlInitializer) {
        if (conn !=null) {
            String current = sqlInitializer;
            try {
                if (sqlInitializer == null) throw new IllegalStateException("no sql.initializer in the template configuration");
                boolean anyResult=storage.initializeDB(conn, sqlInitializer);
                logger.debug("DB initialized. Any results? " + anyResult);

                for (String file: getSqlFilesToExecute()) {
                    current = file;
                    executeStatementsFromFile(conn,file);
                }

            } catch (SQLException | RuntimeException e) {
                Fatal.exit(FATAL_SERVICE, "the init SQL " + current + " could not be loaded or run", e, 1);
            }
        }
    }

    /** The service's name in its FATAL line: PROV_SERVICE_NAME, else "store". */
    static final String FATAL_SERVICE = getSystemOrEnvironmentVariableOrDefault("PROV_SERVICE_NAME", "store");

    public @NonNull List<String> getSqlFilesToExecute() {
        return sqlFilesToExecute;
    }

    /** The pool's size: the configuration's value, else the environment's JDBC_POOL_SIZE, else 0 (none). */
    static int poolSize(Object configured) {
        String value = configured == null ? getSystemOrEnvironmentVariableOrDefault("JDBC_POOL_SIZE", "0")
                : configured.toString();
        try {
            return Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            logger.warn("jdbc.pool.size is not a number: " + value + " — no pool");
            return 0;
        }
    }

    public Connection storageSetup(String jdbcURL) {
        return storage.setup(jdbcURL, postgresUsername, postgresPassword);
    }

    /**
     * The activity logger of this service: counts flushed to the {@code activity_log}
     * table of the store at {@code jdbcURL} over a connection of their own, configured by
     * {@link ActivityLogger#TPL_ACTIVITY_FLUSH_SECONDS} and friends. A subclass may
     * override it (another store, a no-op logger in tests).
     */
    protected ActivityLogger newActivityLogger(String jdbcURL) {
        if (jdbcURL == null) return ActivityLogger.NOOP;
        return ActivityLogger.fromEnvironment(new JdbcActivitySink(() -> storageSetup(jdbcURL), jdbcURL));
    }

    /** The activity logger of this service, for subclasses counting kinds of their own. */
    public ActivityLogger getActivityLogger() {
        return activity;
    }

    public HashMap<String, String> createMapForVariableSubstitution() {
        return new HashMap<>() {{
            put("PROV_HOST", provHost);
            put("PROV_API", provAPI);
        }};
    }

    public CatalogueDispatcherInterface<FileBuilder> getCatalogueDispatcher(BiFunction<Object, ProvFactory, CatalogueDispatcherInterface> factory, HashMap<String, String> map, Function<String, ResultSet> queryExecutor) {
        CatalogueDispatcherInterface<FileBuilder> catalogueDispatcher= factory.apply(map,pf);
        catalogueDispatcher.initEnactorConverter(queryExecutor,this::submitPostProcessing, principalManager::getPrincipal);
        catalogueDispatcher.initCompositeEnactorConverter(queryExecutor,this::submitPostProcessing, principalManager::getPrincipal);
        return catalogueDispatcher;
    }


    public Object submitPostProcessing(Integer i, String templateFullyQualifiedName) {
        logger.debug("submitPostProcessing called with i=" + i + " templateFullyQualifiedName=" + templateFullyQualifiedName);
        if (i==null) i=-69;
        return templateLogic.submitPostProcessing(i,templateFullyQualifiedName);
    };

    public void executeStatementsFromFile(Connection conn, String filename) {
        boolean anyResult;
        String statements=getStringFromClasspath(this.getClass(), filename);
        if (statements == null) throw new IllegalStateException("no resource " + filename + " on the classpath");
        try {
            anyResult=storage.executeStatements(conn,statements);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        logger.debug("DB processing file " + filename + ". Any results? " + anyResult);
    }


    @POST
    @Path("/statements")
    @Tag(name = "template")
    @Consumes({MEDIA_TEXT_CSV, APPLICATION_VND_KCL_PROV_TEMPLATE_JSON})
    @Produces({MEDIA_TEXT_CSV, APPLICATION_VND_KCL_PROV_TEMPLATE_JSON})
    public Response submitStatements(@Context HttpServletRequest request,
                                      @Context HttpHeaders headers,
                                      @Context UriInfo uriInfo,
                                     // @Parameter(name = "id", description = "session id", required = true) @PathParam("id") String sessionUUID,
                                      JsonOrCsv documentOrCsv) {
        if (documentOrCsv==null) {
            return utils.composeResponseInternalServerError("null document", new NullPointerException());
        }

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);
        // set thread specific variable
        principalManager.setPrincipal(principalAsPreferredUsername);

        String headerAcceptProvHash=headers.getHeaderString(HTTP_HEADER_ACCEPT_PROV_HASH);
        String headerAcceptProvSignature=headers.getHeaderString(HTTP_HEADER_ACCEPT_PROV_SIGNATURE);

        logger.debug("post statements id: principal " + principal);

        String acceptHeader = request.getHeader(HttpHeaders.ACCEPT).toLowerCase();
        logger.debug("post statements id: accept header " + acceptHeader);
        switch (acceptHeader) {
            case MEDIA_TEXT_CSV, APPLICATION_VND_KCL_PROV_TEMPLATE_JSON:
                break;
            default: return utils.composeResponseBadRequest("unknown accept header " + acceptHeader, new UnsupportedOperationException(acceptHeader));
        }

        // Statement-POST idempotency: an Idempotency-Key header scopes exactly one
        // JSON entry (our wire format posts singleton lists); the key rides a
        // thread-local into the generated record_index insert composition. Keyless
        // requests take the pre-existing path untouched.
        String submissionKey = headers.getHeaderString(TemplateLogic.HTTP_HEADER_IDEMPOTENCY_KEY);
        if (submissionKey != null && submissionKey.isBlank()) submissionKey = null;
        if (submissionKey != null) {
            if (documentOrCsv.csv != null) {
                return utils.composeResponseBadRequest(
                        "Idempotency-Key is not supported for CSV submissions",
                        new UnsupportedOperationException(TemplateLogic.HTTP_HEADER_IDEMPOTENCY_KEY));
            }
            if (!acceptHeader.equals(APPLICATION_VND_KCL_PROV_TEMPLATE_JSON)) {
                return utils.composeResponseBadRequest(
                        "Idempotency-Key requires Accept " + APPLICATION_VND_KCL_PROV_TEMPLATE_JSON,
                        new UnsupportedOperationException(acceptHeader));
            }
            if (documentOrCsv.json != null && documentOrCsv.json.size() != 1) {
                return utils.composeResponseBadRequest(
                        "Idempotency-Key names one submission but the request carries "
                                + documentOrCsv.json.size() + " entries",
                        new UnsupportedOperationException(TemplateLogic.HTTP_HEADER_IDEMPOTENCY_KEY));
            }
            submissionKeyManager.setSubmissionKey(submissionKey);
        }

        List<Object> result;
        List<SubmissionReceipts.Receipt> receipts;
        SubmissionReceipts.begin();
        try {
            if (documentOrCsv.csv!=null) {
                result=templateLogic.processIncomingCsv(documentOrCsv.csv,acceptHeader);
            } else if (documentOrCsv.json!=null) {
                // not accepting yet csv return
                result=templateLogic.processIncomingJson(documentOrCsv.json,acceptHeader);
            } else {
                return utils.composeResponseInternalServerError("unknown input document", new UnsupportedOperationException());
            }
        } catch (TemplateLogic.ReshapedResendException e) {
            activity.count(KIND_STATEMENTS_FAILED);
            return utils.composeResponseError(Response.Status.CONFLICT, e.getMessage(), e);
        } catch (TemplateLogic.UnknownTemplateException | EnactorException e) {
            activity.count(KIND_STATEMENTS_FAILED);
            return utils.composeResponseBadRequest(e.getMessage(), e);
        } catch (RuntimeException e) {
            activity.count(KIND_STATEMENTS_FAILED);
            throw e;
        } finally {
            submissionKeyManager.clearSubmissionKey();
            receipts = SubmissionReceipts.end();
        }
        activity.count(KIND_STATEMENTS);
        activity.count(KIND_RECORDS, result.size());
        switch (acceptHeader) {
            case MEDIA_TEXT_CSV:
                return addReceipts(ServiceUtils
                        .composeResponseOK(templateLogic.streamOutRecordsToCSV(result))
                        .type(MEDIA_TEXT_CSV), receipts, headerAcceptProvHash, headerAcceptProvSignature)
                        .build();
            case APPLICATION_VND_KCL_PROV_TEMPLATE_JSON:
                StreamingOutput promise= out -> om.writeValue(out,result);
                return addReceipts(ServiceUtils
                        .composeResponseOK(promise)
                        .type(APPLICATION_VND_KCL_PROV_TEMPLATE_JSON), receipts, headerAcceptProvHash, headerAcceptProvSignature)
                        .build();
        }
        return utils.composeResponseBadRequest("unknown accept header " + request.getHeader(HttpHeaders.ACCEPT), new UnsupportedOperationException(request.getHeader(HttpHeaders.ACCEPT)));
    }

    @GET
    @Path("/template/{template}/{id}.{extension}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSONLD, MEDIA_TEXT_PROVENANCE_NOTATION, MEDIA_IMAGE_SVG_XML, MEDIA_TEXT_CSV  })
    public Response getTemplateInstanceWithId(@Context HttpServletResponse response,
                                                 @Context HttpServletRequest request,
                                                 @Context HttpHeaders headers,
                                                 @Context UriInfo uriInfo,

                                                 @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String template,
                                                 @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id,
                                                 @Parameter(name = "extension", description = "extension", required = true) @PathParam("extension") String extension) {

        logger.info("getTemplateInstanceWithId " + template + " " + id + " " + extension);

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        List<Object[]> records = queryTemplate.query(template, id, false, principalAsPreferredUsername);
        debugDisplay("records.size ", records.size());

        if (extension.equals("csv")) {
            List<Object> ll=new LinkedList<>();
            for (Object[] record: records) {
                String csv= RecordCsv.line(catalogueDispatcher.getCsvConverter(), record); // the line that the hash covers
                ll.add(csv);
                ll.add("\n");
            }
            return ServiceUtils.composeResponseOK(templateLogic.streamOutRecordsToCSV(ll)).type(MEDIA_TEXT_CSV).build();
        }
        Document result=queryTemplate.constructDocument(documentBuilderDispatcher,records);

        switch (extension) {
            case "jsonld":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_APPLICATION_JSONLD).build();
            case "provn":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_TEXT_PROVENANCE_NOTATION).build();
            case "svg":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_IMAGE_SVG_XML).build();

        }
        return utils.composeResponseBadRequest("unknown extension " + extension, new UnsupportedOperationException(extension));
    }


    /**
     * Returns the catalogue's {@code backward_dispatch} table as a flat JSON array,
     * mirroring the four-column SQL table populated at service startup by
     * {@link TemplateQuery#generateClearAndPopulateBackwardDispatch}.  Each entry has
     * shape {@code {"source_template": "...", "source_property": "...",
     * "target_template": "...", "target_property": "..."}}.
     *
     * <p>Intended for off-machine consumers that need the producer/consumer edge set
     * without a database connection — typically build-time tools and IT assertion
     * libraries that validate or index step-spec {@code stream_3_entity_prerequisites}
     * declarations against the live catalogue.  See the chronicle-side
     * {@code STREAM3-CONSTRAINTS.md} for the consumer pattern.
     *
     * <p>The response is cacheable: the payload is invariant for the JVM lifetime
     * of the service, so we emit an {@code ETag} (content-hash) and a
     * {@code Cache-Control: max-age=3600, public} header.  Clients sending
     * {@code If-None-Match} with the matching ETag receive {@code 304 Not Modified}.
     *
     * @return {@code 200 OK} with the flat JSON array, or {@code 304 Not Modified}
     *         when the client's {@code If-None-Match} matches the current ETag.
     */
    @GET
    @Path("/catalogue/backward-dispatch")
    @Tag(name = "catalogue")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getBackwardDispatch(@Context HttpHeaders headers) {

        logger.info("getBackwardDispatch");

        // Lazy double-checked initialisation.  TemplateQuery already caches the raw
        // rows; here we additionally cache the JSON-record shape and the ETag so
        // neither is recomputed on every request.  The catalogue is immutable
        // post-startup, so cache eviction is not required.
        if (cachedDispatchPayload == null) {
            synchronized (this) {
                if (cachedDispatchPayload == null) {
                    List<String[]> rows = queryTemplate.getBackwardDispatchRows();
                    List<BackwardDispatchRow> payload = new ArrayList<>(rows.size());
                    StringBuilder fingerprint = new StringBuilder(rows.size() * 64);
                    for (String[] r : rows) {
                        payload.add(new BackwardDispatchRow(r[0], r[1], r[2], r[3]));
                        fingerprint.append(r[0]).append('|').append(r[1]).append('|')
                                   .append(r[2]).append('|').append(r[3]).append('\n');
                    }
                    // Bare hex — JAX-RS wraps the value in quotes per RFC 7232 when it
                    // serialises the ETag header.  Embedding our own quotes here would
                    // double-wrap and break If-None-Match negotiation with conforming clients.
                    this.cachedDispatchEtag = DigestUtils.sha1Hex(fingerprint.toString());
                    this.cachedDispatchPayload = List.copyOf(payload);
                }
            }
        }

        CacheControl cc = new CacheControl();
        cc.setMaxAge(3600);    // catalogue is stable per service deploy
        cc.setPrivate(false);  // intermediate caches may store

        // Honour If-None-Match — clients with the current ETag get 304 with no body.
        // The incoming header value is the quoted RFC 7232 form; strip the surrounding
        // quotes before comparing against our bare-hex stored value.
        String ifNoneMatch = headers.getHeaderString(HttpHeaders.IF_NONE_MATCH);
        String inmBare = (ifNoneMatch == null) ? null
                : ifNoneMatch.replaceFirst("^W/", "").replaceAll("^\"|\"$", "");
        if (cachedDispatchEtag.equals(inmBare)) {
            return Response.notModified()
                    .tag(cachedDispatchEtag)
                    .cacheControl(cc)
                    .build();
        }

        // The chronicle stack does not register a default JAX-RS provider for arbitrary
        // POJOs — a downstream filter expects entities to be Jackson JsonNodes and casts
        // unconditionally.  Stream the payload through the project's ObjectMapper instead,
        // matching the pattern used elsewhere in this file.
        final List<BackwardDispatchRow> snapshot = cachedDispatchPayload;
        jakarta.ws.rs.core.StreamingOutput promise = out -> om.writeValue(out, snapshot);

        return Response.ok(promise, MediaType.APPLICATION_JSON_TYPE)
                .tag(cachedDispatchEtag)
                .cacheControl(cc)
                .build();
    }

    /**
     * One row of the catalogue {@code backward_dispatch} table, as returned by
     * {@link #getBackwardDispatch}.  Field names use {@code snake_case} to match the
     * SQL column names exactly so clients can deserialise by column name without
     * any per-field configuration.
     *
     * <p>Plain class rather than a {@code record} because the parent pom pins the
     * {@code maven-compiler-plugin} {@code release} to Java 15 and records are
     * Java 16+.  Jackson serialises this to the same shape via the standard
     * Java-bean getters below.</p>
     */
    public static class BackwardDispatchRow {
        public final String source_template;
        public final String source_property;
        public final String target_template;
        public final String target_property;

        public BackwardDispatchRow(String source_template, String source_property,
                                   String target_template, String target_property) {
            this.source_template = source_template;
            this.source_property = source_property;
            this.target_template = target_template;
            this.target_property = target_property;
        }

        public String getSource_template() { return source_template; }
        public String getSource_property() { return source_property; }
        public String getTarget_template() { return target_template; }
        public String getTarget_property() { return target_property; }
    }


    public String getPrincipalAsPreferredUsername(Principal principal) {
        if (principal==null) return UNKNOWN_PRINCIPAL;
        String principalAsPreferredUsername= principal.getName();
        UserProfile profile = RoleAuthorizationGenerator.getProfile(principal.getName());
        if (profile!=null) {
            String tmp= (String) profile.getAttribute("preferred_username");
            if (tmp!=null) principalAsPreferredUsername=tmp;
        }
        return principalAsPreferredUsername;
    }


    @GET
    @Path("/template/{template}/{id}/{variable:\\w+}{extension:(\\.\\w+)?}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSONLD, MEDIA_TEXT_PROVENANCE_NOTATION, MEDIA_IMAGE_SVG_XML})
    public Response getTemplatePropertyInstanceWithId(@Context HttpServletResponse response,
                                                      @Context HttpServletRequest request,
                                                      @Context HttpHeaders headers,
                                                      @Context UriInfo uriInfo,
                                                      @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String template,
                                                      @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id,
                                                      @Parameter(name = "variable", description = "variable", required = true) @PathParam("variable") String variable,
                                                      @Parameter(name = "extension", description = "extension", required = true) @PathParam("extension") String extension) {

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        logger.info("getTemplatePropertyInstanceWithId " + template + " " + id + " " + variable);

        List<Object[]> records = queryTemplate.query(template, id, false, principalAsPreferredUsername);
        //debugDisplay("records.size ", records.size());


        Document result=queryTemplate.constructDocument(documentBuilderDispatcher,records);


        List<Object> selections=new LinkedList<>();
        for (Object[] record: records) {
            int index= Arrays.asList(catalogueDispatcher.getPropertyOrder().get(template)).indexOf(variable);
            Object[] objectRecord=recordMaker.get(template).apply(record);
            selections.add(objectRecord[index]);
        }

        Document newDoc=pf.newDocument();
        newDoc.setNamespace(result.getNamespace());
        for (Object selection: selections) {
            QualifiedName qn=(QualifiedName)selection;
            new ProvUtilities().getEntity(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
            new ProvUtilities().getAgent(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
            new ProvUtilities().getActivity(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
        }

        System.out.println("selections " + selections);


        extension = determineOptionalExtension(headers, extension);


        switch (extension) {
            case "jsonld":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_APPLICATION_JSONLD).build();
            case "provn":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_TEXT_PROVENANCE_NOTATION).build();
            case "svg":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_IMAGE_SVG_XML).build();

        }
        return utils.composeResponseBadRequest("unknown extension " + extension, new UnsupportedOperationException(extension));
    }


    public void debugDisplay(String msg, Object object) {
        try {
            System.out.println(msg + om.writeValueAsString(object));
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }


    @POST
    @Path("/explanation/templates")
    @Consumes({MEDIA_APPLICATION_JSON})
    public Response getExplanation(@Context HttpServletResponse response,
                                   @Context HttpServletRequest request,
                                   @Context HttpHeaders headers,
                                   @Context UriInfo uriInfo,
                                   TableKeyList tableKey) {
        String headerAcceptExplanation=headers.getHeaderString(HTTP_HEADER_ACCEPT_PROV_EXPLANATION);
        if (headerAcceptExplanation==null || headerAcceptExplanation.isEmpty()) {
            headerAcceptExplanation="default";
        }
        return ServiceUtils.composeResponseOK("explanations " + headerAcceptExplanation).type(MediaType.TEXT_PLAIN_TYPE).build();
    }

    @GET
    @Path("/explanation/template/{template}/{id}")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces({MediaType.TEXT_PLAIN, MEDIA_APPLICATION_JSON, MEDIA_TEXT_HTML})
    public Response getExplanation(@Context HttpServletResponse response,
                                   @Context HttpServletRequest request,
                                   @Context HttpHeaders headers,
                                   @Context UriInfo uriInfo,
                                   @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String template,
                                   @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id
                                  ) {
        String headerAcceptExplanation=headers.getHeaderString(HTTP_HEADER_ACCEPT_PROV_EXPLANATION);
        if (headerAcceptExplanation==null || headerAcceptExplanation.isEmpty()) {
            headerAcceptExplanation="default";
        }

        String lexiconProblem = Lexicon.problem();
        if (lexiconProblem != null) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .type(MediaType.TEXT_PLAIN_TYPE)
                    .entity("Explanations are not available: " + lexiconProblem + "\n")
                    .build();
        }

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);

        List<Object[]> records = queryTemplate.query(template, id, false, principalAsPreferredUsername);
        debugDisplay("records.size ", records);


        Document doc=queryTemplate.constructDocument(documentBuilderDispatcher,records);



        switch (request.getHeader(HttpHeaders.ACCEPT).toLowerCase()) {
            case MediaType.TEXT_PLAIN:
                StringBuilder sb= new StringBuilder();
                Map<String,String> explanations=templateLogic.generateExplanation(template, id, headerAcceptExplanation, doc,0);

                for (String key: explanations.keySet()) {
                    sb.append(explanations.get(key)).append("\n");
                }
                return ServiceUtils.composeResponseOK(sb.toString()).type(MediaType.TEXT_PLAIN_TYPE).build();
            case MEDIA_APPLICATION_JSON:
                Map<String,String> explanations2=templateLogic.generateExplanation(template, id, headerAcceptExplanation, doc,0);
                StreamingOutput promise= out -> om.writeValue(out,explanations2);
                return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();
            case MEDIA_TEXT_HTML:
                Map<String,String> explanations3=templateLogic.generateExplanation(template, id, headerAcceptExplanation, doc,1);
                StringBuilder sb1= new StringBuilder();
                for (String key: explanations3.keySet()) {
                    sb1.append(explanations3.get(key)).append("\n");
                }
                return ServiceUtils.composeResponseOK(sb1.toString()).type(MediaType.TEXT_HTML_TYPE).build();
        }
        return utils.composeResponseBadRequest("unknown accept header " + request.getHeader(HttpHeaders.ACCEPT), new UnsupportedOperationException(request.getHeader(HttpHeaders.ACCEPT)));

    }


    @POST
    @Path("/templates.{extension}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSONLD, MEDIA_TEXT_PROVENANCE_NOTATION, MEDIA_IMAGE_SVG_XML })
    @Consumes({MEDIA_APPLICATION_JSON})
    public Response getTemplates(@Context HttpServletResponse response,
                                 @Context HttpServletRequest request,
                                 @Context HttpHeaders headers,
                                 @Context UriInfo uriInfo,
                                 @Parameter(name = "extension", description = "extension", required = true) @PathParam("extension") String extension,
                                 TableKeyList tableKey) {

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);

        List<Object[]> records = queryTemplate.queryTemplates(tableKey, false, principalAsPreferredUsername);

        Document result=queryTemplate.constructDocument(documentBuilderDispatcher,records);

        switch (extension) {
            case "jsonld":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_APPLICATION_JSONLD).build();
            case "provn":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_TEXT_PROVENANCE_NOTATION).build();
            case "svg":
                return ServiceUtils.composeResponseOK(result).type(MEDIA_IMAGE_SVG_XML).build();
        }
        return utils.composeResponseBadRequest("unknown extension " + extension, new UnsupportedOperationException(extension));


    }

    @GET
    @Path("/activity/summary.json")
    @Tag(name = "template")
    @Produces({MEDIA_APPLICATION_JSON})
    @Operation(summary = "Activity of the store: counts per kind over the last minute, hour, day and week",
            description = "Every service writing to the store counts its activity in the activity_log table (see ActivityLogger). "
                    + "The figures are sums over whole buckets (bucket_seconds wide); this service's own counts are flushed first, "
                    + "so they are exact as of the call, another service's are at most one of its flush periods behind.",
            responses = { @ApiResponse(responseCode = "200", description = "the summary, with enabled=false when the store has no activity table") })
    public Response getActivitySummary() {
        Map<String, Object> out = new LinkedHashMap<>();
        Instant now = Instant.now();
        out.put("generated_at", now.toString());
        out.put("enabled", activityQuery != null);
        out.put("bucket_seconds", activity.getBucketSeconds());
        out.put("flush_seconds", activity.getFlushSeconds());
        out.put("windows", Arrays.stream(ActivityQuery.Window.values()).map(ActivityQuery.Window::key).collect(Collectors.toList()));
        List<Map<String, Object>> kinds = new ArrayList<>();
        if (activityQuery != null) {
            activity.flush();
            try {
                for (ActivityQuery.KindSummary k : activityQuery.summary(now)) kinds.add(k.toMap());
            } catch (SQLException e) {
                return utils.composeResponseInternalServerError("cannot read the activity log", e);
            }
        }
        out.put("kinds", kinds);
        StreamingOutput promise = o -> om.writeValue(o, out);
        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();
    }

    @GET
    @Path("/activity/series.json")
    @Tag(name = "template")
    @Produces({MEDIA_APPLICATION_JSON})
    @Operation(summary = "Activity of the store as a time series over one window",
            description = "window is minute (10 s steps), hour (1 min), day (30 min) or week (6 h). Steps with no activity are omitted.",
            responses = { @ApiResponse(responseCode = "200", description = "the points, with enabled=false when the store has no activity table") })
    public Response getActivitySeries(@Parameter(name = "window", description = "minute, hour, day or week") @QueryParam("window") @DefaultValue("hour") String window) {
        ActivityQuery.Window w = ActivityQuery.Window.parse(window, ActivityQuery.Window.HOUR);
        Map<String, Object> out = new LinkedHashMap<>();
        Instant now = Instant.now();
        out.put("generated_at", now.toString());
        out.put("enabled", activityQuery != null);
        out.put("window", w.key());
        out.put("step_seconds", w.step.getSeconds());
        out.put("from", ActivityQuery.alignDown(now.minus(w.range), w.step.getSeconds()).toString());
        List<Map<String, Object>> points = new ArrayList<>();
        if (activityQuery != null) {
            activity.flush();
            try {
                for (ActivityQuery.Point p : activityQuery.series(w, now)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("kind", p.kind);
                    m.put("step", p.step.toString());
                    m.put("count", p.count);
                    points.add(m);
                }
            } catch (SQLException e) {
                return utils.composeResponseInternalServerError("cannot read the activity log", e);
            }
        }
        out.put("points", points);
        StreamingOutput promise = o -> om.writeValue(o, out);
        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();
    }

    @POST
    @Path("/templates/records")
    @Tag(name = "template")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces({MEDIA_TEXT_CSV})
    public Response getTemplatesRecords(@Context HttpServletResponse response,
                                        @Context HttpServletRequest request,
                                        @Context HttpHeaders headers,
                                        @Context UriInfo uriInfo,
                                        SearchConfig searchConfig) {

        logger.info("getTemplatesRecords " + searchConfig);

        try {
            TemplateQuery.relationName(searchConfig.base_relation);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        List<TemplateQuery.RecordEntry2> records;
        try {
            records = queryTemplate.queryTemplatesRecords(searchConfig, principalAsPreferredUsername, true);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        CSVFormat csvFileFormat = CSVFormat.DEFAULT.withHeader();
        StreamingOutput promise= out -> {
            OutputStreamWriter out2 = new OutputStreamWriter(out);
            ObjectMapper om2=JsonMapper.builderWithJackson2Defaults().build();
            try {
                CSVPrinter csvFilePrinter = new CSVPrinter(out2, csvFileFormat);
                csvFilePrinter.printComment("Generated by TemplateService");
                csvFilePrinter.printRecord("id", "created_at", "base_relation", "table_name", "key", "principal", "authorized", "hash");

                for (TemplateQuery.RecordEntry2 record : records) {
                    csvFilePrinter.printRecord(record.id,  record.created_at, record.base_relation, record.table_name, record.key,record.principal, record.authorized, om2.writeValueAsString(record.hash));
                }
                csvFilePrinter.flush();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        };

        return ServiceUtils.composeResponseOK(promise).type(MEDIA_TEXT_CSV).build();

    }


    @POST
    @Path("/templates/viz")
    @Tag(name = "template")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces({MEDIA_IMAGE_SVG_XML})
    public Response getTemplatesViz(@Context HttpServletResponse response,
                                    @Context HttpServletRequest request,
                                    @Context HttpHeaders headers,
                                    @Context UriInfo uriInfo,
                                    TemplatesVizConfig config) {

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        // Capability 10: malformed traversal bounds are the client's error, answered before the SVG streams.
        try {
            TraversalBounds.fromParameters(config.parameters);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        ProgressListener listener = new LoggingProgressListener();
        StreamingOutput promise= out -> templateLogic.generateViz(config, principalAsPreferredUsername, iconsFolderForGraphviz,  out, listener);

        return ServiceUtils.composeResponseOK(promise).type(MEDIA_IMAGE_SVG_XML).build();

    }

    /**
     * SSE-streamed variant of {@link #getTemplatesViz}.
     *
     * <p>Emits one {@code stage} event per {@code started}/{@code done}/
     * {@code detail}/{@code failed} callback while the viz pipeline runs,
     * then a final {@code result} event whose payload is the base64-encoded
     * SVG.  On failure, sends an {@code error} event before closing the sink.
     *
     * <p>The work runs synchronously on the request thread.  Tried with an
     * executor first; RESTEasy 6.2.14 (or the pac4j filter in front of it)
     * closes the underlying Jetty response as soon as the resource method
     * returns, so the first SSE event went out and every subsequent send
     * failed with {@code EofException: Closed}.  Running synchronously keeps
     * the response open for the full ~600 ms the pipeline takes today.
     */
    @POST
    @Path("/templates/viz/stream")
    @Tag(name = "template")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces(MediaType.SERVER_SENT_EVENTS)
    public void getTemplatesVizStream(@Context SseEventSink sink,
                                      @Context Sse sse,
                                      @Context HttpServletRequest request,
                                      TemplatesVizConfig config) {

        final String principalAsPreferredUsername = getPrincipalAsPreferredUsername(request.getUserPrincipal());

        SseProgressListener listener = new SseProgressListener(sink, sse);
        try {
            ByteArrayOutputStream svgBuf = new ByteArrayOutputStream();
            templateLogic.generateViz(config, principalAsPreferredUsername, iconsFolderForGraphviz, svgBuf, listener);
            listener.result(MEDIA_IMAGE_SVG_XML, svgBuf.toByteArray());
        } catch (Throwable t) {
            listener.error(t);
        } finally {
            sink.close();
        }
    }

    /**
     * Renders the slice between two anchors: the sub-graph of template connections
     * lying on a path from the downstream anchor's output back to the upstream
     * anchor's input.  An empty SVG means the two anchors are not connected.
     *
     * <p>Setting the {@code paths} parameter to {@code "one"} narrows the result to a
     * single shortest path; the default keeps every path.
     *
     * @see #getTemplatesSliceStream
     */
    @POST
    @Path("/templates/slice")
    @Tag(name = "template")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces({MEDIA_IMAGE_SVG_XML})
    public Response getTemplatesSlice(@Context HttpServletResponse response,
                                      @Context HttpServletRequest request,
                                      @Context HttpHeaders headers,
                                      @Context UriInfo uriInfo,
                                      TemplatesSliceConfig config) {

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);

        // Capability 10: malformed traversal bounds are the client's error, answered before the SVG streams.
        try {
            TraversalBounds.fromParameters(config.parameters);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }

        ProgressListener listener = new LoggingProgressListener();
        StreamingOutput promise= out -> templateLogic.generateSlice(config, principalAsPreferredUsername, iconsFolderForGraphviz, out, listener);

        return ServiceUtils.composeResponseOK(promise).type(MEDIA_IMAGE_SVG_XML).build();
    }

    /**
     * SSE-streamed variant of {@link #getTemplatesSlice}, with the same event
     * protocol and the same synchronous-execution rationale as
     * {@link #getTemplatesVizStream}.
     */
    @POST
    @Path("/templates/slice/stream")
    @Tag(name = "template")
    @Consumes({MEDIA_APPLICATION_JSON})
    @Produces(MediaType.SERVER_SENT_EVENTS)
    public void getTemplatesSliceStream(@Context SseEventSink sink,
                                        @Context Sse sse,
                                        @Context HttpServletRequest request,
                                        TemplatesSliceConfig config) {

        final String principalAsPreferredUsername = getPrincipalAsPreferredUsername(request.getUserPrincipal());

        SseProgressListener listener = new SseProgressListener(sink, sse);
        try {
            ByteArrayOutputStream svgBuf = new ByteArrayOutputStream();
            templateLogic.generateSlice(config, principalAsPreferredUsername, iconsFolderForGraphviz, svgBuf, listener);
            listener.result(MEDIA_IMAGE_SVG_XML, svgBuf.toByteArray());
        } catch (Throwable t) {
            listener.error(t);
        } finally {
            sink.close();
        }
    }

    @GET
    @Path("/live/{relation:\\w+}/{id:\\d+}{extension:(\\.\\w+)?}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSONLD, MEDIA_TEXT_PROVENANCE_NOTATION, MEDIA_IMAGE_SVG_XML })
    @Consumes({MEDIA_APPLICATION_JSON})
    public Response getLiveNode(@Context HttpServletResponse response,
                                @Context HttpServletRequest request,
                                @Context HttpHeaders headers,
                                @Context UriInfo uriInfo,
                                @Parameter(name = "relation", description = "relation", required = true) @PathParam("relation") String relation,
                                @Parameter(name = "id", description = "id", required = true) @PathParam("id") Integer id,
                                @Parameter(name = "extension", description = "extension", required = false) @PathParam("extension") String extension){
        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        logger.info("getLiveNode " + relation + " " + id);

        //logger.info("accept header " + headers.getAcceptableMediaTypes());

        List<TemplateQuery.RecordEntry2> ll;
        try {
            ll=templateLogic.generateLiveNode(relation, id, principalAsPreferredUsername);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(e.getMessage()).type(MediaType.TEXT_PLAIN).build();
        }
        TableKeyList tableKeyList=new TableKeyList();
        ll.forEach(e -> tableKeyList.key.add(new TableKey() {{
            isA=queryTemplate.getLongNames().getOrDefault(e.table_name, e.table_name); // T61: queries take the template's full name
            ID=e.key;
        }}));

        logger.info("getLiveNode " + tableKeyList);

        List<Object[]> records = queryTemplate.queryTemplates(tableKeyList, false, principalAsPreferredUsername);

        Document result=queryTemplate.constructDocument(documentBuilderDispatcher,records);

        Set<Object> selections=new HashSet<>();
        for (int i=0; i<records.size(); i++) {
            Object[] record=records.get(i);
            String property=ll.get(i).property;
            String template=(String)record[0];
            System.out.println("template " + template + " property " + property + " record " + Arrays.asList(record));
            //logger.info("template " + template);
            //logger.info("property " + property);
            //logger.info("record " + java.util.Arrays.asList(record));

            int index= Arrays.asList(catalogueDispatcher.getPropertyOrder().get(template)).indexOf(property);
            Object[] objectRecord=recordMaker.get(template).apply(record);
            selections.add(objectRecord[index]);
        }

        logger.info("selections " + selections);


        Document newDoc=pf.newDocument();
        newDoc.setNamespace(result.getNamespace());
        for (Object selection: selections) {
            QualifiedName qn=(QualifiedName)selection;
            new ProvUtilities().getEntity(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
            new ProvUtilities().getAgent(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
            new ProvUtilities().getActivity(result).stream().filter(e -> qn.getUri().equals(e.getId().getUri())).forEach(e -> newDoc.getStatementOrBundle().add(e));
        }

        extension = determineOptionalExtension(headers, extension);

        switch (extension) {
            case "jsonld":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_APPLICATION_JSONLD).build();
            case "provn":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_TEXT_PROVENANCE_NOTATION).build();
            case "svg":
                return ServiceUtils.composeResponseOK(newDoc).type(MEDIA_IMAGE_SVG_XML).build();
        }
        return utils.composeResponseBadRequest("unknown extension " + extension, new UnsupportedOperationException(extension));


    }

    @GET
    @Path("/hash/template/{template}/{id}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSON})
    public Response getHash(@Context HttpServletResponse response,
                                              @Context HttpServletRequest request,
                                              @Context HttpHeaders headers,
                                              @Context UriInfo uriInfo,

                                              @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String fullyQualifiedName,
                                              @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id) {

        logger.info("getHash " + fullyQualifiedName + " " + id );

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        Map<String, String> hash=queryTemplate.retrieveHash(fullyQualifiedName,id,principalAsPreferredUsername);

        StreamingOutput promise= out -> om.writeValue(out,hash);

        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();

    }

    @GET
    @Path("/signature/template/{template}/{id}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JOSE })
    @Operation(summary = "The signed receipt of a record, as returned in PROV-Signature when it was submitted",
            responses = { @ApiResponse(responseCode = "200", description = "a JSON Web Signature, in compact form"),
                          @ApiResponse(responseCode = "404", description = "no receipt: not signed, or not submitted by this user") })
    public Response getSignature(@Context HttpServletRequest request,
                                 @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String fullyQualifiedName,
                                 @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id) {
        String signature = (receiptSigner == null) ? null
                : queryTemplate.retrieveSignature(fullyQualifiedName, id, getPrincipalAsPreferredUsername(request.getUserPrincipal()));
        if (signature == null) return Response.status(Response.Status.NOT_FOUND).build();
        return Response.ok(signature).type(MEDIA_APPLICATION_JOSE).build();
    }

    @GET
    @Path("/receipt-keys")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JWK_SET })
    @Operation(summary = "The public keys, current and retired, that check the signed receipts of this service",
            responses = { @ApiResponse(responseCode = "200", description = "a JSON Web Key Set"),
                          @ApiResponse(responseCode = "404", description = "this service does not sign") })
    public Response getReceiptKeys() {
        if (receiptSigner == null) return Response.status(Response.Status.NOT_FOUND).build();
        StreamingOutput promise = out -> om.writeValue(out, receiptSigner.keySet());
        return Response.ok(promise).type(MEDIA_APPLICATION_JWK_SET).build();
    }

    public static final String MEDIA_APPLICATION_JOSE = "application/jose";
    public static final String MEDIA_APPLICATION_JWK_SET = "application/jwk-set+json";

    @GET
    @Path("/rehash/template/{template}/{id}")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSON})
    public Response reHash(@Context HttpServletResponse response,
                            @Context HttpServletRequest request,
                            @Context HttpHeaders headers,
                            @Context UriInfo uriInfo,

                            @Parameter(name = "template", description = "template name", required = true) @PathParam("template") String fullyQualifiedName,
                            @Parameter(name = "id", description = "record id", required = true) @PathParam("id") Integer id) {

        logger.info("getHash " + fullyQualifiedName + " " + id );

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);


        List<Object[]> records = queryTemplate.query(fullyQualifiedName, id, false, principalAsPreferredUsername);
        if (records.size()!=1) {
            return utils.composeResponseBadRequest("record not found", new IllegalArgumentException("size not 1:" + records.size()));
        }

        Object[] record=records.get(0);

        Map<String, String> hash=queryTemplate.computeHash(fullyQualifiedName, id, record);

        Map<String,String> storedHash=queryTemplate.retrieveHash(fullyQualifiedName,id,principalAsPreferredUsername);
        for (String key: storedHash.keySet()) {
            if (key.equals("csv")) continue;
            boolean same = storedHash.get(key).equals(hash.get(key));
            hash.put(key+".check", String.valueOf(same));
            if (!same && queryTemplate.isUnescapedHash(id, record, storedHash.get(key))) {
                // not changed since: stored before every text was escaped (T60)
                hash.put(key+".check.unescaped", "true");
            }
        }

        StreamingOutput promise= out -> om.writeValue(out,hash);

        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();

    }

    @GET
    @Path("/template/{relation:\\w+}/last/{count}.json")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSON })
    public Response getLastNrecordsIds(@Context HttpServletResponse response,
                                              @Context HttpServletRequest request,
                                              @Context HttpHeaders headers,
                                              @Context UriInfo uriInfo,

                                              @Parameter(name = "relation", description = "relation name", required = true) @PathParam("relation") String relation,
                                              @Parameter(name = "count", description = "record count (if 0, means returns all", required = true) @PathParam("count") Integer count) {

        logger.debug("getLastNrecordsIds " + relation + " " + count);

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);



        List<Integer> ll=queryTemplate.queryIds4MostRecentTemplatesRecords(relation, count, principalAsPreferredUsername);

        logger.debug("getLastNrecords " + ll);

        StreamingOutput promise= out -> om.writeValue(out,ll);
        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();

    }

    @GET
    @Path("/template/{relation:\\w+}/records/{count}.json")
    @Tag(name = "template")
    @Produces({ MEDIA_APPLICATION_JSON, MEDIA_TEXT_PLAIN })
    public Response getLastNrecords(@Context HttpServletResponse response,
                                    @Context HttpServletRequest request,
                                    @Context HttpHeaders headers,
                                    @Context UriInfo uriInfo,

                                    @Parameter(name = "relation", description = "relation name", required = true) @PathParam("relation") String relation,
                                    @Parameter(name = "count", description = "record count (if 0, means returns all", required = true) @PathParam("count") Integer count) {

        logger.debug("getLastNrecords " + relation + " " + count);

        Principal principal = request.getUserPrincipal();
        String principalAsPreferredUsername = getPrincipalAsPreferredUsername(principal);

        List<HashMap<String, Object>> ll=queryTemplate.queryMostRecentTemplatesRecords(relation, count, principalAsPreferredUsername);
        StreamingOutput promise= out -> om.writeValue(out,ll);
        return ServiceUtils.composeResponseOK(promise).type(MEDIA_APPLICATION_JSON).build();

    }


    private String determineOptionalExtension(HttpHeaders headers, String extension) {
        if (extension ==null || extension.isEmpty()) {
            if (headers.getAcceptableMediaTypes().contains(MediaType.valueOf(MEDIA_TEXT_PROVENANCE_NOTATION))) {
                extension ="provn";
            } else if (headers.getAcceptableMediaTypes().contains(MediaType.valueOf(MEDIA_APPLICATION_JSONLD))) {
                extension ="jsonld";
            } else if (headers.getAcceptableMediaTypes().contains(MediaType.valueOf(MEDIA_IMAGE_SVG_XML))) {
                extension ="svg";
            } else if (headers.getAcceptableMediaTypes().contains(MediaType.valueOf(MEDIA_TEXT_HTML))) {
                extension ="svg";
            } else {
                extension ="jsonld";
            }
        } else {
            extension = extension.substring(1);
        }
        return extension;
    }


    @SuppressWarnings("unchecked")
    static <T> BiFunction<Object, ProvFactory,T> dynamicallyLoadClass(String factory, Class<T> iface) {
        Class<?> clazz;
        try {
            clazz = Class.forName(factory);
            Constructor<?> method=clazz.getConstructor(Map.class, ProvFactory.class);
            return (m,pf) -> {
                try {
                    return (T) method.newInstance(m,pf);
                } catch (InstantiationException | IllegalAccessException | InvocationTargetException e) {
                    throw new RuntimeException(e);
                }
            };
        } catch (ClassNotFoundException | NoSuchMethodException | InstantiationError e) {
            e.printStackTrace();
        }
        return null;
    }


    public Map<String,Object> readTemplateConfiguration(String configFileName) {
        try {
            logger.info("readTemplateConfiguration: " +  configFileName);
            return (Map<String, Object>) om.readValue(new File(configFileName), Map.class);
        } catch (JacksonException e) { // Jackson 3: unchecked, also for I/O errors (was IOException)
            throw new RuntimeException(e);
        }
    }

    public TemplateQuery getQueryTemplate() {
        return queryTemplate;
    }
}
