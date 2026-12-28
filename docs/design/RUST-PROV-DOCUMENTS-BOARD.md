# PROV documents in Rust: implementation board

Status: **complete, 2026-12-25**: DR1 to DR11 are built, on the branch; not merged.
Design: [RUST-PROV-DOCUMENTS-DESIGN.md](RUST-PROV-DOCUMENTS-DESIGN.md) (sections are cited as §, questions as P).

## Rules

- **Branch.** The work is on `claude/rust-generation-idiom`, one commit or more per stage, each naming its stage (`DR1`, …). Merged and pushed on Luc's word only.
- **A stage is complete** when its "Done when" is met, its tests pass, the ordinary Maven build passes for the modules it touches, and this board says so, with what was not verified.
- **Nothing generated today changes**: the Java, Python, JavaScript and Rust written for the template library are compared before and after each change of the compiler. New files are the only difference.
- **Java does not change behaviour**, except for DR1.
- **The reference is Java**, run by the tests in the same time zone as Rust (UTC, then London), on the JDK of the build. A difference is corrected in Rust, or ruled by Luc; a test is never loosened to pass.
- **A question met on the way** is added to §12 of the design with a recommendation, and noted here. If it does not block, the work goes on with the recommendation.

## Stages

| | Stage | Needs | Size | Status |
|---|---|---|---|---|
| DR1 | Java: a copied statement keeps its attributes (T78) | P4 | S | ✅ 2026-12-25 |
| DR2 | The crate, the model and the factory | P1, P2 | M | ✅ 2026-12-25 |
| DR3 | The two serialisers, and Java's orders | DR2 | L | ✅ 2026-12-25 |
| DR4 | Merging | DR1, DR3 | M | ✅ 2026-12-25 |
| DR5 | The generated builder: one template, then the way is chosen | DR2, P6 | M | ✅ 2026-12-25 |
| DR6 | The generated builders of every template | DR3, DR5 | L | ✅ 2026-12-25 |
| DR7 | The service linked with the catalogue's crate: a record as a document | DR4, DR6 | L | ✅ 2026-12-25 |
| DR8 | The server: lists, one variable, live nodes | DR7, P8 | M | ✅ 2026-12-25 |
| DR9 | SVG, through Graphviz | DR4, DR7 | M | ✅ 2026-12-25 |
| DR10 | Comparison with the Java service over HTTP | DR8, DR9 | M | ✅ 2026-12-25 |
| DR11 | Documentation, packaging, final check | all | S | ✅ 2026-12-25 |
| DR12 | What a larger set of templates found | DR11 | S | ✅ 2026-12-25 |

Sizes compare the stages with each other (S, M, L); they are not durations.

```
DR1 ───────────────┐
DR2 ──► DR3 ──► DR4 ──► DR7 ──► DR8 ──► DR10 ──► DR11
  └───► DR5 ──► DR6 ────┘ └───► DR9 ────┘
```

After DR3 a document made by hand in Rust can be written. After DR6 a record of any compiled template can, as a library: the first aim. After DR9 the store answers all that the Java service does with the documents of records.

---

### DR1. Java: a copied statement keeps its attributes (§7, P4)

**What**: `ProvFactory.newStatement` copies labels, types, locations, roles, values and other attributes, for every kind of statement.

**Touches**: the Java module `prov-model`: `getAllAttributes` (the second `HasRole`), and the copying constructors that leave out labels.

**Tests**: one test over every kind of statement and attribute: the copy equals the original. It fails today. Expected files of `modules-core` that change are listed here, with the reason.

**Done when**: the test passes, and the tests of `modules-core` and `modules-services2` pass. T78 goes to `DONE.md`.

**Built 2026-12-25.** Every copying method takes all the attributes of its original. `CopiedStatementTest` covers every kind of statement that the factory copies, alone and through the merge, and fails on the code before.
No expected file changed. Pass: `prov-model` (627 tests), `prov-n`, `prov-jsonld`, `prov-dot`, `prov-interop`, `prov-template-compiler`, `service-templates-core`. **Not run**: the other modules that use the merge (summarisation, explanations).

