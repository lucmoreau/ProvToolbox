See also GitHub releases https://github.com/lucmoreau/ProvToolbox/releases

`2.7.0-SNAPSHOT`
* JSweet is no longer used (T71): the modules prov-jsweet-candy-js and prov-jsweet-candy-java, j4ts and the template library's js/bundle.js are removed; the compiler's option jsweet is ignored, with a warning: a catalogue has its JavaScript by setting javascript_dir
* prov-template-archetype, service-templates: the page form2.html is now forms.html, and replaces the page that used JSweet (T71)
* prov-template-compiler: the JavaScript runtime has JsonText and Pseudonyms, so that a catalogue with subtypes or pseudonyms runs in the page (T71)
* service-templates-core: the activity logger writes its last counts and stops with the web application; its thread and its database connection were left behind, with a warning every 10 seconds (T89)
* pom.xml: PostgreSQL's JDBC driver 42.7.15, was 42.2.27, for the services and the archetype, for the vulnerabilities of the former version; in the answer of a named query, a column of type json or jsonb has "null": false, where it had true (in the Rust store too)
* modules-rust: the Rust store draws a document in Java's qualified layouts too, at the extensions .qualified.svg and .qualified-inv.svg (T90)
* explanation-service (new): explains the records of a Rust store, for the catalogue whose jars it is given (T91)
* prov-store-rust-archetype (new): a project that runs a Rust store for a template library, in containers, with its database, its explanations and its page forms.html (T91)
* modules-rust: an application can add HTTP calls of its own to the Rust server, with its sign-in and connections to its database (trait Extension, run_with); a refusal of a large body (413) now reaches a client that is still sending (T93)
* prov-store-rust-archetype: the server's database account may make temporary tables, for the readings that need them, and the job store-sql leaves no empty Docker volume (T94)
* service-throughput (benchmark): Jackson 2.23.1 and PostgreSQL's JDBC driver 42.7.15, for the vulnerabilities of the former versions

