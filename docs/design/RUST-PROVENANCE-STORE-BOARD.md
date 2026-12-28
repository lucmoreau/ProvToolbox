# A provenance store in Rust: implementation board

Status: **every stage built (2026-12-23); the merge into `development2_0` awaits Luc's approval**, with the rulings on Q14–Q24 of the design
and on what each stage lists as not verified (summed up under RS11).
Design: [RUST-PROVENANCE-STORE-DESIGN.md](RUST-PROVENANCE-STORE-DESIGN.md) (sections are cited as §, questions as Q).

## Rules

- **Branch.** All the work, design included, is on `claude/rust-provenance-store`. It is merged into `development2_0` **only when the
  design is approved and every stage below is complete**. `development2_0` is merged into the branch from time to time, so that the last
  merge is small.
- **A stage is complete** when its "Done when" is met, its tests pass, the ordinary Maven build passes for the modules it touches, and this board says
  so, with what was not verified.
- **The Java service does not change behaviour**, except for the correction of stage 1.
- **Databases.** Tests create their own PostgreSQL cluster. They never connect to one that was there before.
- **A question met on the way** is added to §13 of the design, with a recommendation, and noted here. If it does not block, the work
  goes on with the recommendation.
- One commit or more per stage, each naming its stage (`RS1`, …).

## Stages

| | Stage | Needs | Size | Status |
|---|---|---|---|---|
| RS1 | The order of a composite's elements, in the generated SQL | – | S | 🟡 compiler changed; automated database tests come with RS5 and RS6 |
| RS2 | Generated Rust that compiles, for any catalogue | – | M | ✅ 2026-12-23, with two points left to later stages |
| RS2b | The generated Rust traits report errors (Q5 as ruled) | RS2 | M | ✅ 2026-12-23 |
| RS3 | The catalogue descriptor and the generated trait | RS2 | L | ✅ 2026-12-23 |
| RS4 | The workspace, values, CSV line and hash | RS3 | M | ✅ 2026-12-23 |
| RS5 | Recording: simple and composite, submission keys | RS1, RS4 | L | ✅ 2026-12-23 |
| RS6 | Relations, installation, conformance with the Java service | RS5 | L | ✅ 2026-12-23 |
| RS7 | Record queries and access | RS6 | M | ✅ 2026-12-23 |
| RS8 | Named queries | RS5 | M | ✅ 2026-12-23 |
| RS9 | Traversals | RS6 | L | ✅ 2026-12-23 |
| RS10 | The server | RS7, RS8, RS9 | L | ✅ |
| RS11 | Documentation, packaging, final check | all | M | ✅ |

Sizes compare the stages with each other (S, M, L); they are not durations. After RS6 the first aim is met: templates compiled to Rust can be recorded. After RS9 the second is met, as a
library; RS10 offers both over HTTP.

---

### RS1. The order of a composite's elements (§6.3, Q2)

**What**: `insert_<composite>_array` numbers its elements and inserts them in that order, so that the answer and the linker follow the order
sent.

**Touches**: `CompilerSqlComposer.generateSQLInsertArrayFunction`, `QueryBuilder` (an `ORDER BY`, `WITH ORDINALITY`), the expected SQL of existing
tests.

**Tests**: a test on PostgreSQL that fails on today's SQL: three elements with tokens -7, -9, -8, and 5,000 shuffled; answers and linker both in order; every composite of the
library's catalogues; the time for 5,000 elements, before and after. Through the Java service: a composite is answered in order, and so is its repeat.

**Done when**: no element is out of place, and existing composite tests pass.