### DR2. The crate, the model and the factory (§3)

**What**: `modules-rust/prov-model`, in the cargo workspace, with `libc` as its only dependency (`serde` and `serde_json` since DR5): qualified names, values, attributes, statements, bundles, documents, namespaces; the 22 methods of the factory;
the types of values (`getXsdType`); numbers in Java's notation; times (reading Java's accepted forms, writing milliseconds, in the zone of the machine); the context (source of identifiers, variables); typed errors.

**Touches**: `modules-rust/Cargo.toml`, the new crate.

**Tests**: names: equality without the prefix, escapes, unknown prefix. Prefix clashes. Doubles and floats against a reference file by Java, ties and limits included. Times: the 18 forms of §3.5 and random
ones, against a reference file by Java; in UTC, London, New York, Kolkata, Lord Howe and Dublin, near the changes of the clocks too. The substitution of variables, one undefined among them.

**Done when**: these pass, and the differences of §3.5 (before 1900, the year 0001, other editions of the tables) are stated in the crate's documentation.

**Built 2026-12-25.** Reference files by Java (`java/References.java`, kept in `tests/reference`), read by `cargo test` without Java: 1,200 numbers, 300 local names, 600 times and the odd forms in each of six zones.
With larger ones made for the occasion (`PROV_MODEL_REFERENCES`): 200,000 doubles and floats, and 50,000 local names, no difference; 100,000 times from the year 1 to 2500 in each zone, no difference in UTC, London, New York, Kolkata and Lord Howe, and three in Dublin,
all on 4 October 1925, where the two tables of time zones do not agree. The differences of §3.5 before 1900 and for the year 1 are gone: Java's rule was found and followed.
The crate states what remains. The three warnings of unused code go with DR3. **Not tested**: another system than macOS; other editions of the tables (Casablanca, §3.5).

### DR3. The two serialisers, and Java's orders (§5, §6)

**What**: the `jsonld` and `provn` modules; the emulation of `HashMap`, `HashSet` and `Hashtable`; `updateNamespaces`. The Java program that makes random documents, and writes them in the neutral form and in both formats.

**Touches**: the crate; `modules-rust/prov-model/java`; the Maven profile `rust`, to compile and run that program.

**Tests**: every kind of statement of §3.1, alone, then random documents with bundles, languages, special characters and prefix clashes: the same bytes, for at least 3,000 sets with a printed seed. Reference files
in the repository, read by `cargo test` without Java. A sample of Rust's files read back by the Java readers.

**Done when**: no file differs, for three seeds, on JDK 21 and on a later one.

**Built 2026-12-25.** `java/Documents.java` makes random sets of documents: every kind of statement and of value, bundles, names without prefix, prefixes that clash, and tables large enough to grow. The same bytes for every file:
1,000 sets for each of the seeds 1, 11, 12 and 13 (JDK 21, UTC), 1,000 on JDK 23 (UTC) and 1,000 on JDK 25 (London), two formats each; 12,000 files. A file of 40 small sets is in the repository, for `cargo test` without Java.
`mvn -Prust test` makes 300 new sets each time, prints their seed and compares them; run once, with the rest of the profile, all passing (JDK 23).
Java writes `null:…` for a datatype without prefix; Rust does the same. **Not done**: reading Rust's files back with the Java readers; as the bytes are Java's own, it would only test Java. It is done once in DR6, on the documents of the builders.

### DR4. Merging (§3.4)

**What**: the part of `IndexedDocument` that `constructDocument` uses: flattened bundles, statements united, relations with and without identifier.

**Touches**: the crate, and the Java program.

**Tests**: the random sets of DR3, merged: the same bytes. Sets made to collide: the same entity with other attributes, the same relation twice, the same identifier for two relations, the same prefix for two namespaces.

**Done when**: no file differs, with Java as corrected by DR1.