`2.6.1`
* NOTE: 2.6.1 is likely to yr the last release containing the tutorial, as a new tutorial is being developed
* NOTE: 2.6.1 is the last release that uses JSweet (forms.html, with j4ts's bundle.js and the template library's js/bundle.js); form2.html, on the compiler's own JavaScript (js/past-bundle.js), will replace forms.html, and T71 decommissions JSweet
* pom.xml: remove war files (and docker packages) from maven central release
* prov-model: IndexedDocument merges repeated qualified specializationOf, alternateOf and hadMember (it threw UnsupportedOperationException), and no longer drops a qualified alternateOf with an id or a qualified hadMember without one
* prov-template-compiler: The generated Python enactors (LocalEnactor, BeanHistory, BeanLocalEnactor3) run, and number a template's outputs as the Java ones do; a single template's method is named process, not _ (T50)
* prov-template-compiler: The generated Python BeanEnactor2Composite and BeanCompleter3 run, and write the same queries as the Java ones; in Python, fields and methods used without this are those of self (T50)
* prov-template-compiler: The access-control classes (sql/access_control: BeanEnactor4, BeanEnactor4Composite, QueryInvoker4, EnactorImplementation4) are no longer generated in Python: they are for the Java server, and could not be used (T50)
* prov-template-library: AtomicInteger in the Python runtime (past.lang.AtomicInteger) (T50)
* service-templates: signed receipts: Accept-PROV-Signature: Ed25519 returns a PROV-Signature for each record, which the service cannot deny; see modules-services2/service-templates-core/RECEIPTS.md (T62)
* service-templates: PROV-Hash and Location are those of the request's own records, also for a repeated submission; one PROV-Hash per record (T59)
* service-templates: every text with a comma, a quote or a line break is quoted in a record's CSV, so two records never share a hash. The hash of such records changes, and there is no other form: rehash answers check: false for one stored by an earlier version, as for a changed one, until its stored hash is computed again, which provstore-server renew-hashes does, once for a store, leaving and listing the records that were changed (T60, T85)
* service-templates: the elements of a composite are read, and hashed, in the order they were sent; no order was asked of PostgreSQL, so the hash of a composite could differ from the one stored (T86)
* service-templates: SECURITY: the traversals (Navigator, Slicer) answer a connection only to who may read the records at both its ends; they answered every connection to everybody (T76)
* prov-template-library: In the Python runtime, past.util.List is a list and past.util.Map a dict (len, [], in, json.dumps work); Map.get gives None for an absent key; StringBuilder writes null, true and false as Java does (T50)
* prov-template-compiler: Every Python class generated can be imported and uses defined names only; Integer.valueOf(x) is int(x); the Logger has its tables; BeanCompleter has __init2__(getter); Init, ExampleTest and the TableConfigurator...WithMap classes, for Java only, have no Python (T63, T48)
* prov-template-library: the build runs the Python tests, when python3 is installed (T48)
* service-templates: SECURITY: the relation in the address of live/, template/.../last and template/.../records, the body of templates/records, and the user's name could change an SQL query; they are checked or quoted (T64)
* service-templates: explanations in HTML have the markup of the plan, whatever the strategy; live/<relation>/<id> resolves (T61)
* service-templates: without a lexicon, the service says so once at start, and explanations answer 503 with the reason (T57)
* service-templates, prov-template-archetype: going forward, the Navigator and the Slicer can start from an output of a record (T56)
* service-templates: a catalogue whose templates have no connection no longer stops the service at start (T52)
* prov-template-archetype: the Docker files pass RECEIPT_KEY and RECEIPT_RETIRED_KEYS, and mount docker.conf/keys (T62)
* prov-model: IndexedDocument.add no longer compares a relation with all those of its nodes: log2prov on 10,000 lines takes 0.9 s instead of 25 (T51)
* prov-template-compiler: script and script_dir are optional in a catalogue's configuration (T54)
* prov-service-core: ReceiptBook keeps the hashes and signatures of the records that a Java client submits, and checks the store against them later (T58)
* prov-dot: one run of dot for the formats that share a layout in template tasks files; a failure of dot is reported (UncheckedException, or IOException) instead of leaving an empty file (T30)
* prov-template-archetype: the Browser tab checks the hashes of the rows on screen only, shows the checks that failed, and lists the latest records when there is a limit (T28)
* prov-template, provconvert, translator service, prov-toolbox-plugin: bindings can be in yaml (T21); -bindformat json|yaml, by default from the extension
* prov-template: Instantiater no longer removes the variables from the bindings it is given; the translator service served its bindings without them
* template compiler: the generated script names the library's existing jars, or those of TEMPLATE_LIBRARY, and needs bash (T3)
* service-templates-core: no delegation stored without a delegate and a responsible (T4)
* storage: with Redis, the deletion job also deletes the document of the original template, and no longer shares a connection with the requests (T8); the setting mongo_port is no longer ignored
* service-templates-core: a JSON submission with records of several templates stores each under its own; all were stored as records of the first one's template, or refused with an error 500 (T65). An unknown template is answered 400, and nothing is stored
* log2prov reads the logs of composite templates, as the provenance of their elements; the generated clients write a line break, instead of a backslash and an n, between the records of a composite in CSV (T26). Logs written by earlier clients are still read. Programs that split this CSV themselves on the literal `\n` must split on line breaks
* template compiler: the schema of a catalogue checks each template, not the first one only, and its `@type`; it accepts `interfaces` in a simple template, and no longer requires `script`, `script_dir`, `jsweet`, `jsonschema` and `documentation` (T36). A catalogue with an error in a later template, valid until now, is refused by `validate-catalogue`
* template compiler: the generated clients escape every text of a record in CSV, marked `@escape` or not, with a class `CsvText` written into each client, in the package of its builders (T87), so that two different records never have the same line, nor the same hash (T60).
* service-templates-core: a CSV submission can have records of several templates; all went to the first one's (T65). A composite whose header gives another number of elements than those that follow is refused. A submitted text with quotes of its own keeps them (T60)
* prov-template-compiler: The JavaScript written in javascript_dir runs: fields and methods used without this are those of this (or of the class when static), overloads and super calls take their names, String/Number/Boolean conversions and instanceof are JavaScript's; the enactors, BeanCompleter3, QueryInvoker2, the Logger, the template builders and the configurators have JavaScript; a runtime (past/util List, Map, StringBuilder, past/lang, past/exception), TemplateManager.js and past-bundle.js, which defines every module for a browser, are written with it (T53)
* prov-template-archetype: form2.html, the page without JSweet, for a catalogue built with the plugin's goals only: it loads js/past-bundle.js, which the catalogue has when its configuration sets javascript_dir and prepare-webjar copies that folder under js/ (T53)
* prov-template-library: its webjar has, under js/, the JavaScript the template compiler writes for ptm, plead and pg (javascript_dir target/past-js), with past-bundle.js, for form2.html (T53)
* service-templates: form2.html, the dashboard without JSweet, on the library's past-bundle.js; a record's CSV is fetched from the service's context and a composite's CSV is sent with its lines (T53)
* prov-template-compiler: a record's number that is not a text is read through Number (((Number) x).doubleValue(), ...), so a whole-number float sent in JSON (16) is stored, where it failed with Integer cannot be cast to Double (T53)
* prov-template-compiler: a catalogue can be compiled from a folder without target, as in a clean build from the root of a project of several modules; the type checker no longer reports the numbers of a catalogue (T88)
* prov-template-archetype: the Icons switch of the Navigator and of the Slicer redraws the graph they show; form2.html has the Browser tab's hash checks (T28, T60) and the forward search from an output (T56) of forms.html (T53)
* prov-template-archetype: make test.pages, tests of form2.html in a browser (Playwright, in a container on the stack's network) on a stack of the image: every template of the catalogue filled with values of each type and submitted, composites, the records stored, their provenance and hashes, and the Navigator, Slicer, Querier, Documentation, Activity, API and Instantiater tabs; long chains and a lattice walked by the Navigator, the Slicer and a recursive query, within bounds; the Activity's counts and charts against a known load; see the docker module's README (T53)
* prov-template-library: a test catalogue, -datatypes (DtMeasuring, DtDeriving, DtCombining, DtMeasuringComposite), with a variable of each type a template stores: string, int, double, boolean, dateTime; a derived or combined value is a measurement too, so records chain and join to any length (T53)
* prov-template-archetype: form2.html: the Querier's table is built anew for a query with other columns, the bindings menu's Clear works, the Instantiater's example template is found where the library has it, and the Activity chart's legend is no longer drawn over its title (T53)
* prov-template-archetype: form2.html: a submission received as CSV (Receive: CSV) shows the links to its record's provenance and its explanation, from the answer's Location, as one received as JSON does; the links and explanation of the previous submission no longer stay (T53)

`2.6.0`
* prov-template-compiler: Fixed issue with log2prov (T32)
* prov-template-compiler: support for @transient and @pseudonym annotations (T31) to avoid persistence of private information in provenance.
* prov-template: reconstructing time ignore time for some PROV statements
* prov-template: the bindings JSON schema names every member the compiler reads; 222 of 222 real bindings validate (T37)
* prov-template-compiler: the Python emitter writes super().__init__(...) for a constructor call (T38)
* prov-template-compiler: CompilerTest resets the static coordinators, so the tests pass in any order (T39)
* prov-template-compiler: a catalogue's root JSON schema accepts the isA of every template and subtype (T40)
* prov-model, prov-template-compiler: JsonText writes RFC 8785 numbers in all four ports; text() in plain digits (T42)
* prov-template-compiler: a catalogue entry marked external has its classes written apart, not compiled (T43)
* prov-template-compiler: no ClassNotFoundException logged when prov-interop is absent; provn is still read (T44)
* prov-template-compiler: a flow can spread a JSON text's members as a carrier's other keys (T45)
* prov-template-compiler: Rust for subtypes, requests, replies, the dispatcher and flows, with a Rust JsonText (T46)
* prov-template-compiler: Rust role accessors (getEffect...) compile; the first application's Rust output builds (T47)
* prov-template-compiler: a client's JSweet build is pom-jsweet.xml run by antrun with --add-opens: it transpiles (T34)
* prov-template-compiler: the Python emitter writes null as None and compares with is None; escapeCsv ported (T33)
* prov-template-archetype: the Documentation tab finds the drawings and bindings of the templates when the project's version is not the library's
* prov-template-archetype: the Docker image includes the icons of the template library, and its configuration names them, so the Navigator and the Slicer show them
* prov-dot: the entities view of the Navigator and the Slicer no longer ends in a StackOverflowError
* ProvToolbox needs Java 21 or later (was 17), to run and to build (T69)
* prov-service-security-pac: pac4j 6.7.1 instead of 5.7.9 (CVE-2026-40458), which brings guava 33.8.0-jre (CVE-2026-102554); custom Authenticators and AuthorizationGenerators have to be adapted to pac4j 6 (T68)
* prov-service-security-pac: the GitHub login sends a state, and refuses a callback that the browser did not ask for (T68)
* prov-template-archetype: no Spring Boot 2.7 and Netty test dependencies, which put old versions of nimbus-jose-jwt and oauth2-oidc-sdk in the service (T68)
* install4j: installer too (WIP)

`2.5.0`
* Jackson 3 (3.2.4, `tools.jackson`) instead of Jackson 2 (requires Java 17): public APIs taking Jackson types change, e.g. prov-jsonld's ProvSerialiser/ProvDeserialiser take a `MapperBuilder`, and `ObjectMapper`s are now `tools.jackson.databind.ObjectMapper`; JSON output unchanged (mappers built with Jackson 2 defaults); json-schema-validator 3.0.8, swagger-core 3.0.0 (`swagger-rest`), mongojack 6.0.0, zjsonpatch now `io.github.vishwakarma:zjsonpatch` 0.6.4; pac4j and Spring Boot 2.7 (service-templates tests) still bring Jackson 2. See docs/JACKSON3_MIGRATION.md
* PROV-XML support dropped (prov-jsonld-xml retired, no PROVX input/output in prov-interop, services no longer offer application/provenance+xml)


`2.4.0`
* prov-n: PROV-N is read with the ANTLR 4 parser (ProvN.g4, ProvNReader): ProvDeserialiser, hence InteropFramework and the services, and Utility.readDocument/convertSyntaxTreeToJavaBean. A document that is not valid PROV-N is rejected with a ProvNSyntaxException listing all errors, where the ANTLR 3 parser recovered from errors and only logged them; see ProvDeserialiser for the other differences. The ANTLR 3 parser remains only behind the deprecated methods of Utility that expose it, and TreeTraversal, to be removed
* prov-template-compiler: generated query invokers no longer write a String input into the composed SQL unquoted: an input without "@sql.type" is passed as nullableTEXT (a raw xsd:string such as transporting's ilocation or weighing's unit failed with 'column "x" does not exist' and allowed SQL injection), a String input whose "@sql.type" has no converter fails generation, and the timestamptz, date and json converters escape quotes; the Python and JavaScript emitters escape string constants (the generated Python QueryInvokers did not parse)
* prov-n, prov-model: string literals round trip in PROV-N: all escape sequences are decoded on reading (\t, \b, \n, \r, \f, \\, \", \', where only \" was, so that backslashes multiplied at each read and write), a line break in a value with a language or without a datatype is written \n, where it made the output invalid, and a multi-line value keeps its datatype
* prov-n: the ANTLR 3 parser is removed (PROV_N.g, TreeTraversal, the deprecated Utility methods getParserForFile, getParserForStream, getParserForCharStream, convertSyntaxTreeToTree, convertTreeToJavaBean, printTree) along with the dependencies antlr-runtime and stringtemplate; PROV-N is read with ProvNReader, see ProvDeserialiser for how it differs
* Scala 3 (3.9.0 LTS) only: prov-model-scala, prov-scala-misc, prov-nf, prov-signature, prov-summarisation, prov-typemap, nlg-wrapper, nlg-spec-transformer, prov-query, prov-explanations, prov-summary-explanations and modules-executable-provman are built with Scala 3 (`_3` libraries, Java 17 bytecode, so Java 17+ at run time); the Scala 2.13 builds are no longer produced (the last commit with both is tagged scala-v2-and-v3). See docs/SCALA3_MIGRATION.md
* Last version containing prov-jsonld-xml, as the code relies on shoehorning the jackson (de)serialiser to accommodate the prov-xml model
* Removed antlr3 parser, antlr4 is now used for prov-n parsing

`2.3.0`
* service-templates-core, prov-template-archetype: activity of the store counted (messages posted to /statements, records written) in the activity_log table at next to no cost on the request path (in-memory counters, one batched upsert per flush), with a kind column naming what is counted so other services (chronicle) log to the same table; GET provapi/activity/summary.json and series.json; the dashboard's Activity tab (last minute, hour, day, week; refresh period a field or ?refresh=N); TPL_ACTIVITY_FLUSH_SECONDS, TPL_ACTIVITY_BUCKET_SECONDS, TPL_ACTIVITY_RETENTION_DAYS
* prov-n: a new PROV-N parser, generated by ANTLR 4.13.2 from ProvN.g4 (ProvNReader, ProvNTreeTraversal), alongside the ANTLR 3 parser it is meant to replace. Its lexer is context free, without the static qnameDisabled flag the ANTLR 3 parser shared with its lexer, so documents can be parsed concurrently; syntax errors are reported (ProvNSyntaxException) rather than recovered from. ProvNReader.readDocument reads a stream holding one document, with nothing but whitespace and comments after endDocument (the ANTLR 3 parser ignored what followed); ProvNReader.readDocuments, a stream holding a sequence of documents, each with its own namespace declarations. The marker '-' is accepted where PROV-N requires an identifier, and read as an absent argument: statements sharing an identifier may be merged into a valid statement although each lacks required arguments, an oversight of the PROV-N specification (see ProvN.g4). ParserComparisonTest compares the documents both parsers construct, for the PROV-N files of the repository and for snippets of every construct


`2.2.5`
* prov-template-archetype: navigator tab supports backward and forward traversals
* service-templates-core: idempotency of statement posting, and support for idempotency-key in template service
* prov-template, prov-toolbox-plugin: qualified.svg output format, the qualified rendering as vector beside qualified.png
* qualified.svg: the qualified rendering as SVG, beside qualified.png
* provext is the PROV-JSONLD extension's namespace, https://openprovenance.org/ns/provext#; the http://openprovenance.org/prov/extension# ProvToolbox used to declare is accepted on input, never written. The openprov vocabulary, https://openprovenance.org/ns/openprov#, names what templates write beyond PROV-DM and provext; every serialisation reads its terms (association, previousEntity, entity, ... on an attribution, membership, specialization, communication, start or end, without had, as PROV-N writes prov:type) into the properties (openprov:hadAssociation, ...) and writes the properties, or the terms as an expansion leaves them, back as the terms; prov-jsonld cites https://openprovenance.org/ns/openprov.jsonld, and its tests hold such a document to https://openprovenance.org/ns/openprov-schema.json, the PROV-JSONLD schema extended by reference with the terms. PROV-N declares provext, and openprov, when it writes a provext statement or an openprov attribute of a document that declares neither
* prov-template: the template vocabulary is http://openprovenance.org/ns/tmpl# (defined at https://openprovenance.org/ns/tmpl); templates declaring http://openprovenance.org/tmpl# are accepted on input, their tmpl attributes and prefix renamed as they enter the expander or the compiler (InstantiateUtil.withCurrentTemplateNamespace)
* prov-jsonld: PROV-JSON read and written as the W3C submission has it (ProvJsonReader/ProvJsonWriter replace the mixins ported from JSON-LD): native numbers and booleans, typed and language-tagged literals, xsd:QName, single values unwrapped, blank identifiers, the qualified extensions of specialization/alternate/membership as the standard relation; every construct schema-checked in both serialisations, JSON-LD expanded with a JSON-LD processor, cross-format round trips
* prov-dot: ProvViz, the visualisation model (VizGraph) that ProvToDot and the new ProvToMermaid render; mermaid output (mmd, qualified.mmd; svg/png/pdf via mmdc) in prov-interop and prov-template
* prov-dot: the qualified.png/qualified.svg/qualified.pdf serialisers registered from ProvToDot; no more empty attribute box for an unidentified relation whose attributes are all provext links
* prov-dot, prov-template: qualified-inv.png/svg/pdf, the qualified rendering with an invalidation laid out between its entity and activity
* prov-service-security-pac: github authentication
* prov-template-archetype: github authentication support
* prov-jsonld: create test to check https://github.com/openprov/prov-jsonld/issues/7
* prov-service-security-pac: update DirectBearerAuthClient, support for multiple direct clients
* prov-template-compiler: jsonld schema check for output template
* prov-template-archetype: docker deployment


`2.2.4`

* prov-template-compiler: StatementCompilerAction2: refined past code generator for Attribution and Association
* prov-template-compiler: javascript emitter updates to run workflow in js
* prov-template-compiler: rust emitter updates to run workflow in rust
* prov-template-compiler: CompilerBeanMerger, and PAST translation to Rust
* prov-template-compiler: util for workflows, CompilerBeanHistory and LocalEnactor
* prov-template-compiler: remote js workflow
* service-templates-core, prov-template-archetype: support for sql testing sql queries and plots for developers
* service-templates-core: return of csv format (for csv and json inputs)
* prov-template-compiler: csv for composite, common, input, output
* prov-template-archetype: updated navigation form to select templates
* prov-template-archetype, service-templates-core: support for selection of latest record of templates
* prov-template-archetype: form: support for reception of csv, change the glyphicons
* prov-template-archetype: form: drop down menu for base relations in Browser tab.
* prov-template-commpiler: updated CompilerCommon (with neater generated code for composite beans)
* prov-explanations: generating some explanations and doc for book templates
* prov-explanations: optional join, to deal with missing relations
* prov-template-compiler: compilation of Association without agent but with plan (T14)
* prov-template-archetype: explanation toggle for explanations
* prov-explanations: json schema for xplans (in archetype)
* service-templates-core: TemplateService, query to find registered entities/agents to avoid re-registration
* prov-template-compiler: fixed search on base relations
* prov-template-compiler: making getTypedSuccessor the defaul, used in service
* service-templates-core: update to recursive traversal to visualise template instantiation, to support derivation, responsibility, specialization, membership 
* service-template-core/archetype: form.html, visualisation of icons in navigation and documentation
* service-template-core: backward_traversal in TemplateQuery and Template2Dot updated to support "overlay templates" without outputs.
* prov-template: MergeTask create directory for output if it does not exist
* prov-template-compiler: @semantic.type annotation, allowing semantic type of template to be found easily
* service-template-core/archetype: backward traversal version returning semantic type of activity, and update of viz 
* prov-template-archetype: T19 update navigation display to visualise activity type icons
* prov-explanations: extract json property
* prov-query: new intersects operators on ref (in filter clause)
* misc optimisations for template instantiations and qualified names
* prov-template-archetype: forms.html: minimap for navigator tab
* TemplateQuery: recursive traversal optimisation
* prov-template-archetype: forms.html: T20 Streaming progress for navigation viz
* QueryService: updated query interface to allow query parameters to be passed
* TemplateQuery: forward traversal star
* prov-template-compiler: unique constraint on variables in cbindings and fixed bug in query
* TemplateService/TemplateQuery: ensuring unique constraints
* prov-template-compiler: idempotent insert functions that have unicity constraints
* prov-template-compiler: generation of methods and interfaces for roles (cause, effect, general) in beans
* service-template-core: forward and backward traversal optimisations in TemplateQuery
* prov-toolbox-plugin, prov-query: completing explanations for template library
* prov-template-archetype: moved explanations out to the template library package.


`2.2.3`
* prov-template: update to instantiation
* prov-template: variable-checker: pretty printing name
* prov-template: tmpl:ID attribute, and capturing unused vars
* prov-template: fixed isue with groups
* prov-template: preparing to replace oldBindings by new Bindings
* prov-template: WIP: running new Bindings in parallel with OldBindings, and comparing
* prov-template: relying on new descriptor-based Bindings (no longer using OldBindings and old env structure)
* prov-template-compiler: moved away from JsonNode, and using Bindings Descriptor
* prov-template-compiler: introduced PAST (provenance abstract syntax tree), intermediate to Poet and Python (WIP)
* prov-template: gensym variable, accept null binding, and ensure uniqueness
* prov-template-compiler: fixed issue with generics in generated code
* prov-template-compiler: predecessor table initialisation
* prov-template-compiler: json schema disallowing ID variable
* prov-template-compiler: generation of PAST (Provenance Abstract Syntax Tree) instead of Poet, and then conversion to Poet
* service-translator: upgraded to bootstrap 5.
* service-templates: upgraded to bootstrap 5.
* prov-template-compiler: PAST expression type checking (simple bindings)
* prov-template-compiler: PAST expression type checking
* service-templates-core: TemplateQuery: fixed issue in recursive traversal query
* service-templates-core: fixed issues, while generating screenshots for book
* prov-template-compiler: PAST expression, detecting overloaded methods
* prov-template-compiler: Python emitter, making use of overload annotation to disambiguate overloaded methods
* prov-template-archetype: various improvements.
* prov-template-compiler: support for generators in catalogue definition
* prov-template-compiler: testing python generation of workflows
* service-signature: upgrade to bootstrap 5
* service-metrics, service-translator, service-signature,  service-summary: upgrade to bootstrap 5
* service-xplain: upgrade to bootstrap 5
* prov-template-archetype: service now producing explanations
* prov-template-compiler: preliminary support for javascript and rust generation (WIP)

`2.2.2`
* prov-template: added ptm-merging template
* prov-template-library: added ptm-merging template
* prov-template: updated BatchExecutor to create provenance when merging templates
* prov-template: refactored BatchExecutor to support two different tasks for instantiation and merge
* prov-template: merge tasks now supporting a list of input files
* prov-template: renamed ttb to ttf as per book
* prov-template: updated ttf schema
* ProvToDot: added option to display qualified relations and annotations on edges 
* prov-jsonld: support for QualifiedSpecialization
* prov-model: IndexedDocument, merge, support for QualifiedSpecialization
* prov-template: BatchExecutor taking InteropFramework serialisers/deserialisers as input       
* module-tools: BatchExecutor taking InteropFramework serialisers/deserialisers as input    
* prov-template-process executable, using latest BatchExecutor
* prov-model: fixed issue with QualifiedSpecialization in ProvUtilities
* prov-template: fixed issue with QualifiedSpecialization in Instantiation
* prov-model, prov-template, prov-dot: support for QualifiedHadMember
* prov-template-compiler: generation of OutputProcessor interface
* prov-toolbox-plugin: renamed goals, validate-catalogue and compile-catalogue
* prov-template-compiler: fixed issue with variables in template and not in bindings
* prov-template-compiler: process method for Input and Output beans
* prov-template-compiler: generation of local enactor (CompilerBeanLocalEnactor2)
* modules-core: add new method newWasGeneratedBy to support template compiler
* prov-template-compiler: allow for null declaration in bindings
* prov-template-compiler: compiler support for QualifiedSpecializationOf
* prov-template-compiler: CompilerConfigurations: generate Relation0Configurator
* prov-template-compiler: CompilerConfigurations: generate RelationConfigurator
* prov-template-compiler: CompilerConfigurations: generate BuilderProcessorConfigurator
* prov-template-compiler: CompilerCommon: getForeign for Builder
* prov-template-compiler: CompilerConfigurations: generator for ObjectRecordMaker
* prov-template-compiler: CompilerCatalogueDispatcher: generating CatalogueDispatcher for template serviceompiler: CompilerCatalogueDispatcher: generating CatalogueDispatcher for template service
* prov-template-compiler: replaced PROCESSOR_ARGS<T> by Function<Object[],T>
* prov-template-compiler: replaced RecordsProcessorInterface<T> by Function<List<Object[]>,T>
* prov-template-compiler: introduced CatalogueDispatcher interface
* prov-template-compiler: moved principal mangement out of generated code
* service-templates-core: first version
* prov-template-archetype: first version
* prov-template-compiler: changed Locations to better manager packages of generated code
* prov-template-compiler: added generated method isCompositeOf in Builder
* prov-template-archetype: support for compulsory properties in forms.html for composites
* service-templates: refactored to rely on service-templates-core
* prov-template: template variable syntax checker
* prov-template-compiler: introduced fully qualified names for templates
* prov-template-compiler: LocalEnactor for composites
* prov-template-compiler: support for template library paths
* prov-template-compiler: generate linker tables
* prov-template: fully qualified names for outputs
* provconvert: support for template library path
* ProvToolbox: upgrade to jackson 2.18.5, and then 2.19.4
* prov-toolbox-plugin: prepare-webjar goal
* prov-template-compiler: introduced cbindingsDir
* prov-template-compiler: removed dependency on java 12, but introduced MAVEN_OPTS to support jsweet
* service-xplain: rescued service (from provman project): interactive demonstrator of explanations
* prov-template: qualified.png as a type of serialization displaying all qualified relations
* prov-template: optional variableCheck to instantiation and merge tasks
* 
`2.2.1`
* service-metrics: a service to gather metrics on provenance, using MetricsCalculator.java
* prov-typemap: incremental construction of type map
* service-metrics: report and plot
* prov-model: fixed issue in anonymous collection construction in IndexedDocument
* prov-model: rules: traffic light for triangles
* prov-service-core: generic url processing, generating document or document resource.
* prov-service-core: generic file processing, generating document or document resource.
* prov-service-core: generic statement processing, generating document or document resource.
* service-metrics: added validation report
* service-metrics: added traffic lights
* service-metrics: computing composite traffic lights
* service-metrics: rating report
* prov-template-compiler: generated code for jsweet/jsweet.sh to ensure compatibility with latest jdk
* service-metrics: added signature to metrics
* validator: fixed issue with namespaces declaration in validation report
* service-metrics: inserting (instead of overriding) type maps to maintain full history
* service-metrics: type rating: traffic light for (lack of) attribution
* service-metrics: type rating: traffic light for derivation length
* service-metrics: added weight to traffic lights

`2.2.0`
* docker-service-templates: deployed dictionary for explanations, build for intel and arm platforms
* provman: testing ptm explanations from command line
* plead-composite-responsibility explanation with aggregate
* prov-sparql-query: small utility, based on Jena, to run sparql queries on prov-jsonld
* prov-query: changed syntax of SET aggregator
* prov-dot: added annotation to qualified relations (requires displayAnnotations to be true)
* prov-jsonld: compatibility with prov-jsonld w3c member submission.  As a result, this version will not be able to read previously saved prov-jsonld.
 
`2.1.1`
* prov-template-compiler: getRelations method for encoding of template relations
* service-templates: generation of sql for template relations
* service-templates: asynchronous generation of sql for template relations
* nlg-spec-transformer: better support for pre/post modifiers
* service-templates: preliminary explanations for templates
* prov-query: left join support
* nlg-spec-transformer: support for optional statements returned by left join


`2.1.0`
* service-template: returning hash code and location of submitted record
* service-template: verifying hash from the command line
* prov-dot: allows for dot:style to be specified
* service-templates: navigation tab: prov and entities
* prov-toolbox-js-embedding: support for js builder 
* module-info introduced for all modules up to toolbox (and prov-toolbox-polyglot)


`2.0.8`
* module-tools: prov-template-archetype and prov-toolbox-plugin
* prov-template-compiler: record index with principal
* service-template: simple and composite queries with access control
* service-template: queries with access control, incl browsing and navigation
* service-template: hash of record, post-processing of record
* service-template: browsing tab, with links to hash of record and template
* prov-template-compiler: fixed issue with composite, post processing
* service-template: hash for composite records
* service-template: record browser tab now listing composites

`2.0.7`
* prov-jsonld: fixed context url
* prov-model: builder for bundles
* prov-template-compiler: generating outstanding sql methods and tables
* prov-template-archetype: work in progress

`2.0.6`
* prov-template-compiler: introduced sqlify for a few more keywords
* prov-template-compiler: fixed json schema generation for float/double
* prov-template-library: updated plead templates to support sql backend, with ID being keys
* service-templates: deployment of prov-template-library as a service
* service-templates: submission of csv with json results and reconstructed csv_log
* service-templates: visualising prov for a template instantiation
* service-templates: plead workflow, run locally and remotely
* service-templates: extracting provenance of a workflow run
* prov-template-library: added composite template plead_transforming_composite
* prov-template-compiler: documentation for composite templates
* prov-template-compiler: forms for composite templates (work in progress)
* prov-template-compiler: composite templates conversion to csv
* service-templates: form interface to support composite templates (csv or json)
* service-templates: composite templates are persisted as record linking to composed instances
* service-templates: provenance generation for composite templates
* prov-template-compiler: generation of insert_plead_transforming_composite_composite_and_linker sql method
* prov-template-compiler: search records function
* service-templates: search records functionality
* service-templates: browser tab
* service-templates: navigation between templates
* service-templates: recursive traversal query
* service-templates: navigation tab
* prov-template-compiler: getting level0 types for template variables
* service-templates: displaying level0 types colours for template variables
* service-templates: viewing template instance value by property
* service-templates: browsing template tab
* prov-template-compiler: sql generation for retrieving record for base_relation(id)
* prov plugin for maven
* service-templates: security configuration, oidc and keycloak
* docker-service-templates: dockerisation of service-templates
* service-templates: security configuration file
* prov-toolbox-plugin: a maven plugin to wrap up provconvert and other utilities
* prov-template: a schema for bindings files (and maven plugin)
* prov-toolbox-plugin: a maven plugins to validate bindings and process templates
* prov-template: refined definition of template transformation file and defined schema for it
* prov-template-compiler: JSON schema for template project and goal validate-template-project in prov-toolbox-plugin
* prov-template-compiler: input/output info in template documentation
* prov-template-compiler: refactored invocation of jsweet, conditional on presence of jdk12
* prov-model: provenance statistics
* prov-model: fixed issue with IndexedDocument (and named relations)
* service-translator and prov-service-translator: metrics for provenance
* prov-template: updated mongo storage to Bindings, replacing deprecated BindingsBean
* prov-storage-mongodb: updated mongo storage to Bindings, replacing deprecated BindingsBean
* service-translator, service-templates: introduced storage configuration file
* prov-storage-mongodb, prov-jsonld: fixed issue with handling of bundle Id and date options
* docker-service-templates: a secure docker image for templates service
* prov-template-archetype: skeleton
* prov-jsonld: fixed incompatibility issues with jsonld1.1
* prov-service-security-pac: created sub-module
* prov-dot: displays qualification patterns
* prov-model: extension of builder to support book example

`2.0.5`
* prov-template-library: cleaned up pom.xml
* prov-template-compiler: allowing for @sql.type in NameDescriptor
* provtoolbox compiles with jdk 21 and 22, but requires jdk12 for jsweet

`2.0.4`
* prov-explanations: restructured explanation system, introduced interfaces separating components
* prov-query: refactored the query engine
* prov-model: removed dependency on ObjectFactory, included classes for Dictionary
* prov-model: added builder for prov model
* provman: refactored commandline
* prov-template: support for variables in property names
* prov-template-library: first templates: generic and plead mlpipeline
* prov-template-library: support for variables in property names
* prov-template-library: templates fork, join, transform, collection-extension,
* prov-template-library: support for ops/plead templates
* prov-dot: display of prov:location property
* prov-query: aggegate count function
* prov-json: fixed issue #217, no longer serializing/experting _ prefix
* prov-template-compiler: dynamic loading of InteropFramework to avoid compile-time dependency in generated code.
* prov-template-library: generating provenance of expanded templates
* provapi service: exposing prov-template-library and provenance
* prov-template-library: template binaryop, templaes pokemon-go simulator
* prov-template-library: initial compilation to python
* prov-template-library: python assembly




`2.0.3`
* issue #209:
  * fixing issue with timezone information preservation
  * ability to control timezone information from provconvert
  * ability to control timezone information from a web service client

* issue #210:
  * provx (de)serialization namespace issue
  * refining test suite
  * default namespace support and testing
* refactoring of InteropFramework with
  * readDocument methods
  * writeDocument methods
* further refactoring
* provapi configuration information /provapi/configuration


`2.0.2`
* summarisation code
* type library code
* summarisation demonstrator service
* upgrade of scala code to scala library 2.13
* explanations code imported
* provman code imported

`2.0.1`
* validator code (satisfied w3c interoperability tests)
* validator service
* updated docker container


`2.0.0`
* made the vanilla beans (in org.openprovenance.prov.vanilla) the default implementation of the prov data model (org.openprovenance.prov.model) instead of the xml-oriented beans
* dropped prov-xml, as it relied on jaxb, which is not supported in Java 11
* dropped prov-sql, as it relied on jaxb, and was never properly tested. Is also totally supersed by the sql support through the prov-template-compiler
* dropped prov-json which was based on the Gson library
* dropped prov-rdf which was based on the Sesame library, which introduced many dependencies.
* use of jackson to serialize vanilla beans to prov-json, prov-jsonld, prov-xml. 
* core modules consists of:
  * prov-model: vanilla beans, interfaces, and core factory functionality
  * prov-jsonld with support for serialisations to prov-jsonld, prov-json
  * prov-jsonld-xml with support for serialisations to prov-xml (using jackson, and some custom code)
  * prov-n with support for serialisations to prov-n
  * prov-model-scala consisting of an alternate implementation of the prov data model in scala, and serialization of prov-jsonld
* prov-dot
  * refactoring, and dropped lots of (unused) configuration options dating back from the OPM time (13 years old)
* prov-template
  * using the json representation of bindings as the sole representation for user
  * dropping the prov representation of bindings
  * refactored testing
* tutorials upgraded to support the above
  * tutorial4: uses json representation for bindings
* service-translator upgraded to Jakarta EE (servlet5)
  * solved recurring dependency conficts
  * jetty using web-jar target, with webapp.filtering
  * upgraded webjar dependencies, html filtered according to versions in pom.xml
* docker image with tomcat 10 and docker compose


`1.0.0`
* Bumped up versions for many dependencies
* Final distribution of ProvToolbox with all its modules
* No intention to keep on maintaining all these modules as some are outdated and not properly tested.
* Future development will be on 2.0.0 ....

`0.9.25 to 0.9.31`
* prov-template-compiler: mostly bug fixes and minor improvement
* fix a few issues in tracker

`0.9.25`
* prov-template-compiler: allow for instance data to be gathered with provenance types (idata field in structured representation)

`0.9.24`
* prov-template-compiler: refactored type propagation
* prov-template-compiler: fixed issue with relation indexing (no transitive closure)


`0.9.23`
* prov-template-compiler:  added type numbers to structured type description
* prov-template-compiler: allowing for relation filtering when computing provenance types

`0.9.22`
* prov-template-compiler:  structured provenance types

`0.9.21`
* prov-template-compiler:  avoid emitting code for `tmpl:activity` attribute
* upgraded to log4j 2.17.1

`0.9.20`
* prov-template-compiler:  allow for collections of level0 application specific types

`0.9.19`
* further upgrade to log4j 2.17.0 (following log4shell vulnerability)
* prov-template-compiler: allows for level0 type to be added to all levels (option -addLevel0)
* prov-tempalte-compiler: allows for domain specific types to be added from properties (option -propertyConverters)


`0.9.18`
* further upgrade to log4j 2.16.0 (following log4shell vulnerability)
* prov-template-compiler: -levelNumber option to determine type inference level
* prov-template-compiler: traversal of further relations (specialization and membership)


`0.9.17`
* upgraded to log4j 2.15.0 (following log4shell vulnerability)
* prov-template-compiler: support for type inference (variation of provenance kernel approach for templates)


`0.9.16`
* prov-n: support for qualified specialization/alternate/membership in prov-n parser with provext: namespace prefix
* prov-template-compiler: conditional link tmpl:if='var:xxx' (support for hadMember)
* prov-template-compiler: fixed script generation (class path definition)
* removed dependency CamelCase (apache common text instead of google guava, as it was already present)

`0.9.15`
* support for qualified specialization/alternate/membership in prov-json
* prov-template-compiler: conditional link tmpl:if='var:xxx' (currently for invalidation only)

`0.9.5`
* TODO: changelog

`0.9.4`
* TODO: changelog

`0.9.3`
* TODO: changelog

`0.9.2`
* multi-threading issue with jedis

`0.9.1`
* prov-model now contains a vanilla implementation of prov interfaces
* new serialization (using jackson) to prov-json, prov-jsonld, prov-xml
* prov-model-scala: alternate implementation of the prov data model in scala
* refactoring of translator/template expansion service
* storage component (used by service) to store prov documents in filesystem or mongodb
* indexing of documents: in memory or using redis


`0.8.0 `

* port to JDK 12
* restructuring of prov-template
* preliminary compiler of template to java code
* fixed some javadoc comments
* prov-json: closing buffers when reading files
* prov-xml: changed QualifiedNameUtils instance to be statically declared in QualifiedName
* prov-n, prov-xml, prov-json: Escaping in qualified names: a couple of corner cases handled, and in particular, after gaining a better understanding of qualified name in prov-json
* prov-n, prov-xml, prov-json: Escaping in strings.

`0.7.3`

* prov-model: in extension namespace, support for Qualified versions of alternate, specialization, membership, to allow summariser to annotate these relations with weight information. Serialization to xml and provn is work in progress, not supported in prov-json and prov-sql yet. No parsing yet.
* prov-template: support for JSON bindings, bindings bean generator, new tutorials partial template extension. Support functionality in paper submission.
* bug fixes
  ** #149: dependency update
  ** printing to html

`0.7.2`

* prov-json: fixed prov:InternationalizedString and refactoring
* test suite generation for SSI interoperability harness
* fixed bug with rdf:XMLLiteral
* prov-template: option to filter out statements in which (non-attributes) variables have not been expanded
* prov-template: added return code for unexpanded variables (when using -allpanded option)
* changed name of artifact: toolbox -> provconvert
* installer for `provconvert` on macosx

`0.7.1`

* Debian package .deb binary release
* prov-dot: update of visualization to support summaries size of nodes/edges
* prov-dot: updated provtoolbox namespace
* prov-xml: updated sql persistence, xml local name encoding

`0.7.0`

* comparator function exposed in provconvert
* better support for syntax checking of qualified names and QNames
* made the xsd schema URI as known by RDF (with a hash) the default namespace
* tests for unicode and internationalization
* prov-dot: support for visualization of some prov attributes
* provconvert -compare and -outcompare options
* fixed issues with prov:QUALIFIED_NAME, and remove QNames except for xml import/export
* tutorial 4
* bug fixes
  ** prov:InternationalizedString https://github.com/lucmoreau/ProvToolbox/issues/133
  ** incorrect prefix declaration in export https://github.com/lucmoreau/ProvToolbox/issues/132
  ** parsing relative uris with input stream in ttl https://github.com/lucmoreau/ProvToolbox/issues/122
  ** prov-n qualified names written as "ex:foo" %% prov:QUALIFIED_NAME https://github.com/lucmoreau/ProvToolbox/issues/109
  ** warning for prov:label non-string value https://github.com/lucmoreau/ProvToolbox/issues/104
  ** escaping of characters in Qualifed Names and QNames https://github.com/lucmoreau/ProvToolbox/issues/120
  ** visualisation of prov:value  https://github.com/lucmoreau/ProvToolbox/issues/71
  ** conversion to dot https://github.com/lucmoreau/ProvToolbox/issues/67

`0.6.2`
* tutorial2 and tutorial3
* toolbox: provconvert -version option now showing version!
* toolbox: provconvert now supports merging (and optional flattening) of multiple documents, with options -merge (and -flatten)
* toolbox: provconvert use - as a filename to use unix-style stdio (use in conjunction with specifying format)
* toolbox: provconvert option to specify format of input/output files without relying on extension
* toolbox: provconvert supports indexing and flattening of Document (options: -index -flatten)
* toolbox: now rpm generation
* toolbox: provconvert now supports conversion to png,jpeg,pdf
* toolbox: provconvert -formats reports supported formats
* prov-model: introduced IndexedDocument as a mechanism to index the content of a document (testing in prov-xml)
* prov-n: issue #112: adding newline at the end of provn file.
* prov-dot: misc bug fixing in ProvToDot and minor improvements
* prov-json: fixed bug in json parser for bundle id and namespaces
* prov-template: properly computes transitive closure for link relation
* prov-template: test for tmpl:time, etc
* prov-template: by default, prov-template no longer adds tmpl:order attributes in expanded document. Introduced -genorder option in provconvert
* prov-xml: introduced non-standard convention to serialize local names starting with digit tmpl:2dvalue -> tmpl:_2dvalue
* refreshed some maven dependencies

`0.6.1`

* support for maven central (Sonatype OSS)
* updated tutorial (removed repository declaration)
* removed dependency on jaxb2_common
* renamed NamedBundle to Bundle (fairly unused Bundle was renamed to BundleEntity)

`0.6.0`

* First tutorial
* Fixed collection of issues #61, #86, #88, #89, #90, #91, #94, #95, 96, #99, #101.
* Cleaned up dependency management
* Embedded jvnet.Equals/ToString interfaces and implementation in prov-xml to avoid nasty artifact class.
* Fixed a bug with xsd namespace when parsing rdf.
* Made sure exceptions in Interop Framework were properly chained.
* Integrated Jamal's random generator code. Can be called from command line with -generator option
* First version of prov-template
* Support for interoperability across representation: cfr writeDocument, readDocument, and content negotiation support in prov-convert
* Extensive work on prov-sql, in particular roundtrip testing
* Testing through validator and translator at https://provenance.ecs.soton.ac.uk/validator/


`0.5.0`

* Continued refactorization of Beans
  ** Introduced class QualifiedName
  ** All beans in prov-model now refer to QualifiedName (no reference to IDRef anymore)
* New "visitor" interface StatementAction (and StatementActionValue) replacing RecordAction( and Record Value)
* Chaining of Namespace objects to support nesting of bundle inside document
* Reimplemented utility getter/setter without reflection. Moved them to prov-model
* Replaced old 'visitor' interface (RecordAction) by new one (StatementAction)
* prov-n/prov-json/prov-rdf/prov-dot depend only of prov-model
* Documentation: see http://openprovenance.org/java/site/0_5_0/apidocs/
* Systematic Testing of Keys in dictionary insertions
* Updated JSON Schema (thanks Dong!) to support compact version of dictionaries

`0.4.0`
* Extensive refactorization of Beans
  ** moved away from default jaxb serialization of attributes since it didn't handle qnames properly. Custom serializer used instead.
  ** Introduced explicit classes for all attributes Location, Role, Value, Type, Other
  ** Changed the beans to handle serializations of attributes: it now relies on a sorted list of all attributes.
  ** extensive testing of attributes
  ** support for rdf 1.1 data types
  ** beans no longer generated automatically
  ** removed getAny() replaced by getOther()
  ** Defined method getKind on all beans

* Bug fixes
  ** Support for multi-line strings in provn
  ** issue #82
  ** issue #83
  ** issue #81

* Namespace management
  ** Introduced Namespace class for management of namespaces
  ** Defined function to collect all namespaces (and associated prefixes) in a document

* Introduced a class DOMProcessing grouping all dom-related processing
* Defined enumerated type for all types of statements
* Defined new interface StatementAction to define statement specific processing. Classes implementing this interfaces can be  used by ProvUtilities to operate on any statement.
* prov-sql (preliminary release)
  ** Added prov-sql package, an ORM mapping generated by JAXB.
  ** Currently, no support for dictionary, and extensions.
  ** Feedback welcome on the SQL Schema and mapping.



`0.3.0`
* significant refactoring in view of ORM based persistence
* introduced package prov-model specifying the interface of beans, and core factory functionality
* prov-xml (and future prov-sql) to implement these interfaces
* redefined the interface to location/value/role/typ. Instead of returning arbitrary objects, they return instances of Location/Value/Role/Type, all subclasses of TypedValue
* minimized patching of auto-generated beans by configuring bindings.xjc
* nice accessors to statements in bundles/documents
* better alignment with w3c schema (though no support for extensions)
* using IDRef instead of XXRef

`0.2.3`

* display of bundles in prov-dot
* title option in prov-dot

`0.2.2`

* aligned schema for prov-dictionary

`0.2.1`

* bug fix

`0.2.0`

* support for latest prov-xml schema
* support for prov-dictionary in Java, prov-n, prov-json, and prov-xml
* conversion of prov-dictionary from Java to rdf
* Various bug fixes

`0.1.3`

* in prov-convert, support for namespace prefix declaration
* in prov-convert, pdf output
* prov-dot improvements

`0.1.2 (CR implementation release)`

* support for ProvValidator http://provenance.ecs.soton.ac.uk/

`0.1.1 (Xmas release)`

* Refactor converters to/from Rdf
* Aligned xml schema for specialization/alternate
* Membership support in rdf


`0.1.0`

* Refactored converters
* Deprecated old traversal classes. They will be deleted in next release.

`0.0.3`

* Version included in prov-translator service, launched on Dec 17th