**Built 2026-12-23.** `_input_table` gives each element its position (`unnest` and `generate_subscripts`, which advance together), the rows are ordered by it before the insert, and the answer is ordered by it. `QueryBuilder` needed no change. Test: `CompositeElementOrderTest` (the SQL as text); `T31CasesTest`, `T26CompositeLogTest`, `IdempotentInsertFunctionTest` pass.
Checked by hand on PostgreSQL 14, with the SQL regenerated for *plead*: 3 elements with tokens -7, -9, -8; 200; 5,000 shuffled: no answer and no linker row out of place (before: 5,000 of 5,000). 5,000 elements took 43 ms, against 69 ms before, one run each.
**Not verified yet**: the automated test on PostgreSQL (it comes with the store's tests, RS5, which have a throwaway cluster); the other composites of the library; the Java service end to end (RS6). The linker's order follows the order in which the function returns its rows; it is measured, not stated by an `ORDER BY` of its own.

### RS2. Generated Rust that compiles, for any catalogue (§4.1)

**What**: the project is written in `rust_dir`; the crate is named by the catalogue (or `rust_crate`); it is a library; every catalogue of a run has its own;
the generator does not run `cargo` unless asked.

**Touches**: `RustProjectGenerator`, `SpecificationFile.compileRustProject`, `TemplatesProjectConfiguration`, the resources under `/rs`.

**Tests**: `cargo check` on *plead*, *ptm*, *pg* and *datatypes* (the test catalogue of T53); two catalogues in one run; the transport example still builds and runs. JSON written by the Java beans is read by the Rust
beans and written back unchanged, for every template of these catalogues.

**Done when**: each of these catalogues compiles without a manual change.

**Built 2026-12-23.** A new optional entry of a catalogue, `rust_crate`, names its Rust crate. With it, the compiler writes a library crate around the Rust it generates in `rust_dir` (`Cargo.toml`, `lib.rs`, module files), for every catalogue of a run, and does not run cargo. `rust_dir` keeps its meaning, the directory of the generated sources: the crate's root is its parent when it is named `src`, and itself otherwise. The four catalogues of `prov-template-library` have the entry: their crates are in `prov-template-library/target/rust/<name>/`, and `cargo check` passes for each. Test: `RustLibraryCrateTest`.
**Decided on the way**: without `rust_crate`, nothing changes: the project in `target/generated-rust` is still written and run as before. Its example (`/rs/main.rs`) is of a catalogue that is not in this repository, so it could not be tested here, and retiring it might break a project that cannot be seen from here (design, Q13).
**Left to later stages**: the JSON of the Java beans read and written back by the Rust beans (RS4, where the Rust workspace has tests); the transport example (not in this repository).

### RS2b. The generated Rust traits report errors (Q5 as ruled)

**What**: `InputOutputProcessor` and `TemplateInvoker` return `Result`; their generated implementations and callers follow; Java and JavaScript output is unchanged.

**Touches**: the Rust emitter (`past/emitter`), the resources under `/rs`.

**Tests**: the generated Java and JavaScript of the test catalogues are byte-identical before and after; `cargo test` of the catalogues of RS2 and of the T36 flow fixture; the transport example builds and runs.

**Done when**: these pass.

**Built 2026-12-23.** A rule of the Rust emitter (`Rust.isFallible`): the methods that record a bean, `process(XInputs) -> XOutputs` of `InputOutputProcessor`, of `TemplateInvoker` and of the classes that implement them (`BeanHistory`, `BeanLocalEnactor3`), and `TemplateInvoker`'s `generic_post_and_return`, return `Result<_, Box<dyn std::error::Error + Send + Sync>>`. Their returns are wrapped in `Ok(...)`, and a fallible call inside them is followed by `?`, so `BeanHistory` passes on its delegate's failure and records nothing in its history. Closures are not affected.
Only `Rust.java` changed, so the Java, JavaScript and Python written are the same by construction; they were not compared byte for byte. The compiler module's suite passes (34 test classes, no failure), with cargo present, and `cargo check` passes for *plead*, *ptm*, *pg* and *datatypes*.
**Not verified**: a Rust program that calls these methods and meets an error (it comes with the store, RS5); the transport example, which is not in this repository and whose hand-written `main.rs` must now handle the results.

### RS3. The catalogue descriptor and the generated trait (§4.2, §4.3)

**What**: the compiler writes the descriptor for every catalogue that has SQL, a JSON schema that describes it, and, with `rust_dir`, the `impl TemplateInput` and the embedded
descriptor.

**Touches**: `ConfigProcessor`, `CompilerCommon` (the relations and successors, collected as they are generated), a new `CompilerCatalogueDescriptor`, a Rust emitter
for the trait.

**Tests**: for each test catalogue, every table of the descriptor equals the one that the generated Java `CatalogueDispatcher` returns; the column order equals the parameters of the insert
functions as PostgreSQL reports them (`pg_proc`); privacy annotations: a variable that is not stored has no column.

**Done when**: these comparisons pass, and two runs of the compiler write the same bytes.

**Built 2026-12-23.** `CatalogueDescriptor` (in the compiler; the board had named it `CompilerCatalogueDescriptor`) collects each simple template as its builder is generated
(`CompilerCommon`) and each composite as its SQL is (`ConfigProcessor`), and writes `<sql file>.catalogue.json` beside the SQL script, for every catalogue that has one. The
format is in the design, §4.2, and has a JSON schema (`schema/catalogue-descriptor-schema.json`). With `rust_dir`, the crate also gets `catalogue.json` and a module
`catalogue` with `DESCRIPTOR` and, when the catalogue has `integrator`, `impl TemplateInput for XInputs` under the cargo feature `store`. A new optional catalogue entry,
`rust_store_api`, says where cargo finds `provstore-api` (a path or a version); the four library catalogues have it. New: the workspace `modules-rust/` with the crate
`provstore-api` (the trait, the descriptor's types, a reader that refuses another version, an unknown field, or a composite of an unknown template).
Checks: `CatalogueDescriptorTest` (library) compares, for *plead*, *ptm* and *datatypes*, the order of the record, inputs, outputs, tables, unique variables, semantic type,
relations, successors and typed successors with the generated `CatalogueDispatcher`; `T31CasesTest` checks the privacy cases C0 and C1 (a transient variable is neither stored
nor logged, and is not a parameter of the insert function) and validates both descriptors against the schema; `provstore-api`'s tests read the four descriptors, whole; the four
crates pass `cargo check --features store`; two runs of the compiler wrote the same crate and descriptor. Both modules' suites pass (compiler: 34 classes; library: 4).
By hand, on PostgreSQL 14: for the six simple templates of *plead*, the parameters and the answer of the insert functions (`pg_proc`: names, order, types) are the
descriptor's.
**Not verified**: *pg*'s descriptor against its dispatcher, because the generated dispatcher of *pg* cannot be constructed outside a service (a null namespace in
`Pg_capturingBuilder.make`; so before this stage): its descriptor is read, not compared. The `pg_proc` comparison is not an automated test yet: the store makes it when it
opens a database (RS5). The schema validation was not cross-checked with a second validator.

### RS4. The workspace, values, CSV line and hash (§5, §6.1, §6.5, §9)

**What**: `modules-rust/` with its crates and the optional Maven profile; the reading and checking of the descriptor; the conversion of values; the CSV line; the
hash.

**Tests**: a reference file, **written by a Java test**, of records with their lines and hashes: every type, empty and missing texts, quotes, commas, line breaks, text outside ASCII,
dates with 0, 3 and 6 decimals and with other offsets, small, large and negative doubles, composites. The Java test fails if the file is out of date.

**Done when**: every line and every hash of the file is reproduced.

**Built 2026-12-23.** The crate `provstore` (in the workspace `modules-rust/`, with `provstore-api` of RS3): `value` (a record's values, and their text as Java writes it:
`Double.toString` and `Float.toString` of Java 19 and later, `Instant.toString`), `line` (the CSV line by the descriptor's order, the escaping, the text that is hashed for a
record and for a composite), `sha3` (SHA3-512, written here: no crate for it was at hand; checked on the standard's vectors). The optional Maven module `modules-rust`
(`mvn -Prust`) runs `cargo test`; without the profile the build does not know cargo.
The reference: `HashReferenceTest` in `service-templates-core` writes `modules-rust/provstore/tests/reference/hashes.json` with the generated converters of the catalogues
*datatypes* and *plead*, `RecordCsv.line`, and the text that `TemplateQuery.computeHash` hashes. For that, this text is now made by two static methods, `RecordCsv.hashed`,
which `computeHash` calls: the same text, in one place. `service-templates-core` has the library as a test dependency. The test fails when the file is out of date
(`-DargLine=-Dprovstore.reference.write=true` writes it again).
Checks: the Rust tests reproduce all of the file: 860 doubles (chosen ones, the smallest, and random bits), 367 floats, 6 longs, 221 times (0, 3 and 6 decimals), 70 records
(every type, missing values, 32 texts: empty, quotes, commas, line breaks, outside ASCII and the basic plane, a text like the Java code's placeholder), 4 composites
(4, 2, 1 and 300 elements). 74 tests of `service-templates-core` pass, with the reference in check mode.
Two things learnt are questions Q14 and Q15 of the design: the Java store reads a composite's elements without an order; and the hash of a double depends on the JVM
(Java 19 changed it), and times before 1583 or after 9999 are refused here.
**Not verified**: a record with a variable that is not logged (the library has none; the line leaves its field empty, as the design says, and RS5 checks it on the
privacy test catalogue); the types `long`, `float`, `date`, `decimal` and `json` in a record (no catalogue of the library has them; `long` and `float` are written, the
others are refused when recording, RS5); the conversion of a bean's values to the insert function's parameters, moved to RS5 where it is used; the tests of
`service-templates-core` that need a database were not run.

### RS5. Recording (§6.1, §6.2, §6.4)

**What**: `connect`, `record`, `record_json`, `transaction`; simple and composite; `record_index`; the hash; submission keys and replay; the errors of §5; the blocking façade; the adapter to the
generated traits.

**Tests**: every template of the test catalogues, typed and as JSON; SQL in every text field; each error; a failure after the insert leaves nothing behind; the same key from 20 connections at
once makes one record and 20 equal answers; a composite of 10,000 elements; a repeated composite of another size; `@unique` registered twice.

**Done when**: these pass.

**Built 2026-12-23.** In `provstore`: `Store::connect` (a small pool of connections, each with its prepared statements; it checks the insert functions of the database
against the descriptor and refuses a database of another catalogue), `record` and `record_json`, `begin` / `Transaction` (several submissions, all or none; a submission
that fails is undone alone, by a savepoint), the errors of the design's §5 with two more (`Unsupported`, `Catalogue`), `blocking::Store` for a program that is not
asynchronous. One submission is one transaction: the insert function and the rows of `record_index` in one statement, the record read back, its hash computed (RS4) and kept.
No value is in the text of a statement: a simple record's values are parameters, a composite's elements one JSON parameter. A repeated key answers as the first time
(`replayed`), and `differs` says, and the store logs, when the values sent are not those of the record (Q6); a composite of another size, or a record of another template,
is refused. The generated crate has, under its feature `store`, `catalogue::store::StoreProcessor`, which makes any `provstore_api::Recorder` (the blocking store, for a
principal) the catalogue's own `InputOutputProcessor`. The descriptor gained `outputs_class`.
Tests, on a PostgreSQL cluster that the tests make and remove (`initdb` in cargo's directory for tests; they say so and pass when PostgreSQL or the Maven-built catalogues
are missing): `provstore/tests/recording.rs`, 11 tests: every template of *plead*, *ptm*, *pg* and *datatypes*, simple and composite, as JSON; ten hostile texts in
every text field, the principal and the key; each error, and nothing recorded by a bean that is refused; a failure after the insert (a time the store refuses to hash)
leaves nothing, alone and in a composite, and frees its key; transactions; the same key from 20 connections at once, five times: one record and 20 equal answers each
time; a composite of 10,000 elements with shuffled, repeated tokens, answered in the order sent (this is also the automated test that RS1 left), repeated, repeated with
one value changed, with another size, and its key on a simple record; the privacy catalogue of T31 (C1): the transient value is not stored and not in the line, a value
in clear where a pseudonym must be is `Invalid`; the blocking store, from several threads. `catalogue-tests/` (a package beside the workspace, because it needs the
generated crates): 4 tests with the generated beans of *plead* and *datatypes*: typed in, typed out, simple and composite, the key again, a double stored to the bit, the
hash of a record with every type against the line written by hand, the catalogue's own trait through the store, whose failure is the method's error.
`mvn -Prust test -pl modules-rust` runs both. Measured here: 500 records, each in its transaction, 0.35 s one after the other and 0.06 s on 8 connections; the composite
of 10,000 elements, 1.1 s.
**Not verified**: `@unique` registered twice: no test catalogue has a unique variable with SQL, and the unique indexes are created by the Java service when it starts,
not by the catalogue's SQL; moved to RS6, with installation. The composite of the privacy catalogue, whose SQL does not install (as in the compiler's own test); so
identifiers that are texts were recorded in a simple record only. A catalogue with `long`, `float`, `date`, `decimal` or `json` variables: the first two are written,
the others refused, and neither was run for want of a catalogue (T70). The answer's JSON against the Java service's, byte for byte: RS6. TLS to the database: the
store connects without it; noted for RS11. Step 4 of the design's §6.2, the PROV relations: RS6, in the same transaction.

### RS6. Relations, installation, conformance (§3, §6.2, §10)

**What**: the rows of the `__PROV_*` tables; `install` and the check made on opening; the conformance tests.

**Tests**: the same submissions to the Java service and to the Rust store: equal tables, equal answers, apart from times of creation. Both on one database: each verifies the other's hashes, and answers the
other's repeated keys. Installing twice changes nothing. Opening an incomplete database names what is missing.

**Done when**: no difference remains, or each that remains is listed in the design with its reason.

**Built 2026-12-23.** The comparison first, because it changed the rest. `StoreConformanceDriver` (a test class of `service-templates-core`) is the Java store without the
web service: the service's parts, assembled as the service assembles them, running a script of submissions by the path of a request posted to `/statements`. The module's
build writes its test classpath to `target/test.classpath`, with which `provstore/tests/conformance.rs` starts it. Two tests, on *plead*, *ptm* and *datatypes*:
the same script to each store on its own database (49, 28 and 28 steps; 46, 27 and 25 records): every answer equal, with its hashes, and every row of every installed table
equal (382, 294 and 195 rows in 23, 14 and 18 tables), apart from `created_at`; then both stores on one database (41, 21 and 26 records each): each answers the other's keys
as the other did, a key used again records nothing, the Rust store finds every record of the Java store intact, and the Java store computes for every record of the Rust
store the hash that the Rust store kept. The script and the differences that remain are in the design, §10.1.
What the comparison found, and what was changed in the Rust store for it: a record without a compulsory value is refused, in the Java store's words; a composite's answer
has `count` and `type`, and not when its key is used again; each element of a composite has its own hash and its own relations; an identifier that is a text at an end of
a relation must read as an integer.
Also built: the rows of the tables of relations (`relations.rs`), written in the record's transaction, one statement for each kind whatever the number of records;
`Store::install` (the tables of relations, the catalogue's script, the unique indexes; one transaction); the check on opening, which names everything missing or different;
`Store::audit` (the hash kept for a record, and the hash of the record as its table holds it now); the generated crate embeds its catalogue's SQL (`catalogue::SQL`).
A test catalogue with a unique variable: case U1 of the compiler's T31 tests.
Tests beside the comparison, `provstore/tests/install.rs`, 5: installing twice changes no definition and no data, on the four library catalogues, and gives the definitions
that the scripts run by hand give; a store open during an installation goes on; an installation that fails leaves nothing; an incomplete database is refused with the list
of what it lacks (six things removed, six named); the relations of a record, row by row, of a record without delegate, of a record that fails, of a key used again, of
the elements of a composite; a unique value registered twice, and from 20 connections at once, is one record. The tests of RS5 now install with `Store::install`.
Found in the Java service, and raised in the design: Q17 (values of text identifiers written into the SQL of the relations: a defect of security), Q18, Q19 (a deadlock,
which the Rust store had too and no longer has), Q20.
Measured here, after the hashes and relations of elements: a composite of 10,000 elements, 3.2 s; 500 records one after the other, 0.5 s.
**Not verified**: *pg* against the Java store (its Java dispatcher cannot be constructed). A unique variable against the Java store (Q20 (a)). The composite of the privacy
catalogue. The HTTP answers of the Java service (status, headers, receipts): RS10. What the Java service installs for traversals: RS9. The comparison needs Java, Maven's
build of `service-templates-core` and PostgreSQL; without one of them its tests say so and pass, so a green run of `cargo test` alone does not prove that it ran: its two
lines `[provstore tests] … equal in the two stores` do.

### RS7. Record queries and access (§7.1, §7.2)

**What**: `get`, `recent`, `search`, `mentioning`, `hash`, `verify`, with the principal.

**Tests**: each compared with what the Java service returns for the same question (its endpoint, or its `TemplateQuery` method where the endpoint answers a PROV document); for an owner, a principal with a grant, a reader and a stranger; a record altered in the database is reported by `verify`.

**Done when**: the answers are equal for the four principals.

**Built 2026-12-23.** `provstore/src/query.rs`: `get` (a record, or a composite's elements in the order sent; values by variable, and the line that the hash covers),
`recent` and `recent_records`, `search`, `mentioning`, `hash`, `verify`; each takes the principal, bound as a parameter; the readers are in the store's configuration.
The same calls for a program that is not asynchronous (`blocking::Store`). The Java driver answers the questions of the reading endpoints (design, §10.2).
The comparison, `conformance.rs`, on *plead*, *ptm* and *datatypes*: records of two principals made by both stores, grants to a third (a simple record, a composite without
its elements, a composite with them), a reader, a stranger; 1,620, 690 and 1,020 questions, every answer equal in the two stores; the stranger is answered nothing; a record
changed in its table is reported by both. `provstore/tests/queries.rs`, 3 tests, on what the answers say: values, line, hash; a stranger and a missing record answered alike;
a composite in its order; names that are not of the catalogue, and a date that is not one, refused; the latest, a search with its limit, the records of a node; the
blocking calls.
The Java store's rules of access, as found and reproduced, are in the design's §7.2; one question on them, Q21.
**Not verified**: the HTTP form of the answers (RS10). A search between dates other than two fixed instants around the records. `include_composite` on a catalogue with
several composites, where the Java query looks at the first only (design §7.2). The order of the records that mention a node, which neither store states. *pg*, as for RS6.

### RS8. Named queries (§7.4)

**What**: the reading of the `.sql` files, their parameters and defaults; bound parameters; the list of queries.

**Tests**: the Java cases for literals, comments and casts, run on both; a value containing SQL has no effect; a missing parameter is an error. All query files of this repository are read, and those that
cannot be run with bound parameters are counted and listed here.

**Done when**: every query file of the repository gives the Java service's answer, or is in that list.

**Built 2026-12-23.** `provstore/src/named.rs`: `queries()`, `query(name, parameters)`, `query_sql`; the path of the queries in the store's configuration
(`StoreConfig::queries`), none by default. The text read as the Java service reads it; each place bound, as a text converted to the type that PostgreSQL deduces for the
place (design §7.4); the answer a `Table`, whose `body()` is the Java service's body. The same calls on `blocking::Store`. A new kind of error, `NoSuchQuery` (404), with
the Java service's two messages.
The comparison, `conformance.rs`: 30 queries with parameters on *plead*, bodies equal character for character (design §10.3). `tests/named.rs`, 2 tests: the first file
of a name on a path of three directories, one missing; defaults; 8 hostile values of a parameter, each only a value; a query again from the text kept, on every
connection; names that lead out of the path, refused; a parameter without value, named in the error; a value not of its place's type; a query that writes, refused, and
nothing written; a column of an array, refused by name; a file changed, read again. Unit tests: the cases of the Java service's `QuerySubstitutionTest`, with its expected texts, from this module's reading of the text; the defaults; the writing of numerics.
Parameters as pieces of SQL in the project's own query files: none (three files).
**Not verified**: (`ancestors.sql` was compared in RS9.) A `timestamp` without zone and a `date` against the Java service (design §7.4). `/query.plot/…` and `/query/configure`
of the Java service are not built: the first serves a file for drawings, the second changes the path at run time. Questions: Q22.

### RS9. Traversals (§7.3)

**What**: in two commits: (a) the traversal SQL moves from Java constants to resource files, with no change to what is installed; (b) the Rust store installs it, computes the tables that depend on the
catalogue, and offers `backward`, `forward` and `slice`.

**Tests**: (a) the statements that the service sends at start, captured before and after, are identical; its traversal tests pass. (b) `predecessor_table` and `backward_dispatch` equal the Java service's; the traversals of the
T53 records, which chain and join, equal its answers; the limits: an answer cut by depth or by nodes says so.

**Done when**: both hold.

**Built 2026-12-23.** (a) Nine files of `service-templates-core/src/main/sql/traversal/`, read by the Java service as resources (`TemplateQuery.traversalText`) in place
of seven text constants and two methods of fixed text. Checked by a snapshot before and after, on *plead*, *ptm* and *datatypes*: the nine texts byte for byte, and the
definitions of every function and index and the rows of the two tables of a database after the service starts (189 KB): identical. The module's own tests pass.
(b) `provstore/src/traversal.rs`: the two tables, the indexes and the typed functions from the descriptor; installed by `Store::install` in the Java service's order;
checked on opening; `backward`, `forward`, `slice`, with `Bounds` and the principal, and on `blocking::Store`.
The comparison (`conformance.rs`; design §10.4): the installation equal to the Java service's on three catalogues; 3,324 traversals on *plead* and 593 on *datatypes*,
slices among them, with the same connections and the same cut from the two stores for a reader; for four other principals the Rust store withholds the connections that
have a record they may not see. `tests/traversal.rs`, 2 tests: a chain of five records, backward, forward and between, each connection named; the two bounds, each
cutting and saying so; a relation that the chain has not; who made which record, a grant, a stranger; seven things that are not a traversal, refused. `ancestors.sql`,
the named query left from RS8: equal.
Found in the Java service: its traversals answer every principal alike (Q23). An empty list of relations is a query that PostgreSQL refuses (`ARRAY[]`).
**Not verified**: the T53 records named in the plan above were not used: the chains are made by the test from the table of dispatch, which covers every row of it.
Semantic types, and names of indexes over 63 characters, against the Java service (no catalogue of the library has either). *ptm* is not a catalogue for traversals
(Luc, 2026-12-23): its nodes are texts, which the functions do not walk; left out of the traversals. *pg*, as before. The time a traversal takes on a large store was
not measured.

### RS10. The server (§8)

**What**: `provstore-server`: configuration, `POST /statements`, the queries of §7.1, `/health`, orderly stop.

**Tests**: the conformance tests of RS6 and RS7 again, over HTTP, comparing status and body; bodies that are malformed or too large; the database stopped and restarted under it; no value of a record in the
logs; the header of the principal ignored unless configured.

**Done when**: a client of the Java service that uses only these endpoints works unchanged with the other server.

**Built 2026-12-23.** `modules-rust/provstore-server` (design §8.1): the configuration (a file, the environment); `POST /statements`; the Java service's reading
endpoints (`/template/…csv`, `/hash/…`, `/rehash/…`, `/template/{relation}/last|records/…`, `/templates/records`, `/query/…`); of its own, `/record`, `/mentioning`,
`/traversal/backward|forward|slice`, `/health`; an orderly stop at a signal; the principal from a header only when the configuration names it. HTTP/1.1 written on
`tokio` with `httparse` (no web framework). `Store::ping`. The driver's helpers moved to `provstore/tests/common/driver.rs`, shared by the two crates' tests; the driver
has one more step, `search_csv`.
Tests (design §8.2): `tests/http.rs`, 7, and `tests/outage.rs`, 1, and 2 unit tests. Over HTTP, the submissions of RS6 on three catalogues: bodies, hashes, refusals and
every table equal to the Java store's; the questions of RS7 on two: 945 and 590 bodies equal to the Java store's answers; traversals and named queries equal to the
store's; twenty requests that are not as they should be refused, nothing recorded; each record a transaction, or all one; the principal; the log; the database stopped and started; the
program from its configuration to its end at a signal.
Found: the Java service's search CSV begins with an empty line (Q24, reproduced). The library that speaks to PostgreSQL logs the parameters of statements at the level
of debugging: the program logs from information, and its test says which lines it checks.
**Not verified**: the Java service's web layer was not run: its statuses and headers are read from its code, and its bodies come from the driver making the same calls.
The body of a refusal is JSON, not the Java service's HTML page. No client written for the Java service was run against this server, which "done when" asks: the
bodies it would read are the ones compared. `/live/{relation}/{id}` and `/catalogue/backward-dispatch` are not offered. `PROV-Receipts-Omitted` (many records in one
request) is written and not tested. Many requests at once, and the time to answer, were not measured. No TLS.

### RS11. Documentation, packaging, final check

**What**: a guide (from a catalogue to a first record and a first traversal), the API's documentation, a container image for the server, entries in `TODO.md` and `DONE.md`; the design document corrected to
what was built.

**Tests**: the guide followed literally on a fresh checkout; the full Maven build, with the profile `rust` and without `cargo`; `cargo clippy` and `cargo audit`; the time to record, compared with the Java service on the same
machine.

**Done when**: these pass, every "not verified" of the board is resolved or accepted by Luc, and Luc approves the merge into `development2_0`.

**Built 2026-12-23.** The guide, `modules-rust/README.md`: from a catalogue to a first record, the readings, a first traversal, named queries, who asks, the
configuration, the container, the library in a Rust program, the tests. The program has one more command, `provstore-server install catalogue.sql [configuration]`,
so that the guide needs no code. `modules-rust/Dockerfile` (the program alone, in an empty image). `TODO.md`: T76 (the Java service's traversals, Q23; filed as T71, renumbered at the merge) and T72 (what
is left of this store). The design says what was built in §4 to §10, stage by stage; its §9 names the dependencies as they are.
Checks: the guide followed command by command on a new cluster of PostgreSQL 14, with the program built for release: installed, two records of which the second
uses what the first made, the second sent again under its key, the seven readings, a traversal backward and one forward: the answers printed in the guide are
those. `cargo doc`, no warning; `cargo clippy --workspace --tests`, no warning. The Maven build with the profile `rust`, of the compiler, the library, the
service's core and this module: 448 Java tests, 57 Rust tests in 13 binaries, no failure (the comparisons with the Java store among them: they ran, by their times).
The time to record (`the_time_to_record_in_the_two_stores`, run when asked): 2,000 records of one template, one after the other, on a cluster that does not
synchronise its disk: 0.54 ms each by the Java store, 0.70 ms by the Rust store built for release. The time is that of the exchanges with PostgreSQL, one after
the other: the Rust store sent the beginning and the end of the transaction of a single record each on its own. Sent with the savepoint and with its release
(`Transaction::record_in`), two exchanges fewer: 0.51 ms. Each measured once.
**Not verified**: the image was not built: Docker's disk on this machine was full when its build fetched the compiler's image, and nothing of Luc's was removed
to make room; the `Dockerfile` is as written. `cargo audit` is not installed here: the dependencies were not checked against the advisories. The guide was
followed in the worktree, not on a fresh checkout, and its Rust example is the test of `catalogue-tests` shortened, not compiled as printed. The Maven build
without `cargo`: the module is in the build only under the profile `rust`, which was not run on a machine without `cargo`. No entry in `DONE.md`: no task of
`TODO.md` is retired by this work.

**What is not verified, in all** (each is in its stage above): the Java service's web layer was never run beside the Rust server: every comparison is with its
store and the code of its endpoints, through the driver; *pg* (its SQL does not install, and its dispatcher cannot be built); *ptm* in traversals (not a catalogue
for them); semantic types and long names of indexes in traversals; a JVM before 19 (the text of a double); times outside the years 1583 to 9999; many requests at
once; the container image; the advisories.

---

## Decisions that the board assumes

The recommendations of Q1–Q12. A different answer changes:

| Question | Stages |
|---|---|
| Q1 another database | all from RS4 |
| Q2 correct the order separately | RS1 leaves this board |
| Q3 names | RS2, RS4 |
| Q4, Q5 asynchronous, traits | RS5 (and RS2 for Q5) |
| Q6 changed repeats | RS5, RS6 |
| Q7 new paths; Q11 arrays; Q12 authentication | RS10 |
| Q8 PROV documents | a new design, proposed 2026-12-25: [RUST-PROV-DOCUMENTS-DESIGN.md](RUST-PROV-DOCUMENTS-DESIGN.md) and its board |
| Q9 CSV; Q10 signatures | one more stage each, after RS10 |

## Log

| Date | |
|---|---|
| 2026-12-23 | Design and board written. Prototype: §12 of the design. |
| 2026-12-23 | Approved by Luc. Q5 ruled differently from the recommendation: stage RS2b added. Q9 (CSV) later; Q12 (authentication) to be explored later. |
| 2026-12-23 | RS1, RS2, RS2b and RS3 built; see each stage. |
| 2026-12-23 | RS4 and RS5 built. Questions Q14, Q15, Q16 added to the design. |
| 2026-12-23 | RS6 built: the Rust store and the Java store make equal answers and equal tables. Four findings on the Java service: Q17 (security), Q18, Q19, Q20. |
| 2026-12-23 | RS9 built: the traversal SQL in files that both stores read; installation and traversals equal to the Java service's. Q23 added (the Java traversals are not filtered by access). ptm left out of traversals at Luc's word. |
| 2026-12-23 | RS8 built: named queries, their answers equal to the Java service's character for character. Q22 added. |
| 2026-12-23 | RS7 built: the reading questions, equal answers from the two stores for who made a record, who has a grant, a reader and a stranger. Q21 added. |
| 2026-12-23 | RS10 built: the server; over HTTP, submissions and questions equal to the Java store's. Q24 added. |
| 2026-12-23 | RS11 built: the guide, followed on a new database; the install command; the Dockerfile (not built); T71 (now T76) and T72 filed; the final build, 448 Java and 57 Rust tests. Every stage is built: the merge awaits Luc. |
| 2026-12-23 | After RS11: a single record's transaction begins and ends in the messages of its savepoint: 0.70 ms a record down to 0.51 (the Java store: 0.54). |
| 2026-12-24 | After RS11: the server serves its paths under a prefix (`path_prefix`) and checks a bearer token itself (`bearer_*`); design §8.3, Q26 and Q27 added. |
| 2026-12-25 | The server fetches the keys of an issuer whose certificate is of a private authority (`bearer_ca`); Q28 added. |
| 2026-12-25 | A database that a change of templates left with former versions of an insert function is no longer refused at start: one of the versions must be the descriptor's. The message names the first difference only. |
| 2026-12-25 | The server answers `GET /explanation/template/{template}/{id}` by asking a program that the configuration names (`explainer`); design §8.4. |
| 2026-12-25 | Found by use with the page `form2.html` and with a role of few rights: no `DELETE` is needed any more for a unique value registered again; the limit of a search is taken as a text too; `GET /openapi.json`. What the page still offers that the server lacks: T83. In the Java service, a failed statement is no longer in the answer (T82). |
| 2026-12-26 | Sign-in by a browser, on by default, asked for by Luc: designed apart, with its own stages, [RUST-SIGNIN-DESIGN.md](RUST-SIGNIN-DESIGN.md) (T84), and built the same day; a real Keycloak was not tried. |