**Built 2026-12-25.** `merge`: the same bytes as Java for 1,000 random sets of each of the seeds 1, 22 and 23, for 3,000 sets of each of the seeds 21, 22 and 23 that name few things, and for 3,000 more with seeds taken by chance (JDK 21 in UTC, JDK 25 in London).
The sets that name few things found two rules that the prototype had missed: a membership compares all its entities, and a bare qualified alternate is equal to a known plain one, but not the other way round. The program now alternates both kinds of sets, in the repository's file and in the Maven profile.
5,000 records, 15,000 statements, are merged in 0.2 s (release build). Java is as corrected by DR1.

### DR5. The generated builder: one template, then the way is chosen (§4.2, P6)

**What**: the smaller PAST class for Rust, for `plead_transforming`, through the present emitter, in the generated crate; the setting that names where `prov-model` is.

**Touches**: `CompilerExpansionBuilder` (a second `SpecificationFile`, for Rust), `RustProjectGenerator`, and `Rust.java` only for what an annotation switches on.

**Tests**: the crate compiles without a warning; a catalogue without the setting gives the crate of today, byte for byte. Four records of `plead_transforming` give the same bytes as Java. What is generated today is unchanged.

**Done when**: that is so, and this board says which way is kept: **the emitter**, if its changes are switched on by annotations of the Rust class alone; **the dedicated writer** otherwise. The changes needed are listed here either way.

**Built 2026-12-25.** **The way kept is the dedicated writer** (`compiler/expansion/RustDocumentWriter.java`), over the same PAST statements: the trial of the general emitter (design, §4.2) asked for more than annotations could switch on:
absent values, ownership of the attributes, names of the template, errors, and a bundle that Java adds to its document before filling it. `Rust.java` keeps its output; four of its naming functions are now shared. A form of statement that the writer does not know stops the compilation.
New setting `rust_prov_model`, beside `rust_store_api`: where cargo finds `prov-model`. With it, the crate has `<Template>Document` beside each bean (`make`, `from_bean`, `from_values`), and `documents::CatalogueDocuments`; the four catalogues of the library have it. The trait `Documents` and its errors are in `prov-model`, which now depends on `serde` and `serde_json` too.
Since the writer does every template, the comparison was made for the library's 14 at once, and not for four records: `catalogue-tests/java/Builders.java` writes random records (full, empty, special characters, bad times, unknown prefixes) and Java's documents, alone and merged; Rust gives the same bytes for 24,732 documents of three seeds
(UTC, London, New York; JDK 21 and 25), and refuses the same 2,323 records. It is in the Maven profile `rust`, with new records each time.
Without the setting, the 1,604 files generated for the library are those of before, apart from times of generation and line numbers in comments; with it, only the new files, `Cargo.toml` and the `mod.rs` that lists them differ. The crates compile without a warning. Pass: `prov-model`, `prov-template-compiler` (334 tests), `prov-template-library`.
**Found on the way**: `serde_json` reads some doubles from JSON with another last digit, unless it is told to be exact. The store read recorded beans so; it is now exact, in the whole workspace.
**Not tested**: `from_bean`; the profile `rust` as a whole, which DR6 runs.

### DR6. The generated builders of every template (§4)

**What**: every form of statement that `StatementCompilerAction2` writes; `make`, `from_bean`, `from_values`; `CatalogueDocuments`; transient variables; templates whose names are given whole (*pg*) and escaped names; composites through their elements.

**Touches**: as DR5.

**Tests**: the 15 builders of the library, each with a full record, an empty one, special characters and random ones: the same bytes, alone and merged. Small templates written for the forms the library lacks
(conditional statements, specialisation, membership, invalidation, influence, qualified variants). A transient value appears in no file. The archetype's catalogue compiles.

**Done when**: no file differs, and every statement written by the compiler is in at least one test; those it omits silently are named in the guide.

**Built 2026-12-25.** The three templates of `catalogue-tests/forms` have the forms that the library lacks: every relation with identifier, attributes and time, the short forms, a condition, specialisation, alternate, membership (plain, qualified, one and several), influence; names given whole, escaped, or that Rust reserves;
the name of an attribute given by a variable; two transient variables. `mvn -Prust test` compiles them (Rust and Java), and compares them with the library's 14. For the seeds 5, 6 and 7: 29,185 documents with the same bytes, 3,072 records refused by both. `from_bean` and `from_values` give the same document; a transient value is in no file.
The whole profile `rust` passes (JDK 23).
**Read back by Java**, once, as DR3 asked: all the PROV-JSONLD files are read. PROV-N files are read unless a name has characters that PROV-N wants escaped (a space, `=`, a negative number as identifier): Java writes them so too, and the bytes are the same. `@escape` in the bindings is what avoids it.
**Found on the way**: Java's builder fails when the variable of a condition (`tmpl:if`) has no value (T79); Rust refuses the record, with a message. A plain `specializationOf` never reaches the builder: the compiler makes it a qualified one without identifier; `new_specialization_of` is thus tested by DR3 only.
The compiler has no `xsd:long`, `xsd:float` or `xsd:decimal` variable for any language (T70), so these are not tested here. **Not applicable**: the archetype has no catalogue of its own in this repository. A variable named `self` gives a bean that Rust refuses, as before this work.

### DR7. The service linked with the catalogue's crate: a record as a document (§8)

**What**: the trait `Documents`; `main` of `provstore-server` moved to a function `run`; the generated program (feature `server`), with the descriptor and the SQL of its crate; the zone in the log; `prov_api`; `GET /template/{template}/{id}.jsonld` and `.provn`.

**Touches**: `provstore-server`, `RustProjectGenerator`.

**Tests**: a simple record and a composite, by who may read them, by who may not, and by who may read a part. The generic program still answers 501. The present tests of the server, run on the linked program of *plead* too. A `descriptor` that names another catalogue: refused at the start. `install` without a file. A value that is not a time: a refusal that names the variable and not the value. The log holds no value.

**Done when**: these pass, and the present tests of the server pass unchanged but for the 501 of a program that has builders.

**Built 2026-12-25.** `provstore_server::run` is the whole program. The compiler writes `main.rs` in the crate under the feature `server` when the new setting `rust_store_server` names `provstore-server`: `plead_catalogue_server`, which installs and serves without a file, and refuses to start with the descriptor of another catalogue.
`GET /template/{template}/{id}.jsonld` and `.provn` (`provstore-server/src/documents.rs`). The generic program answers 501, as before.
**Compared with the Java store** (`catalogue-tests/tests/service.rs`): *plead*, *ptm* and *datatypes*, 88 records, five principals (a reader, two who made records, one who was granted a record and a composite with one of its elements, one who may read nothing), the two formats: the same bytes each time. The Java side is the service's own queries and `constructDocument`, without its web layer (DR10).
The tests of the server run twice: on the generic one, and in `catalogue-tests` on one that has the builders; the test of the program itself runs on `plead_catalogue_server`. `prov_api` and the zone (`Asia/Kolkata`) are tested on that program. A record that has no document is refused with 500, naming the variable; neither the answer nor the log holds the value.
**As in Java**: a document asked for one record is a merged one, so its bundles are flattened; a record that is not there, or not readable, is a document without statements, with 200. **Not as in Java**: a template that is not of the catalogue is 400, as for `.csv` (Java: 500).
**Not tested**: a value of the database that a real builder refuses: the store checks times when it records them. The test uses a builder of its own.

### DR8. The server: lists, one variable, live nodes (§8.1, P8)

**What**: `POST /templates.{ext}`; `GET /template/{template}/{id}/{variable}[.ext]`; `GET /live/{relation}/{id}[.ext]`; the choice by `Accept`.

**Touches**: `provstore-server`; the reading of several records in `provstore`, if one by one is too slow.

**Tests**: lists with an unknown template, a record twice, a record not readable, an empty list. A variable that is a node, that is not one, that does not exist. A live node with several records, none, and more than 30. An `Accept` of each type, of several, and of none that fits.

**Done when**: these pass.

**Built 2026-12-25.** `POST /templates.{ext}`, `GET /template/{template}/{id}/{variable}[.ext]`, `GET /live/{relation}/{id}[.ext]`, and the choice by `Accept`. The generated builders have a second function, `name`: the name that a variable gives to a node; so has the trait `Documents`.
**Compared with the Java store**, whose driver now has these questions: *plead*, *ptm* and *datatypes*, 358 records, three principals, every variable of every record, 13 nodes of each relation, lists of all the records, of some (one twice, one that is not there) and of none, the two formats: some 18,000 answers, the same bytes.
**Where Java fails (500)**, Rust answers: a variable without value is a document without statements; a variable that names no node, or does not exist, is 400; a variable of a composite is that of its elements (in Java it always fails). A template of a list that is not of the catalogue is 400.
Asked for in `Accept`: PROV-N, PROV-JSONLD, a drawing, HTML (a drawing), in that order whatever the client's preference, as Java; PROV-JSONLD when none fits, so there is never a 406.
**A live node is one that a record made**: a node that was only given as an input to records gives an empty document, as in Java, whose search looks in the table of the relation.
Records of a list are read one by one. **Not measured yet**: a long list (DR10). **Not tested**: which 30 records of more are taken; neither side says.

### DR9. SVG, through Graphviz (§5.3)

**What**: the module `dot` of `prov-model`: Java's plain layout, attribute boxes, clusters, and the `dot:*` attributes; in the server, running `dot`: standard input, a limit of time and of number, the settings, the look for the program at the start; `.svg` on every endpoint of DR7 and DR8.

**Touches**: `prov-model`, `provstore-server`, the Java program of DR3 (it writes `.dot` too).

**Tests**: the random sets of DR3 and DR4, with `dot:*` attributes added: the same bytes as Java's text. An SVG from the server is that of `dot` on that text. Without the program: 501 for SVG alone, the rest unchanged. A program that never ends is stopped, and answered 504;
more requests than the limit wait. A refused text (a control character): 500, and no value in the log. A client that leaves: no `dot` stays. Values with quotes, `<`, `&` and line breaks. The time of a composite of 5,000 elements.

**Done when**: no text differs, and no process is left behind by any test.

**Built 2026-12-25.** `prov_model::dot` writes the text, `provstore-server/src/drawing.rs` runs the program. Settings: `dot` (a path or a name; not said, the one of `PATH`; an empty text, no drawing), `dot_timeout` (30 s), `dot_at_once` (the number of processors). A server that is told of a program that is not there does not start; one that finds none says so in its log, and answers 501 for SVG alone.
**The text, compared with Java's**: 6,500 random sets of documents, alone and merged, a third of them with `dot:*` attributes; and 68,336 documents of the generated builders of 17 templates, in UTC and in London: the same bytes, or refused by both (a `dot:size` that is not a number, a name with an escape that is none). The builders' values showed that Java takes only certain escapes out of a name; the random documents now have such names.
**The drawing, over HTTP** (`catalogue-tests/tests/drawing.rs`): 79 drawings of *plead*, *ptm* and *datatypes*, by the four endpoints, are those of `dot` on Java's text. Quotes, `<`, `&`, line breaks and a backslash are drawn; a control character is refused with 500, and its value is not in the log.
**The program** (`provstore-server/tests/drawing.rs`, with stand-ins for it): one that never ends is stopped and waited for before the 504 is written; twelve drawings with a limit of two never run three at once; a text of 6 MB goes through both ways; one that fails is reported by its status and the line, not by its message.
**Time**: 50 records take 0.1 s, 500 take 1.9 s, and 5,000 take **328 s**, of which 2 s are not Graphviz's. With the default limit such a document is answered 504, and can be read as PROV-N or PROV-JSONLD. The Java service has no limit: it would draw for as long.
**A client that leaves** is not noticed while its answer is made: the drawing ends by itself, or at `dot_timeout`. What is tested is that no process stays when a drawing is given up inside the server.
**As in Java**: the size of an element of a summary is drawn as `(null)` (T80). Graphviz is told that it runs for a server (`SERVER_NAME`), so that it reads no file that a text names; the drawings are the same.
The Maven profile `rust` passes (JDK 23).
**Not tested**: another version of Graphviz than 14.1.5, or other fonts; `dot` on Linux (DR11).

### DR10. Comparison with the Java service over HTTP (§10)

**What**: the Java service and the Rust server on one throwaway database, asked the same questions.

**Tests**: for the catalogues *plead*, *ptm* and *datatypes*: records of every template, composites, the four endpoints, the three formats, several principals. Status, type and body are compared. The time of a composite of 5,000 elements in each.

**Done when**: no body differs, or each difference is ruled and stated in the design. Both servers use one Graphviz, and are run in UTC, then in London. (*pg*'s SQL does not install, as the store's board says: its builders are compared in DR6 only.)

**Built 2026-12-25.** `StoreServiceDriver` (tests of `service-templates-core`) runs the Java service itself on a port of the loopback interface, without Redis, MongoDB or login: the principal is in a header. `catalogue-tests/tests/java_service.rs` starts it and this server on one new database, has records made by both, and asks both the same questions.
**Compared**: status, type and body, for the 163 records of *plead*, 126 of *ptm* and 61 of *datatypes*, composites included; the four endpoints; the three formats; six principals (two that write, one that is granted a record, a reader, one that has nothing, and none). In UTC, then in London. **No document differs**: 1,299 different bodies among the answers that are the same, in each zone.
**Corrected here, as the comparison showed**: PROV-N now says its character set (`text/provenance-notation;charset=UTF-8`); the weights (`q`) of `Accept` count; a request that accepts none of the three formats is answered 406, where this server sent PROV-JSONLD.
**Differences that remain**, in the design (§8.1): in the answers to wrong requests, for a variable without value, and for an address with an extension whose format the client does not accept. The test knows them one by one and fails on any other.
**Time of a composite of 5,000 elements** (4.7 MB of PROV-JSONLD, 2.8 MB of PROV-N; three rounds, on a machine busy with other work, so an order of magnitude only): Java 2.2 to 5.8 s, this server 0.7 to 1.0 s, optimised. Without optimisation, as `cargo test` builds it, 5 to 8 s.
**Not compared**: the headers other than the type; drawings of long lists; two servers under load.

### DR11. Documentation, packaging, final check

**What**: the guide (`modules-rust/README.md`): the builders, the program of a catalogue and when to build it again, `prov_api`, the time zone, Graphviz, what is not covered. A `Dockerfile` for a catalogue's service, with Graphviz, fonts and `tzdata`. The store's design (Q8, §8.1) and T72 brought up to date.

**Tests**: the guide followed from an empty directory: from a catalogue to a server that answers a document. The image built, its size noted; in it, an SVG with text, and a time in another zone than UTC. The full tests of `modules-rust`, and the Maven build with and without the profile `rust`.

**Done when**: the guide works as written, and this board lists what was not verified.

**Built 2026-12-25.** The guide (`modules-rust/README.md`) has a chapter *Records as PROV documents*, the four settings, and what is not covered. `Dockerfile.catalogue` makes the image of a catalogue's service from its generated crate; the image of the generic program needed `prov-model`, and builds again. The store's design and T72 are brought up to date.
**The guide, followed** from an empty directory, with a new PostgreSQL cluster: its commands, taken from the file by a script, build the service of *plead*, install, record, read, and answer documents in the three formats; its Rust example compiles and writes its document.
**The image** (Alpine, 63 MB, Graphviz 12.2.1, arm64): with PostgreSQL in another container it installs, records, writes a July time of London as `+01:00`, and draws an SVG whose accented and Cyrillic text is there. It runs without privileges and stops at once.
**Corrected**: `prov-model` did not compile on Alpine (the crate `libc` lacks `getentropy` for musl). Its tests now pass there as well: the bytes of Java, and the times of the six zones of the reference files.
**The full tests**: 134 tests of Rust pass, none fails, and two are only run by others; the Maven build passes with the profile `rust`, and without it, with the tests of the modules of the model, the serialisers and the templates.
**Not verified**: the image on amd64; a drawing of Alpine's Graphviz beside one of Java's on the same machine; the service behind a real proxy or under many requests at once; templates of other repositories than this one.

### DR12. What a larger set of templates found

The code was tried on a catalogue of another repository: 194 templates (182 simple, 12 composite), the Java service and the Rust server on one database, in UTC.

**The same**: 2,538 records as PROV-JSONLD or PROV-N, and 664 drawings, have the same bytes; none differs. 74 of the templates had only records with made-up values.
**Not tried there**: lists of records, live nodes, one variable's node, access rights, another zone, the image.

**Corrected: the interfaces of a catalogue.** A configuration can declare `interfaces` that its beans implement. The beans were said in Rust to implement traits that nothing wrote, and their accessors did not type-check:
the crate did not compile. None of this repository's catalogues with Rust declares any. The traits are now written, with the accessors: a getter answers an `Option`, a setter takes one, `None` removing the value as null does in Java.
An interface that the configuration names and that exists only in Java (`java.io.Serializable`) has no trait. The beans keep their own accessors, whose setters take a value.
**Tested**: `catalogue-tests/forms` declares interfaces of each kind (variables, roles, both derived and declared, on full beans and beans of inputs); `typed.rs` uses beans of two templates through one trait.
The output of the library's catalogues is unchanged in Java, Python, JavaScript and Rust, but for the line numbers of the generator that it quotes, dates, and the order of two keys in the JSON schemas, which varies from run to run.
The full tests pass: 135 of Rust, and those of the Java modules of the model, the serialisers and the templates.

**Ruled by Luc 2026-12-25, and corrected**: a membership whose member is absent is left out in both languages, where Java failed and Rust wrote it without its member (T81, `DONE.md`); a record that the explainer cannot explain is answered 500, not 503 (Q29 of the store's design).

---

## History

| Date | |
|---|---|
| 2026-12-25 | DR12: tried on 194 templates of another repository, no document differs. The traits of a catalogue's interfaces are written, which its beans need to compile. T81 and Q29 filed, ruled and corrected. |
| 2026-12-25 | DR11 built: guide, image of a catalogue's service (63 MB), full tests. `prov-model` corrected for Alpine. The board is complete; what is not verified is said at DR11. |
| 2026-12-25 | DR10 built: the Java service and the Rust server, over HTTP on one database, give the same documents, in UTC and in London. The differences that remain are in answers to wrong requests and are listed in the design. |
| 2026-12-25 | DR9 built: SVG through Graphviz; its text has the bytes of Java, and a drawing has a limit of time. 5,000 records in one drawing take Graphviz five minutes. T80 filed. |
| 2026-12-25 | DR8 built: lists, one variable, live nodes; some 18,000 answers with the bytes of the Java store. |
| 2026-12-25 | DR7 built: the service of a catalogue is a program of its crate, and a record is a document, the same bytes as the Java store's. |
| 2026-12-25 | DR6 built: 17 templates, every form of statement, the same bytes; T79 filed for a condition without a value. |
| 2026-12-25 | DR5 built: the builders are written by a dedicated writer over the same PAST; 14 templates give Java's bytes. Doubles read from JSON are now exact, in the store too. |
| 2026-12-25 | DR4 built: merging. Sets of documents made to collide found two rules of Java that the prototype did not follow. |
| 2026-12-25 | DR3 built: PROV-JSONLD and PROV-N, the same bytes as Java for 12,000 files; the comparison is part of the Maven profile `rust`. |
| 2026-12-25 | DR2 built: the crate `prov-model`, with the model, the factory, numbers and times. Times before 1900, and before 1582, are now Java's too. |
| 2026-12-25 | Design accepted, with its other recommendations. DR1 built. |
| 2026-12-25, later | Luc ruled P2 (one new crate, `prov-model`), P3 (builders compiled in the generated crates and linked with the service), P5 (the time zone of the machine) and P7 (SVG with Graphviz). DR9 added, the later stages renumbered. The prototype gives Java's Graphviz text, and Java's times in the machine's zone (§3.5). |
| 2026-12-25 | Design and board proposed. A throwaway prototype gives Java's bytes for documents, merges and the 15 builders of the library (§11 of the design). T78 filed. |
