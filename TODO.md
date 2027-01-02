# ProvToolbox TODO — Outstanding Work

> **🔢 LAST ALLOCATED TASK NUMBER: T96** — the highest task id ever assigned (whether still open here or retired to
> `DONE.md`). **When allocating a new task, take the NEXT number (T97) and bump this line.** Do NOT reuse a number
> freed by retirement. T22–T25 were placeholders never filled (removed 2026-10-16); their numbers stay taken.
>
> Completed tasks are in `DONE.md`. Paths are relative to the repository root unless stated.
> Restructured 2026-10-16 on the pattern of nextgen's `ODOO-TODO.md`: an index of one-line rows, the narrative in
> each task's section. Priorities other than T28 and T26 were not set before; they are listed ⬜ BACKLOG until ruled.

---

## Task Index

When a task is selected and completed: (1) remove it from this index, (2) move the task
section to `DONE.md` with a completion date, and add it to `DONE.md`'s index.

**Index format — one short sentence per task, narrative in the body.** Each row in this index is a
title / brief one-line summary *only*. ALL narrative — diagnosis, findings, design, evidence,
attempt history — belongs in the task's `###` section under `## Tasks` below, never in the index row.

| # | Task | Priority | Category | Section |
|---|---|---|---|---|
| T96 | Traversals rooted at several rows: the roots functions take one template and one property, so the elements of a composite cannot be one root when they differ in template (T95) or when several of their outputs are wanted. A generic solution. | ⬜ BACKLOG | Service / Store | [T96 section](#-t96-traversals-rooted-at-rows-of-several-templates-and-properties) |
| T95 | Heterogeneous composite templates: a composite whose elements are records of several simple templates, with output variables shared across them. Designed, with a board; nothing built. | ⬜ BACKLOG | Template compiler / Store | [T95 section](#-t95-heterogeneous-composite-templates) |
| T92 | A principal who registers a `@unique` value again with a new submission key is answered, but the key is not kept, in either store. Not to be built without a strong justification. | ⬜ BACKLOG | Service / Store | [T92 section](#-t92-the-submission-key-of-a-unique-value-registered-again) |
| T84 | The Rust server signs people in with a browser, through an OpenID Connect issuer; on by default. Built; a real Keycloak is still to be tried. | 🟡 IN PROGRESS | Store / Rust, Security | [T84 section](#-t84-browser-sign-in-in-the-rust-server) |
| T83 | The page `forms.html` offers what the Rust server does not have: CSV, and the tabs Navigator, Slicer, Activity and Instantiater. | ⬜ BACKLOG | Store / Rust, JavaScript | [T83 section](#-t83-the-page-formshtml-on-the-rust-server) |
| T80 | The drawing of a summary shows "(null)" beside the name of an element instead of its size. | ⬜ BACKLOG | Drawing | [T80 section](#-t80-the-size-of-an-element-of-a-summary) |
| T79 | A generated builder of documents fails with a NullPointerException when the variable of a condition (`tmpl:if`) has no value. | ⬜ BACKLOG | Template compiler | [T79 section](#-t79-a-condition-without-a-value) |
| T77 | What T73 left for a `@unique` value registered again: the row of `record_index` is added then removed (two statements), two registrations at the same moment without a transaction can each keep a row, and no migration removes the rows of earlier registrations. | ⬜ BACKLOG | Service / Store | [T77 section](#-t77-what-t73-left-a-unique-value-registered-again) |
| T75 | A named reading that declares temporary tables (T74) runs in a transaction that may write: it is rolled back, but a rollback does not undo everything (sequences, locks held meanwhile). Give such a reading the protection of the others. | 🟡 LOW (left for now, 2026-12-24) | Store / Rust | [T75 section](#-t75-the-protection-of-a-reading-that-declares-temporary-tables) |
| T72 | The provenance store in Rust (`modules-rust`): built to its board, on its branch; what is left before and after its merge. | ⬜ BACKLOG | Store / Rust | [T72 section](#-t72-the-provenance-store-in-rust-what-is-left) |
| T70 | The page tests of the archetype (T53) cover only string, int, double, boolean and dateTime: test, and where needed support, the other types the compiler declares (long, float, decimal, date, json). | ⬜ BACKLOG | Template compiler / Archetype / Tests | [T70 section](#-t70-the-other-data-types-in-the-page-tests) |
| T67 | What T53 left: the compiler's own JavaScript writes a float as `16`, not `16.0`, in the CSV. | ⬜ BACKLOG | Template compiler / JavaScript | [T67 section](#-t67-what-t53-left-numbers) |
| T66 | The service for a one-template catalogue made with the plugin's goals stores a record but none of its relations (text identifiers written without quotes in SQL), and its Browser tab calls `search_records_for_<relation>`, which the catalogue's SQL does not define. | 🟡 MEDIUM | Service / SQL | [T66 section](#-t66-a-one-template-catalogues-service-stores-no-relations-and-its-browser-tab-fails) |
| T65 | A JSON submission with records of several templates stores them all as records of the first one's template, or fails. | 🔴 HIGH | Service / Integrity | [T65 section](#-t65-a-json-submission-with-several-templates-stores-all-its-records-under-the-first-one) |
| T64 | Text from a request (the relation of `live/...`, `template/.../last`, `templates/records`, and the user's name) went into SQL as it was, so a request could change the query. | 🔴 HIGH | Service / Security | [T64 section](#-t64-text-from-a-request-could-change-an-sql-query) |
| T63 | Some classes generated in Python still cannot be imported or fail when used, and the generated JavaScript enactors use bare names; left open by T50. | ⬜ BACKLOG | Template compiler / Python, JavaScript | [T63 section](#-t63-what-t50-left-in-the-generated-python-and-javascript) |
| T68 | pac4j 6.7.1 instead of 5.7.11, with tests of the logins; merged 2026-12-22. | 🟡 MEDIUM | Service / Security | [T68 section](#-t68-pac4j-6) |
| T69 | ProvToolbox needs Java 21 instead of 17; merged 2026-12-22. | 🟡 MEDIUM | Build | [T69 section](#-t69-java-21) |
| T62 | The service signs the receipt of each record (`PROV-Signature`), so that it cannot deny having stored it; what remains is the archetype's Docker files, and where the public key is published. | 🟡 MEDIUM | Service / Integrity | [T62 section](#-t62-signed-receipts-for-the-records-submitted) |
| T61 | Explanations asked for as `text/html` come back as plain text: the template service drops the HTML option, so the plans' markup for identifiers is never produced. | 🟡 MEDIUM | Service / Explanations | [T61 section](#-t61-explanations-in-html-are-plain-text) |
| T60 | The hash of a record is that of its CSV line, but text is escaped only for variables marked `@escape`, and an empty text is written as a missing one, so two different records can share a line and a hash. | 🟡 MEDIUM | Service / Integrity | [T60 section](#-t60-two-different-records-can-have-the-same-csv-line-and-so-the-same-hash) |
| T59 | The service keeps the hash and `Location` of a submission per thread and never clears them, so a repeated submission can return those of an earlier request; a request with several records returns only the last hash. | 🟡 MEDIUM | Service / Integrity | [T59 section](#-t59-the-receipt-of-a-submission-can-carry-the-hash-and-location-of-an-earlier-request) |
| T58 | The service returns a hash with each record (`PROV-Hash`), but ProvToolbox gives a client nothing to keep those hashes, nor to check its records against them later. | ⬜ BACKLOG | Service / Integrity / Clients | [T58 section](#-t58-clients-have-no-support-for-keeping-and-checking-the-hashes-they-receive) |
| T57 | A service with explanations but no lexicon at `XPLAIN_LEXICON` starts without a warning, and each explanation request then fails with a NullPointerException (500). | ⬜ BACKLOG | Service / Explanations | [T57 section](#-t57-without-a-lexicon-every-explanation-fails-with-a-nullpointerexception) |
| T56 | Forward, the navigator starts from an input variable of a record: from `file_init` 1, which has outputs only, it draws one box, while `forward_traversal_star` from the same output finds eight connections. | 🟡 MEDIUM | Service / Navigator | [T56 section](#-t56-the-navigator-cannot-go-forward-from-a-records-output) |
| T55 | `SecurityConfigFactory.build` sets `javax.net.ssl.keyStore`, `trustStore` and their passwords to a file on one development machine, with its password in the source, for every service with a security configuration. | 🔴 HIGH | Service / Security | [T55 section](#-t55-securityconfigfactory-sets-the-jvms-key-store-and-trust-store-to-a-path-and-password-of-one-machine) |
| T54 | `CompilerScript.generateScript` uses `script_dir` and `script` without checking them, so a catalogue configuration without them fails with a NullPointerException. | ⬜ BACKLOG | Template compiler | [T54 section](#-t54-the-catalogue-compiler-throws-a-nullpointerexception-when-script-or-script_dir-is-missing) |
| T53 | `forms.html` of the archetype needs JavaScript made by JSweet, which a catalogue made with `compile-catalogue` and `prepare-webjar` does not have (`org is not defined`); `form2.html` (archetype and `service-templates`; works with prov-template-library and the book's fs catalogue) and the compiler's own JavaScript, built on the branch `claude/t53-past-javascript-9595a1`, to be merged. | 🟡 MEDIUM | Archetype / Catalogue | [T53 section](#-t53-the-archetypes-page-needs-javascript-that-a-custom-catalogue-does-not-provide) |
| T52 | With a catalogue whose templates have no input-output connections (one template, for instance), the service writes `INSERT INTO backward_dispatch ... VALUES` with no rows, and fails at start with a syntax error. | 🟡 MEDIUM | Service / SQL | [T52 section](#-t52-the-service-fails-to-start-when-the-catalogue-has-no-dispatch-rows) |
| T51 | `IndexedDocument.add` compares a new relation with every relation already indexed on the same entity, activity or agent, one by one with `equals`, so `provconvert -log2prov` takes 1.3 s for 1,000 runs and over 70 s for 10,000. | 🟡 MEDIUM | Core / prov-model | [T51 section](#-t51-indexeddocumentadd-takes-time-quadratic-in-the-number-of-relations-that-share-a-node) |
| T49 | Structured values in the flow approach: `xsd:decimal`, `xsd:date` as a date, records declared once in the catalogue, and a record or a list of records as an in-JSON value, typed in the typed bean, the request and the reply. | 🟡 MEDIUM | Template compiler / Flow | [T49 section](#-t49-structured-values-decimals-dates-records-and-lists) |
| T48 | The python tests of `prov-template-library` (`test.py`, `test2.py`) fail, with the original compiler and with this one: the Python emitter writes Java's static calls literally (`int.valueOf(...)`, 205 times in the library's generated Python, `str.concat`, `str.valueOf`, `float.valueOf`), and the tests are stale (a commented-out `Logger` import; `processorConverter`, which the overloading rename gives other names). Nothing runs them (the pom's `python.test` is commented out). The compiler module's two python tests also have a stale import in one. | ⬜ BACKLOG | Template compiler / Python / Tests | [T48 section](#-t48-the-python-tests-of-the-template-library-fail) |
| T41 | The `flow` entry of T36 expresses one request that makes one record on a previous record of the same template. Extend it: a flow with nothing that stood, a stood record made by another template, and several records in one flow; and the compiler findings of the first application. | ⬜ BACKLOG | Template compiler / Flow | [T41 section](#-t41-the-flow-entry-expresses-more-requests) |
| T36 | `@inJson` declares the values a template keeps inside a JSON text variable, and a `subtype` of a template gets a typed bean generated from PAST for each target language; the Turtle says how each subtype relates to its general template. | ⬜ BACKLOG | Template compiler | [T36 section](#-t36-injson-values-and-template-subtypes) |
| T30 | ttf execution: the `dot` runs left after T29 — one run per layout for the png and svg of a document; `validate-ttf` one `ajv` run per batch; `dot`'s stderr drained. | ⬜ BACKLOG | Template / Build | [T30 section](#-t30-ttf-execution-one-dot-run-per-layout) |
| T28 | The Browser tab checks every listed record's hash at once — with ~2,000 records the browser drops ~400 checks and rows on screen can show no verdict. | 🟡 MEDIUM | Service / Dashboard | [T28 section](#-t28-the-browser-tab-checks-every-records-hash-at-once) |
| T26 | log2prov cannot read composite template records (null builder slots in the generated Init, FQN vs name key, literal `\n` between the composite's records). | 🟡 MEDIUM | Template compiler / log2prov | [T26 section](#-t26-log2prov-cannot-read-composite-template-records) |
| T21 | Accept bindings files in yaml format: schema validation, a `-bindingsformat` option, the service instantiation page, the book's chapter 5. | ⬜ BACKLOG | Templates / Bindings | [T21 section](#-t21-bindings-files-in-yaml-format) |
| T2 | template-compiler: `TableConfigurator` generic per method rather than per class, removing unnecessary casts. | ⬜ BACKLOG | Template compiler | [T2 section](#-t2-tableconfigurator-generic-per-method) |
| T3 | `script.sh` in prov-template-compiler points to the proper library. | ⬜ BACKLOG | Template compiler / Build | [T3 section](#-t3-scriptsh-points-to-the-proper-library) |
| T4 | No delegation inserted when delegate/responsible are empty. | ⬜ BACKLOG | Template service / Store | [T4 section](#-t4-no-delegation-without-delegate-and-responsible) |
| T5 | `PC1FullTest.java` in prov-dot no longer works. | ⬜ BACKLOG | prov-dot / Tests | [T5 section](#-t5-pc1fulltest-in-prov-dot) |
| T6 | Upgrade the Scala version. | ⬜ BACKLOG | Build | [T6 section](#-t6-upgrade-scala) |
| T7 | `templateIT` fails when the service uses Mongo. | ⬜ BACKLOG | Template service / Tests | [T7 section](#-t7-templateit-fails-with-mongo) |
| T8 | DeleteJob/Redis: template expansion fails to clear one of the provn files (the original template). | ⬜ BACKLOG | Service / Storage | [T8 section](#-t8-deletejob-and-redis) |

---

## Tasks

### 🟡 T69: Java 21

**Priority**: 🟡 MEDIUM.  **Category**: Build.  **Filed 2026-12-22** (Luc).

**Built 2026-12-22** on the branch `pac4j-6`. The version is the property `java.release` of the root `pom.xml`, for Java, Scala
(`scala3.release`) and Javadoc; it was 17. `prov-jsweet-candy-java` and `-js` stay on 11, for JSweet. Also: the service of the archetype
(16 before) and the image of `docker-service-metrics`, which had a JDK 17.

**Checked**: a full build with JDK 25 beside the same code built for Java 17 gives the same results in every module: 3641 unit tests
(1 skipped, which needs a database) and the integration tests of the services, 335, no failures. On JDK 21 itself: the tests of
prov-model, prov-jsonld and prov-n, `provconvert`, and the archetype's service, built and with a record submitted. The three Docker
images start.

**Noticed, not changed**: `StorageTest` (service-templates, and the archetype's copy) is a unit test that inserts 5 records in
`jdbc:postgresql://localhost:5432/templates` at every build, and fails where there is no such database. No integration test of
service-metrics is run (its `TranslateIT` has 0 tests).

**Then**: pac4j 7, when it is on Maven Central. The posts of the blog say "Java 17 or later"; told to the blog's session.

---

### 🟡 T68: pac4j 6

**Priority**: 🟡 MEDIUM.  **Category**: Service / Security.  **Filed 2026-12-22** (Luc: upgrade to a more recent pac4j, with
tests; T64 in the first commits of the branch, a number that another task has).

**Built 2026-12-22** on the branch `pac4j-6`: pac4j 6.7.1 and `jakartaee-pac4j` 8.0.4. Not 7.x, which needs Java 21 (T69)
and is not on Maven Central yet.

- *Code*: `Authenticator` and `AuthorizationGenerator` take a `CallContext`. Configuration files and `web.xml` are unchanged.
- *Tests*, first written against 5.7.11: `KeycloakLoginTest`, `BearerTokenTest`, `GitHubLoginTest`, `KeycloakStartsLaterTest` run the
  filters, configured as in `web.xml`, in a Tomcat 11, with a Keycloak and a GitHub imitated by `FakeProviders`.
- *The GitHub login sends a `state`*: it did not, so a callback was accepted in a browser that had not asked for it.
- *Spring Boot 2.7 and Netty are no longer test dependencies* of `service-templates` and of the archetype. They decided the versions of
  libraries in the **production** war of a generated service (`nimbus-jose-jwt` 9.22, `oauth2-oidc-sdk` 9.35), with pac4j 5 too: a
  service generated before has to remove them from its pom, or be generated again. `ServiceInvoker` uses the JDK's HTTP client.
- *Changed by pac4j*: a token is accepted up to 60 s after it expires (clock skew), and refused before its `nbf`; the roles of a
  Keycloak access token are read only if it has an audience (ordinary users have `account`). No `web.xml` of ours checks these roles.

*Tried* on a service generated from the archetype, with Keycloak 26.0 and PostgreSQL: browser login, session, submission, receipts that
name the user, bearer tokens, refusals.

**Not done.** GitHub itself (it needs an account).

---

### 🟡 T75: The protection of a reading that declares temporary tables

**Priority**: 🟡 LOW (left for now).  **Category**: Store / Rust.  **Filed 2026-12-23**, with the ruling of T74.

**Ruled 2026-12-24: left for now.** The declaration and the rollback stay the protection (way 3), until the ticket is taken up
again; the ways below and the question for the Java service remain open.

A named reading of the Rust store is run in a read-only transaction, so that a file of the query path cannot change the store.
Since T74, a reading that declares `-- @temporary-tables` is run in a transaction that may write, because PostgreSQL has no
transaction that allows temporary tables only. It is rolled back at its end, so no row that it writes stays. What the
declaration gives up all the same:
- **What a rollback does not undo**: a sequence that the reading advances (`nextval`, `setval`), and anything a function does
  outside the transaction (a `dblink`, a file written by a privileged function).
- **Locks**: a reading that writes takes the locks of a write, and holds them until its end; other submissions wait meanwhile.
- **The declaration is the query file's own**: whoever can add a file to the query path can declare it. The query path is the
  operator's, so this is the operator's trust in its files, as in the Java service, where every query may write and commit.

**Ways.**
1. A database role for the readings, with `SELECT` and `TEMPORARY` only: the declared readings run under it (`SET LOCAL ROLE`),
   and PostgreSQL refuses any other write. It needs the role in the installation, and the functions that the readings call
   not to be `SECURITY DEFINER` with more rights.
2. The catalogue's functions build their result without temporary tables (arrays, `WITH` queries, or ordinary tables filled
   where the data changes): then no reading needs the declaration. This is for the catalogue's author, not for the store.
3. Leave it: the declaration is explicit, and the rollback is the protection.

**Also to rule**: whether the Java service should run its named queries read only too, with the same declaration, so that the
two stores refuse the same files.

**DoD.** As ruled; with (1), a test: a declared reading that inserts in an ordinary table is refused by PostgreSQL.

---

### ⬜ T96: Traversals rooted at rows of several templates and properties

**Priority**: ⬜ BACKLOG.  **Category**: Service / Store.  **Filed 2027-01-02**, from question H12 of the design of T95, on Luc's
ruling: a generic solution, in a ticket of its own.

`backwardtraversal_star_roots` and `forward_traversal_star_roots` (`TemplateQuery`, and the files of
`service-templates-core/src/main/sql/traversal/`, which the Rust store embeds) take an array of identifiers with **one** template
and **one** property. The rows are walked as one root: an ancestor that several of them share is expanded once.

- *Today's composite*: its elements are of one template, so one call covers them, for one property. Its elements have several
  outputs: for two of them, two calls.
- *A heterogeneous composite (T95)*: its elements are rows of several templates, whose shared outputs have several names. One call
  per element type, and the union of the edges: the same edges, a shared ancestor being expanded once per call.
- In this repository the roots functions are called with one row only; both stores refuse a traversal that starts from a composite.

**To decide**: the shape of a generic root (three arrays: identifiers, templates, properties; or a composite and its linker, read
by the function), and whether the stores then accept a traversal that starts from a composite. **Not read**: how applications call
these functions with several rows. Design of T95, §8.5.

### ⬜ T95: Heterogeneous composite templates

**Priority**: ⬜ BACKLOG, until Luc rules on the design.  **Category**: Template compiler / Store.  **Filed 2027-01-01**.

A composite template holds records of one simple template, which share some output variables: statically, by the `sharing` of
its declaration, and at run time by the markers (negative numbers) its elements give. T95 is a composite whose elements are records of **several**
simple templates: its declaration names the templates allowed, and which output variables of which templates are shared.

- Design: `docs/design/HETEROGENEOUS-COMPOSITES-DESIGN.md`, with three examples on the `plead` templates and the drawings of the
  templates that result. Its questions for Luc are H1 to H12 (§12).
- Board: `docs/design/HETEROGENEOUS-COMPOSITES-BOARD.md`, stages HC1 to HC12.
- Branch: `claude/heterogeneous-composites`.

**Nothing is built.** Ruled on 2027-01-02: H1 to H10 and H12 (design §12.1). Open: H11 and H13 (how `feeding` says that an input holds a marker). H12 became T96;
a ticket for H6 is filed when the implementation ends. The design also gives a message to a defect noted under
T53: a composite that lists an input in `sharing` has SQL that does not load (its check C3, stage HC1).

### ⬜ T92: The submission key of a unique value registered again

**Priority**: ⬜ BACKLOG; ruled 2026-12-28: for later, and **not to be built without a strong justification** (see *Build it
when*).  **Category**: Service / Store.  **Filed 2026-12-28**.

**The case.** A principal registers a `@unique` value with the key K1, then the same value with a new key K2. Both stores
answer with the first record, which is right, and neither keeps K2: the principal has a row of `record_index` already, with K1.
In the same way, a principal whose first registration had no key has none kept for the later ones. Another principal is not
concerned: they get a row of their own, which holds their key. Templates without a unique variable are not concerned.

- Java: `TemplateQuery.registeredAgain` deletes the row just added, and its key with it.
- Rust: `insert_unique` (`modules-rust/provstore/src/store.rs`) adds a row only when the principal has none.

The ruling of 2026-12-23, one row of `record_index` for each distinct principal (T73; Q25 of the design of the Rust store),
stands. It was made for registrations without a key; what becomes of a new key was not considered.

**For it**, strongest first (1 and 2 by reading the code, not by running it):
1. A key that was answered 200 is not remembered, so it does not protect: sent again with another value, it makes a new record,
   where a used key is answered with the record that has it, or refused. Nothing tells the client.
2. A client that looks for K2 among the keys held does not find it, though its registration was accepted. It cannot rely on this
   after a crash.
3. The Java service of 2.6.0 kept the key. T73 (2.6.1) dropped it as a side effect, not by a decision.

**Against it.** No harm was seen in use. A client's test on the Rust store, reported and not run here, had 14 of 10,747 writes
sent again after restarts: each was answered with the first record, nothing was duplicated or refused. A client can take the
answer, which carries the record's identifier, as proof, or look for the value instead of the key.

**Build it when** one of these is shown:
- a client meets case 1 for real;
- a client has to rely on the store's answer about a key, and cannot look for the value;
- the tables of existing stores are being changed anyway, so that one more costs little.

The first step is then a failing test of case 1 on both stores. The conformance test
`a_unique_value_registered_again_makes_the_same_rows_in_both_stores` sends a new key for a value already registered, but does not
check whether it is kept.

**Proposal**, for both stores together, so that they stay alike: `record_index` as it is, and a table of the further keys
(`submission_key` as primary key, `key`, `table_name`, `principal`, `created_at`), written when a registration with a key keeps no
row of `record_index`.
- Rust: `insert_unique` writes it; its check of a used key and `replay` read both tables; the check of the installation knows it.
- Java: `registeredAgain` moves the key of the row it deletes, in the same statement; `recoverBySubmissionKey` reads both tables.
  A submission with a key needs a look-up before its insert, as only the unique index of `record_index` reveals a used key today;
  only catalogues with a unique variable need it.

**Costs.** A table to add to every existing store before the new version runs, on which the server's role may `SELECT` and
`INSERT`; one more write for such a registration; one more read for a submission with a key, in Java. The generated insert
statements do not change. A client that reads `record_index.submission_key` by its own query has to read the new table too.

**Limits, to settle in the design.**
- No unique index spans two tables: one key sent at the same moment for two records could be kept in both. A lock on the key
  closes this, for one more statement.
- The Rust store's replay compares the values sent with those of the first record. K2 sent again with the very values it had the
  first time would be reported as differing, if those were not the first record's.
- The keys already dropped cannot be recovered; one is kept when its client sends it again.

**DoD.** One of the three conditions is shown and written here; both stores keep the key, with a test of case 1 on each; or the
ticket is ruled out.

---

### 🟡 T84: Browser sign-in in the Rust server

**Priority**: 🟡 IN PROGRESS (design approved 2026-12-26).  **Category**: Store / Rust, Security.  **Filed 2026-12-26**, asked for by Luc.

The server checks bearer tokens only, so a person with a browser cannot use `form2.html` on a secured store. It is to sign people in itself, without a
proxy, and by default ("By default server should have signin on"): a server without any check of who asks must then be asked for explicitly.

Design, rulings S1–S8 and stages SI1–SI6: `docs/design/RUST-SIGNIN-DESIGN.md`. **Built 2026-12-26**; §9.1 says what was tested and what was not. **Left**: a trial with a
real Keycloak, in a container.

**DoD.** The stages of the design, each with its tests; the guide says how to set up the client at the issuer, and what existing set-ups have to add.

---

### ⬜ T83: The page forms.html on the Rust server

**Priority**: ⬜ BACKLOG (not ruled).  **Category**: Store / Rust, JavaScript.  **Filed 2026-12-25**, from a trial of the page with the Rust
server. The search of its Browser and its API tab were corrected then (the limit as a text, `openapi.json`). Left:

- "Submit (csv)" is answered 415, and "Receive: CSV" 400: the server records JSON only (Q9 of the store's design, "CSV later").
- Navigator, Slicer, Activity and Instantiater ask for addresses that the server does not have (404). The server's own
  traversals (`/traversal/…`) answer JSON, not the drawings that Navigator and Slicer show.
- In the table of the Browser, the links to a record (its drawing, its hash) and the check of its hash name the template by its table (`plead_transforming`), which is what a
  search answers; the addresses take the full name (`org.….PleadTransforming`): the Rust server answers 400, and the hash is shown with a red cross though it is
  right (seen 2026-12-26, T84). By its code (`querySimple`: a name without a dot is refused) the Java service does the same; not run there. A composite is named in full, and is not affected.
- `TemplateManager.js` takes `$('form')`, every form of the page, where it means that of the Composer: by its code, choosing a template empties the form of the tab
  Instantiate too (found 2026-12-26, T84; that tab not tried). `forms.html` and the pages of the compiler's demo use the same script.

To rule: whether the page hides what its server lacks (the server's `openapi.json` says what it has), or the server gains it.

**DoD.** On the Rust server, the page offers nothing that is refused.

---

### ⬜ T80: The size of an element of a summary

**Priority**: ⬜ BACKLOG.  **Category**: Drawing.  **Filed 2026-12-25** (found by the comparison of the Rust and Java drawings, DR9).

`ProvViz.displaySize` adds the value of the attribute `sum:size` to the label of an element, for summaries. It reads `getConvertedValue()`, which is null until
`convertValueToObject` or `setValueFromObject` has been called on the attribute, and `ProvFactory.newAttribute` calls neither: the label is then `e1 (null)`. `getValue()` would do.
The Rust crate `prov-model` writes `(null)` as well, to agree with Java (`prov_model::dot`): change both together. Documents read from a file were not looked at.

### ⬜ T79: A condition without a value

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler.  **Filed 2026-12-25** (found by the comparison of the Rust and Java builders, DR6).

A statement of a template can depend on a variable: `wasInvalidatedBy(var:a, var:b, -, [tmpl:if = 'var:spoiled'])`. The Java builder writes `if (toBoolean(spoiled) && a!=null)`, and
`FileBuilder.toBoolean` answers `null` for an absent value, so the condition throws a NullPointerException and the record has no document, even when the variable is optional.
The likely fix is one word: `toBoolean` answers `false`, as its comment suggests. The Rust builders refuse such a record too, to agree with Java (`prov_model::documents::is_true`): change both together.
The templates of `modules-rust/catalogue-tests/forms` have the case.

### ⬜ T77: What T73 left: a unique value registered again

**Priority**: ⬜ BACKLOG (not ruled).  **Category**: Service / Store.  **Filed 2026-12-24**, at the retirement of T73 (`DONE.md`):
since T73, a `@unique` value registered again keeps one row of `record_index` for each principal, in the Java service
(`TemplateQuery.registeredAgain`) and in the Rust store alike. Three things were left.

- The row is added by the generated insert statement and removed after: two statements. To do it in one, the generated
  statement (`CompilerQueryInvokerWithPrincipal.insertAccessControlSimple`) would insert the row only when the principal has
  none; it then has to answer the identifier without the row, and it changes the generated code of every catalogue. Not done
  for that reason. *In the Rust store, done 2026-12-25*: the row is added only when the principal has none, so that the
  server's role needs no `DELETE`. The Java service is as it was, and its role needs it.
- Two registrations of a new value by one principal at the same moment, on a service without transactions around a
  submission, could each keep its row. With a transaction for each submission the second waits for the first.
- Rows left by earlier registrations in a store in use are removed, for a principal, at that principal's next registration of
  the value; their hash is then rewritten with the record's. No migration is written for the others.

**DoD.** Each of the three is done or ruled out.

---

### ⬜ T72: The provenance store in Rust: what is left

**Priority**: ⬜ BACKLOG (not yet ruled).  **Category**: Store / Rust.  **Filed 2026-12-23**.

`modules-rust` (branch `claude/rust-provenance-store`; guide: `modules-rust/README.md`; design and board:
`docs/design/RUST-PROVENANCE-STORE-DESIGN.md`, `RUST-PROVENANCE-STORE-BOARD.md`) is a store for the records of compiled
templates on the Java service's own database, as a library and as a server, compared with the Java store answer by answer.
Stages RS1 to RS11 of the board are built.

**Left.**
- The rulings asked in the design's §13: Q14 to Q24. Two are faults of the Java service: Q17 (text identifiers unquoted in the
  SQL of relations: the cause of T66's first fault) and Q23 (T76, done).
- What was ruled "later": CSV submissions (Q9), signed receipts (Q10), authentication (Q12).
- ~~The export of a record as PROV (Q8)~~ and ~~`GET /live/{relation}/{id}`~~: built 2026-12-25, `docs/design/RUST-PROV-DOCUMENTS-DESIGN.md` and its board.
- `GET /catalogue/backward-dispatch`, which the server does not offer.
- What the board lists as not verified: the Java service's web layer was run beside the server for documents only (stage DR10); no measure under many requests at once; *pg* (its catalogue's SQL does not install).

**DoD.** Each line above ruled, and built or dropped.
### ⬜ T70: The other data types in the page tests

**Priority**: ⬜ BACKLOG (not yet ruled).  **Category**: Template compiler / Archetype / Tests.  **Filed 2026-12-23**, by T53, at Luc's request.

The test catalogue of the archetype's page tests (T53) starts with the five types a template can store today: `xsd:string`,
`xsd:int`, `xsd:double` (with `@sql.type: "double precision"`), `xsd:boolean` and `xsd:dateTime`. The compiler also maps
`xsd:long` (Long), `xsd:float` (Float), `xsd:decimal` and `xsd:date` (their text, T49) and `json` (`CompilerUtil.getClassForType`),
but the SQL side does not: `CompilerTypeConverter.convertToMethod` knows `string`, `int`/`integer`, `double precision`,
`timestamptz` and `boolean` only, so a template with `xsd:float` fails to compile ("Unexpected value: Float", found by T53).

**Fix (proposed).** For each of long, float, decimal, date and json: its SQL type and getter in `CompilerTypeConverter`
(`bigint`/`getObject`, `real`, `numeric`, `date`, `jsonb`...), its reading in the converters (a number given as text or not,
T53/T67), then a template of each in the test catalogue and its cases in the page tests (Composer, CSV, JSON, hash,
Browser, Navigator, Slicer).

**DoD.** The test catalogue has a variable of every type `getClassForType` declares, and the page tests pass with them.

---

### ⬜ T67: What T53 left: numbers

**Priority**: ⬜ BACKLOG (not yet ruled).  **Category**: Template compiler / JavaScript, Archetype.  **Filed 2026-12-22**, by T53.

1. ~~JSweet is still used.~~ Done by T71 (`DONE.md`).
2. **Floats.** A JavaScript number has no `.0`: for the library's `plead_validating`, Java writes `score_value` as `16.0` in the
   CSV and the SQL, the JavaScript as `16`. The service reads both; a hash of the CSV line (T60) would differ.
   In JSON, the service does not read it: `[{"isA": "...PleadValidating", ..., "score_value": 16}]` posted to
   `provapi/statements/` fails with a 500, `Integer cannot be cast to Double`, in `Plead_validatingIntegratorBuilder.toInputs`
   (generated); `16.5` is stored. Both pages send the form's values as they are, so `forms.html` (JSweet) and `form2.html` failed
   alike. **JSON part done by T53**: the generated `toInputs` reads a number that is not a text through `Number`
   (`((Number) record[i]).doubleValue()`, `intValue()`, ...; JavaScript `Number(x)`, Python `float(x)`, `int(x)`;
   `T53JavaScriptTest.testNumbers`). Left: the `.0` of the CSV; and the Python reads a number given as a text with
   `float.valueOf(...)`, which Python has not (the emitter's `valueOf`, T50's area).
3. ~~A test of the library's JavaScript.~~ Done by T71 (`npm test`, which the library's build runs and which now fails it). T53 generated the library's three catalogues with `javascript_dir` (226 modules), loaded
   every module in node (with `require` and with `past-bundle.js`), and compared a page-like driver with the Java beans: the same
   output but for (2). That check is by hand, from the templates the library builds; `T53JavaScriptTest` covers the compiler's
   test catalogues only. Note (T50 session): jest is no longer installed on this machine, and the library's build reports
   success without it, so its JavaScript tests can be missed silently.

**Fix (proposed).** (2) The converters write a float through a helper that keeps `.0`, from the variable's type.

**DoD.** The CSV of a float is the same in Java and JavaScript.

---

### 🟡 T66: A one-template catalogue's service stores no relations, and its Browser tab fails

**Priority**: 🟡 MEDIUM.  **Category**: Service / SQL.  **Filed 2026-12-22**, by T53.

Seen with the service that the archetype generates for the plotting catalogue of the blog post "Build and share your own template
catalogue" (one template, `org.example.Plotting`, built with `execute-ttf`, `compile-catalogue` and `prepare-webjar`; T52 worked
around), while trying `form2.html` (T53):

1. A submission is stored (its record and ids come back), but the insertion of its relations fails: the service writes
   `__PROV_ASSOCIATION (...) VALUES (run1,'',alice,'',script1,'','org.example.Plotting',1,'assoc')`, the text identifiers without
   quotes, and PostgreSQL answers `column "run1" does not exist` (also for the usages). The template's identifiers are texts, not
   numbers.
2. The Browser tab calls `search_records_for_generation(...)` (or `..._activity`, the field's default), which the catalogue's SQL
   (`prov-template-library-plotting.sql`) does not define: `function ... does not exist`, a 500.
3. In the Navigator, the SVG of a record fills the cells of its properties (`made`, `used_curve`) with `#000000`, so they are black.
4. The documentation asks for `/css/provtemplate.css` at the root (404), and the drawing of the template is a broken image.

**Fix (proposed).** (1) Quote, or bind, the values of the relations' insertion. (2) Generate the search functions for each base
relation of a catalogue, or have the page offer only the relations that have one. (3, 4) To be looked into.

**DoD.** For that catalogue: the relations of a submission are stored, the Browser tab lists the records, the Navigator's cells
are readable.

---

### 🔴 T65: A JSON submission with several templates stores all its records under the first one

**Priority**: 🔴 HIGH.  **Category**: Service / Integrity.  **Filed 2026-12-22**, found while testing T58.

`TemplateLogic.processIncomingJson` takes the template (`isA`) of the first record, and uses its enactor and its variables for every record of the
request. Submitting `[PleadTransforming, PleadFiltering]` to `provapi/statements` answers 200, and stores **two** records of `PleadTransforming`:
the second is wrong, with no error. When the templates have different variables, the answer is 500, "The object field is null in template"
(`[PleadTraining, PleadFiltering]`), after the first records may have been stored, as each is in a transaction of its own. The same with the service
before this branch. Not checked: the CSV submissions, and which clients send several templates in one request.

**Fix (proposed).** Take the enactor, the variables and the converters of each record from its own `isA`; refuse the request before storing anything if one
is unknown. Decide whether a request is one transaction. The message of `BeanChecker2` should name the variable and the template.

**DoD.** The two requests above store each record under its own template; a test in `StoredRecordsIT`; a query to find the records already stored wrongly.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06` (`TemplateLogic.processIncomingJson`). Each record, simple or composite, goes to the enactor of its own `isA`. All are
looked up first: an unknown or missing template, or a composite without elements, is answered 400 and nothing is stored. *Checked* on a throwaway
service, `StoredRecordsIT` and the requests above; the CSV submissions already looked up each record's template (read, not run). *For Luc to decide*:
a request is still a transaction for each record, so one refused by a later check (a variable without its value) leaves the records before it in the
store. *Left*: finding the records stored wrongly. There is no query for all catalogues: they are those of a template with nothing in the variables that it does
not share with the template sent.

**Also 2026-12-22**: a missing value is now reported as "The variable file has no value, in a record of template plead_training" (it named neither). The answer is still an error 500, not 400.

**Corrected 2026-12-22**: the paragraph above says that CSV submissions already looked up each record's template. They did not: all went to the template of the first one. Now each
goes to its own; a composite takes as many of the records that follow as its header says, or, without a count, those that follow with one template. An unknown template, or a count that does not
agree, is answered 400 and nothing is stored. *Checked*: `EnactCsvRecordsTest`, and a throwaway service.

---

### 🔴 T64: Text from a request could change an SQL query

**Priority**: 🔴 HIGH.  **Category**: Service / Security.  **Filed 2026-12-22**, found while doing T61.

The template service put these into the text of a query without a check or a quote: the relation in `GET provapi/live/{relation}/{id}`,
`GET provapi/template/{relation}/last/{count}.json` and `.../records/{count}.json`; `base_relation`, `from_date` and `to_date` in
`POST provapi/templates/records`; and the name of the user who is logged in. Shown on a service of our own: `live/file(2) as search_record where
false --/2` reached PostgreSQL with that text in the query. So whoever can send requests could change the query, for instance to leave out the
access control. In 2.6.0 and before too. With a user named `o'brien`, every query failed.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. A relation has letters, digits and underscores only, otherwise 404 (400 for
`templates/records`); dates and the user's name are quoted. The bodies of `templates/viz` and `templates/slice`, and the submissions, were quoted
already. *Tests*: `RequestValuesInSqlTest`, `StoredRecordsIT` (fails on the former service).

**Left.** For Luc: whether the services in use should be updated before the next release. The other modules' queries were not reviewed. Bound parameters
(`PreparedStatement`) would be a stronger guard than quotes.

---

### ⬜ T63: What T50 left in the generated Python and JavaScript

**Priority**: ⬜ BACKLOG (not yet ruled).  **Category**: Template compiler / Python, JavaScript.  **Filed 2026-12-22** (Luc), from T50's
"Not done" (`DONE.md`).

Checked on the library's Python as `development2_0` generates it (297 classes; catalogues `ptm`, `plead`, `pg`), by importing every
module and looking for names that are defined nowhere:

1. **Classes that cannot be imported** (4 per catalogue): `ExampleTest` (package `tools`), `Init` (`log2prov`),
   `configurator/TableConfiguratorForTypesWithMap` (`org.openprovenance.prov.model`) and `configurator/TableConfiguratorWithMap` (the
   `<Template>Builder` classes of the server). They need classes that exist in Java only.
2. **`common/BeanCompleter`** has two `__init__`, for a map and for a getter: Python keeps the second, so `BeanCompleter(m)` takes the
   map for a getter. T50 solved it for `BeanCompleter3`, with `__init2__`.
3. **Names that are not defined**, which fail when the code is reached: `beanConverter` (`configurator/EnactorConfigurator`,
   `client/configurator2/EnactorConfigurator2`: the lambda uses a local variable without its declaration); `builder`
   (`configurator/CsvRecord2ObjectRecordConfigurator`); `Logger` (`client/logger/TemplateBuilders`); and in the composite of `plead`,
   `Logger`, `throw(...)`, `toBean` (`client/common/Plead_transforming_compositeBuilder`) and `toInputs`
   (`client/integrator/Plead_transforming_compositeIntegratorBuilder`).
4. **JavaScript**: the enactors have the fault that T50 corrected in Python: a field used without `this` is a bare name
   (`realiser.generic_enact(...)` in `BeanEnactor2`), and the constructor of `BeanEnactor2Composite` calls `super()`, then
   `super_(realiser, checker)`, which is defined nowhere. Seen in a catalogue generated by 2.5.0; T50 did not change this emitter.
   **Done by T53** (branch `claude/t53-past-javascript-9595a1`): the enactors run in node, as the rest of the JavaScript.

**Fix (proposed).** (1) Do not generate these classes in Python, as T50 did for `sql/access_control`, unless a client needs one.
(2) The constructor of T50's `BeanCompleter3`. (3) In `past/emitter/Python.java`: capture the variables of an anonymous class, write
`throw` as `raise`, and import or qualify the static methods and `Logger`. (4) In `past/emitter/JavaScript.java`, T50's rule for a name
that is a field or a method of the class.

**DoD.** Every generated Python module imports, and none uses an undefined name, checked by a test on the compiler's test
catalogues; `BeanCompleter` can be made from a map and from a getter; the JavaScript enactors of a test catalogue run in node.

**Parts 1 to 3 built 2026-12-22**, with T48, on the branch `claude/t50-generated-python-8deb06`. (1) The four classes, and the
client's `ExampleTest`, have no Python. (2) `BeanCompleter(m)`, and `super().__init2__(getter)` in a subclass. (3) In the Python
emitter: a lambda written as a method (`funLambda…`) is given the local variables that it uses; an initialiser finds the methods of
the object; `throw` is `raise`; `Logger` is imported in the method that uses it; a static method has no `cls`. *Also found*: the
`Logger` had no `simpleBuilders`, `simpleBeanConverters`, `simpleCSvConverters` in Python, which a composite's `toBean` needs: they
are set after the class. *Tests*: `T50PythonEnactorTest` imports every module of its three catalogues and looks for undefined names and
Java's static methods (`t63/check_python.py`), and uses the classes above. The library's 285 modules pass the same check; its Java,
JavaScript and TypeScript are unchanged. Files of the classes no longer generated stay in an existing `python_dir`: delete them.

---

### 🟡 T62: Signed receipts for the records submitted

**Priority**: 🟡 MEDIUM.  **Category**: Service / Integrity.  **Filed 2026-12-22**, asked by Luc from the blog post "Has anyone changed this record?".

A hash detects a change, but whoever can change the store can change the hash with it, and the service can deny the hash that a
client kept. Section 8.3.4 of the book: a signature could serve as non-repudiable evidence that the system has received and
persisted a record. **Done when**: a client gets a signature beside the hash, and checks it without the service.

**Built 2026-12-22** on the branch `signed-receipts`, with T59 and T60, which it needs. `Accept-PROV-Signature: Ed25519` returns
`PROV-Signature`, a JSON Web Signature of the service, the record's IRI, the user, the time and the hash. Described in
`modules-services2/service-templates-core/RECEIPTS.md`: configuration (`receipt.key`), addresses (`signature/template/...`,
`receipt-keys`), former keys, checking with `openssl`. All in the service, with the JDK's Ed25519: catalogues need not be compiled
again, and the column `signature` is added to `record_index` at start. *Tests*: `ReceiptSignerTest`; and a service with PostgreSQL
and the 0.4.0 file templates, by hand: receipts checked with `openssl`; a record and its stored hash forged together, and a
receipt put in place of another, are both detected; a repeated submission gets the same signature; 30 clients at once.
*With a login* (the archetype's `secure` service, `DirectBearerAuthClient`, tokens signed with a key of our own; not tried with a
browser, Keycloak or GitHub): the receipt names the user who submitted the record, another user cannot get it (404), and a token
signed with another key is refused (401).

**Not needed** (Luc, 2026-12-22). *The submitter's signature*: `principal` is the service's word, so a user can deny a submission; a
user who must not can sign what they submit, and give the signature as a variable of the template, a value like the others.
*An independent time*: `iat` is the service's word too, which matters when the date is in question, or if the key is stolen (the
thief can sign receipts with old dates), but not to show that the service contradicts itself. A client can have its receipt
time-stamped by an authority (RFC 3161, `openssl ts`), without the service.

**Not done.** (1) In a service with a login, `receipt-keys` needs one: the public key has to be published elsewhere. (2) The
archetype's Docker files do not pass `RECEIPT_KEY`. (3) Keeping and checking receipts in clients is T58; `ReceiptSigner.verify` is there for it.

**2026-12-22**, on the branch `claude/t50-generated-python-8deb06`. (2) is done: the archetype's `docker-compose.yml` passes `RECEIPT_KEY` and `RECEIPT_RETIRED_KEYS`, and
mounts `docker.conf/keys` (git-ignored) read-only; described in its README. Checked with `docker compose config`, not by starting the
containers. (1) is left as it is, for Luc to decide: `receipt-keys` could be left out of the login's filter, since the keys are public.

---

### 🟡 T61: Explanations in HTML are plain text

**Priority**: 🟡 MEDIUM.  **Category**: Service / Explanations.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

`GET provapi/explanation/template/{template}/{id}` with `Accept: text/html` returns `Content-Type: text/html`, but its body is
the same sentence as for `text/plain`, without markup. Reproduced on the service of the blog (library 0.2.0)
with `org.openprovenance.templates.fs.FileTransforming` record 3: both give "The data file co2.svg (file:8) was transformed from
file (file:7) with method (method:1) by agent (ag:6)."

**Cause.** `TemplateService.getExplanation` passes format option 1 for HTML to `TemplateLogic.generateExplanation`, but
`TemplateLogic.makeXplainerConfig(template, format_option)` ignores it and returns `new XplainerConfig()`, whose format option is
0. With option 1, `callSimplenlgLibrary` would use the markup realiser, and the plans already carry markup: in
`fs-file-derivation.json`, identifiers have `head_markup_element: span` with attributes from `markup-for-id`, that is
`data-id="<uri>" class="provelement"`.

**Second issue, to check with the fix.** The URI in `data-id` is the element's address in the service, such as
`…/provapi/live/file/8`, and that address returns 500 ("template table name must be a composite name including '.'
file_transforming"). Decide whether `data-id` should be a link (`<a href>`) to something that resolves, such as the record.

**Fix (proposed).** Pass `format_option` into the `XplainerConfig` built by `makeXplainerConfig`; make the `live/<table>/<id>`
addresses resolve, or point the markup at the record.

**DoD.** A test asks for `text/html` and gets the plan's markup around each identifier; each identifier's address resolves.

**Blog.** Once fixed, add the HTML version of the explanation to the post *From graph to plain English*
(`provenance-blog-drafts/posts/from-graph-to-plain-english`), with its links into the store.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. *Cause, more exactly*: the format was lost when the strategy is not `template-based`, and
in the default configuration. It is now passed to both. The addresses `live/<relation>/<id>` resolve, so `data-id` stays as it is.
*Tests*: `ExplanationFormatTest`, `StoredRecordsIT`; and by hand, on a service with PostgreSQL, the lexicon, and a copy of the plan
`plead-generic-responsibility` with markup: HTML has it, plain text does not, and the addresses that it gives answer 200. The plans of
`prov-template-library` in use have no markup themselves, so their HTML is still the sentence alone. Not tried with the plans of the blog.

---

### 🟡 T60: Two different records can have the same CSV line, and so the same hash

**Priority**: 🟡 MEDIUM.  **Category**: Service / Integrity.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

The digest of a record is SHA3-512 of `<id>,<csv line>` (`TemplateQuery.computeHash`). The line is written by the generated
CSV converter, which escapes a text value only when the template's schema marks the variable `@escape`, and writes a missing value
and an empty string the same way. Reported by the session that looked at signing receipts (2026-12-22): with the released
`FileTransforming` code, two different (`filename`, `path`) pairs gave the same line, as did a missing path and an empty one.
A hash, or a signature, of such a line covers both records, so either could be claimed.

**Fix (proposed).** Escape every text value, and write an empty text differently from a missing one. This changes the hash of
the records affected: say so in the release notes, and decide whether stored hashes are recomputed.

**DoD.** A test with the pairs above gives different lines and hashes; the existing hash tests pass, or are updated with a note.

**Built 2026-12-22** on the branch `signed-receipts`, in the service (`RecordCsv`), for the hash, the signature and
`template/<template>/<id>.csv`: every text that needs quotes has them, whatever the catalogue and the compiler that made it. The
hash of every other record is unchanged. *A missing text and an empty one keep the same line*: the store keeps a missing text as
an empty one, so they are the same record there, and writing `""` would have changed the hash of nearly every record. *Stored
hashes are not recomputed*: for a record with such a text stored before, `rehash` answers `check: false` with
`check.unescaped: true`, that is, not changed since. *Tests*: `RecordCsvTest`, and a service on a store made by 2.6.0.

**Not done.** The converters generated for clients still escape only the `@escape` variables, so a hash that a client computes with
them differs for such a text, and a client that submits CSV has to escape it itself. The dashboard takes the first line of the CSV,
so a record with a line break in a text has a red cross, as before.

**Left as it is, for Luc to decide (2026-12-22).** Escaping every text in the clients' converters is a small change of the compiler, but a store
made before would then answer `check: false` without `check.unescaped` for its records with such a text, as if they had been changed: the service
finds their former line with the catalogue's own converter. The service would have to be told which variables were `@escape` before. A client that
wants the hash of its record takes the line from `rehash` (`csv`), as `ReceiptBook` does (T58).

**Built 2026-12-22, the clients too** on the branch `claude/t50-generated-python-8deb06`, as there is no live deployment with an older store (Luc). The generated converters escape every text, a node's
included, marked `@escape` or not. They call `CsvText.escape`, a small class that the compiler writes into each client in Java, Python and JavaScript
(in the package of the builders since T87; first in `org.openprovenance.prov.client`), so a client needs no other library for it. No CSV is generated in Rust. The service also took the quotes off each submitted CSV text twice, so that a text
`"a,b"`, with its own quotes, was stored without them: fixed. *Checked*: `T60CsvEscapeTest` (the same lines from Java and Python, read back; the vectors of T33 in JavaScript and
Python), the library's JavaScript client, and a throwaway service: texts with quotes, commas and line breaks, submitted in CSV, come back unchanged and `rehash` agrees.
*Consequence*: with a library compiled again, `rehash` answers `check: false` without `check.unescaped` for such a text stored by 2.6.0 or before. *Unchanged*: a missing text and an empty one
have the same line, being the same in the store.

**One form only, 2026-12-27** (Luc: "Better for 2.6.1 to have only one hash model"): the service no longer recognises the former line, and `check.unescaped` is gone from `rehash` and from `ReceiptBook`. A
record stored by 2.6.0 or before with a text that needs quotes answers `check: false` until its stored hash is computed again: T85, done (`provstore-server renew-hashes`).

---

### 🟡 T59: The receipt of a submission can carry the hash and `Location` of an earlier request

**Priority**: 🟡 MEDIUM.  **Category**: Service / Integrity.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

From reading the code (not reproduced yet), by the session that looked at signing receipts (2026-12-22): the hash returned in
the `PROV-Hash` header, and the `Location`, are kept in per-thread state that is never cleared. A submission repeated with the
same `Idempotency-Key` may then get the values of an earlier request served by the same thread, possibly someone else's. A
request with several records gets only the last record's hash.

**First step.** Reproduce: two clients, the same `Idempotency-Key`, a small Tomcat thread pool. **Fix (proposed).** Compute the
receipt from the request's own records, in request scope; return one hash per record.

**DoD.** A test with repeated and concurrent submissions, each receiving the hashes of its own records, all of them.

**Reproduced 2026-12-22** with 2.6.0 and one Tomcat thread: record 6 stored with a key, record 7 by another request, then the first
submission repeated: the answer had `ID` 6, and the `Location` and hash of record 7. Two records in one request: one hash.

**Built 2026-12-22** on the branch `signed-receipts` (`SubmissionReceipts`): receipts are collected for one submission and forgotten
with it; one `PROV-Hash` header per record, in order; a repeated submission gets the receipt that the store kept; a composite has
one receipt, its own. When they take more than 6 KB, `PROV-Receipts-Omitted: <n>` is returned instead (Tomcat refuses 8 KB of
headers). `Location` is still that of the last record. *Tests*: `SubmissionReceiptsTest`; the case above, forty records in one
request, and 30 clients at once, on a real service.

---

### ⬜ T58: Clients have no support for keeping and checking the hashes they receive

**Priority**: ⬜ BACKLOG.  **Category**: Service / Integrity / Clients.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

Luc, on the post "Has anyone changed this record?": ProvToolbox provides no support for managing the digests received by a
client that submits records to a provenance store. The post keeps one receipt in a file and compares four hashes with `make`
targets of its own.

**Scope (to decide).** In the generated clients (Java, Python, JavaScript), or a small library: ask for the hash on submission,
keep (record, hash, time, service) somewhere the client chooses, and check a record, or all of them, against the store
(`provapi/hash/...` and `provapi/rehash/...`). Relates to signed receipts (the design of the session of 2026-12-22: a
`PROV-Signature` beside the hash), and to T59 and T60, which must be fixed for the receipts to be worth keeping.

**DoD.** A client of the template library keeps the hashes of its submissions and reports, for each, whether the store still
matches it; documented in the archetype.

**Built in Java 2026-12-22** on the branch `claude/t50-generated-python-8deb06`: `org.openprovenance.prov.service.client.ReceiptBook`, in `prov-service-core`. It asks for the hash and the
signature of a submission, keeps them in a file, a line of JSON for each record, and checks each record later: it computes the digest itself from the
line that `rehash` returns, and does not rely on the verdict of the service. Described in `RECEIPTS.md` and in the archetype's Docker README.
*Tests*: `ReceiptBookTest`, `StoredRecordsIT`. *Left*: Python and JavaScript; checking the signatures in the client; for composites, `rehash` answers 400, so
only the hash that the service gives is compared.

---

### ⬜ T57: Without a lexicon, every explanation fails with a NullPointerException

**Priority**: ⬜ BACKLOG.  **Category**: Service / Explanations.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

Seen with the service of the blog post "Four programs, one provenance service" (the war of the archetype in the image
`provenance/provapi`, which has no `/etc/dictionary`): `GET provapi/explanation/template/<T>/<id>` answers 500,
`Cannot invoke "java.util.List.isEmpty()" because the return value of "simplenlg.lexicon.Lexicon.getWords(...)" is null`, after
`Lexical DB error: java.sql.SQLSyntaxErrorException: user lacks privilege or object not found: LEX_RECORD` in the log: HSQLDB
creates an empty database where the lexicon should be. With `-DXPLAIN_LEXICON=/etc/dictionary/lexAccess2013.data` and the files
mounted, the explanations work.

**Fix (proposed).** Check at start-up that the lexicon exists and has its tables (open it read-only, so that HSQLDB does not create
one); if not, log one clear error and answer explanation requests with 503 and that message.

**DoD.** A service without the lexicon logs the problem once at start, and answers explanation requests with a clear error.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. `Lexicon` looks at the files of the lexicon (HSQLDB is not opened, so it creates nothing):
one error in the log at start, and 503 with the reason for each explanation. *Tests*: `LexiconTest`; a service started without a lexicon.

---

### 🟡 T56: The navigator cannot go forward from a record's output

**Priority**: 🟡 MEDIUM.  **Category**: Service / Navigator.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

On the store of the blog (service 2.5.0 on 7410, and 2.6.0 on 7413), `POST provapi/templates/viz/stream` with
`direction: forward`: from `file_init` 1, variable `entity` (or `entity0`, or `activity`), the picture has one node and no edge
(`viz.sql` stage: 0 connections). From `file_transforming` 1, variable `file`, it has six records. The SQL function
`forward_traversal_star(1, 'file_init', 'entity')` returns eight rows from the same output. So going forward the viz takes the
property as an input of the start record; an output, which is what "what depends on this?" starts from, gives nothing.

**First step.** Decide whether this is intended. If not: forward from an output, as `forward_traversal_star` does; and if an
input is given, say what that means in the page.

**DoD.** Forward from `file_init` 1 `entity` draws the same records as `forward_traversal_star`; a test on a small store.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. Starting from an input was intended (it means: what depends on what the record made of it), and is kept.
An output can now be the start too, in the Navigator and the Slicer: the functions `forward_traversal_star_from_input` (and `_flagged`) take
it as `forward_traversal_star` does. The page offers both, marked `(input)` and `(output)`, with a tip on what they mean.
*Test*: `StoredRecordsIT`, on a chain of three records of PLEAD; it fails on the former service (1 record instead of 3). Not tried on the
store of the blog, nor the page in a browser.

---

### 🔴 T55: `SecurityConfigFactory` sets the JVM's key store and trust store to a path and password of one machine

**Priority**: 🔴 HIGH.  **Category**: Service / Security.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

`modules-services2/service-templates-core/src/main/java/org/openprovenance/prov/service/core/SecurityConfigFactory.java`,
lines 45 to 48 (the same in 2.5.0, 2.6.0 and `development2_0`): `System.setProperty("javax.net.ssl.keyStore",
"/Users/luc/IdeaProjects/ProvToolbox/modules-services/docker-service-templates/docker.conf/certs/server.truststore")`, the same
file as the trust store, and a password in clear. Found while drafting the blog post on the GitHub sign-in.

Two problems. The password is in a public repository: if that store or password is used anywhere, change it. And the properties
are global: in a container, the file does not exist, and the JVM's trust store for every HTTPS call (GitHub's `/user` API for
bearer tokens, Keycloak) is replaced by a missing file. **Not checked**: whether bearer tokens are rejected because of it; the
blog post's GitHub mode has not yet been run with a real token.

**Fix (proposed).** Remove the four lines; if a store is needed, read its path and password from the security configuration or
the environment, and leave the JVM's defaults alone otherwise.

**DoD.** No path nor password in the source; a GitHub bearer token checked in a container with the default trust store.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. The four `System.setProperty` were inside a comment in 2.2.5, 2.5.0, 2.6.0 and since: they never ran, and no
service trusted that file. The commented lines are removed; the `Makefile` of `docker-service-templates` takes the password from
`KEYSTORE_PASS`, as the archetype's does. *Left*: the password, and a key for `localhost`, remain in the git history, and
`docker-service-templates/docker.conf/certs` is still versioned: for Luc to decide. A GitHub bearer token was not tried (it needs a real one).

**Also 2026-12-22** (Luc agreed): the four files of `docker-service-templates/docker.conf/certs` (a self-signed certificate for `localhost`, its key and two stores) are deleted and the folder is
ignored; the `Makefile` makes new ones, all in that folder. The history is not rewritten: the old key and password are public, and are not to be used or trusted.

---

### ⬜ T54: The catalogue compiler throws a NullPointerException when `script` or `script_dir` is missing

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

Found building the catalogue of the blog post "Build and share your own template catalogue" with the `compile-catalogue`
goal: the configuration had no `script` nor `script_dir`, and the build stopped with a NullPointerException in
`CompilerScript.generateScript` (`new File(configs.script_dir)`). Adding both worked around it.

**Fix (proposed).** Skip the script when either is missing (or default them), and say which key is missing if one is required.

**DoD.** A catalogue without them compiles, or fails with a message that names the key; a compiler test.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. Without `script` or `script_dir` there is no script, and the log says which is missing. *Test*: `T54NoScriptTest`.

---

### 🟡 T53: The archetype's page needs JavaScript that a custom catalogue does not provide

**Priority**: 🟡 MEDIUM.  **Category**: Archetype / Catalogue.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

Found with the blog post "Build and share your own template catalogue" (catalogue `org.example.plotting`, ProvToolbox 2.6.1-SNAPSHOT):
the service generated by the archetype for it starts (once T52 is worked around), and its page fails in the browser with
`org is not defined`. The JavaScript is made from the catalogue's generated Java by JSweet; the compiler writes
`target/plotting/plotting_cli/jsweet/{jsweet-pom.xml,jsweet.sh}` (which need `java12.home`), but nothing in the plugin runs them
or puts the result in the webjar. The template library does this in its own build.

**Fix (proposed).** A goal of `prov-toolbox-plugin` (or a step of `prepare-webjar`) that runs the JSweet build and adds
`js/` to the webjar; or a page that works without the catalogue's JavaScript, with what it cannot do greyed out.

**DoD.** The archetype's service for a catalogue built only with the plugin's goals shows its page, Composer and Navigator
included; documented in the archetype.

**Done (2026-12-22, branch `claude/t53-past-javascript-9595a1`, to be merged).** The second way, without JSweet: a page that runs the
JavaScript the compiler writes itself, through PAST (`past/emitter/JavaScript.java`), in `javascript_dir`.

- *How the JavaScript is made.* `SpecificationFile` calls the JavaScript generator of each class into `javascript_dir`
  (resolved against `outputBaseDir`); nothing set it before, and much of it could not run. With T50's rules for Python: a field
  or method of the class lineage used without `this` is `this.` (or the class's, when static); an override takes the name of the
  method it overrides; super calls take the overload's name; a call of a functional object of a generated class is a method call;
  `String.valueOf`/`concat`, `Integer.valueOf`... and `instanceof String`/`Number`/`Boolean` are JavaScript's; a constructor
  stands for its overloads with default arguments (`DefaultArgumentJavascript`), or an overload becomes a method; the super
  constructor call comes first; the Logger's static initialisers are lazy getters, and the Logger is required where it is used,
  which breaks the cycle. `QueryInvoker2`, `BeanCompleter3`, the Logger and its interfaces, the template builders and the
  configurators now have JavaScript; `EnactorImplementation4` has none, as in Python.
- *What runs it.* `ConfigProcessor` writes, with it, a runtime (`past/util/List.js`, `Map.js`, `StringBuilder.js`,
  `past/lang/AtomicInteger.js`, `past/exception/*.js`), `TemplateManager.js`, and `past-bundle.js`: every module, defined for a
  browser with `pastDefine`, and `pastRequire` (`JavaScriptBundle`). In node, the modules are CommonJS (`NODE_PATH`).
- *How it reaches the webjar.* Nothing new in the plugin: the catalogue's configuration sets `"javascript_dir": "target/<name>-js"`,
  and `prepare-webjar` copies it with `<js><js><directory>${project.build.directory}/<name>-js</directory></js></js>` under `js/`.
- *`form2.html`*, next to `forms.html` (unchanged) in the archetype's service: it loads `js/past-bundle.js` instead of j4ts's
  `bundle.js` and `js/bundle.js`, makes the Logger with `pastRequire`, and gives `TemplateManager.js` the runtime's `List` for
  `java.util.ArrayList`. Protected as `forms.html` in the secured modes; documented in the Docker README of the archetype.
- *Tests.* `T53JavaScriptTest` runs the JavaScript of three test catalogues under node, with `require` and with the bundle, and
  compares with the Java beans: the enactors (one and two templates), the composite and its queries, every module loads (no
  access control), what the page does (builders, CSV, SQL, `record2bean`, the Logger, a composite), and the runtime. The golden
  `RepriceFlow.js` of `T36FlowCompatTest` changed (it now requires its exception). By hand: the library's three catalogues
  (226 modules) give the Java output but for floats (T67).
- *In a browser.* A service from the branch's archetype for the blog's plotting catalogue, built with the plugin's goals only (T52
  worked around in a scratch copy, as fixed on `claude/t50-generated-python-8deb06`): `forms.html` stops with `org is not defined`;
  `form2.html` shows its menus, Composer makes the CSV and JSON of a record, submits both, and rebuilds the bean from the CSV the
  service returns; Documentation shows the template; Navigator draws a record. No JavaScript error.

- *With the usual backend (Luc: "form2 to work with PAST js, with usual Java backend").* `prov-template-library` sets
  `"javascript_dir": "target/past-js"` in `tp_ptm.json`, `tp_plead.json` and `tp_pg.json`, and puts that folder in its webjar under
  `js/`, next to JSweet's `bundle.js`: `js/past-bundle.js` (226 modules), the runtime, `TemplateManager.js`. So `form2.html` works
  for any service of the library, the archetype's as well, with no setting. `service-templates` has its own `form2.html`
  (its `forms.html` without j4ts and `js/bundle.js`, the plead Logger by `pastRequire`; protected as `forms.html` in
  `web-with-security.xml`), with two fixes its `forms.html` lacks and the archetype's page has: a record's CSV is fetched from
  `${service.context}`, not `http://localhost:7072/ptl`, and the lines of a composite's CSV are sent with their new lines
  (`text()` dropped the `<br>`: "has 0 element(s), and its header says 1").
  Tried in a browser on `service-templates` built from the branch (Tomcat and PostgreSQL in a scratch compose, plead catalogue):
  no JSweet loaded (`org` undefined); Composer: `PleadValidating` in CSV and JSON, `PleadTransformingComposite` in CSV and JSON
  (records stored, ids back, the bean rebuilt from the answer in the CSV Logger); Browser lists the records; Navigator draws a
  record, its cells readable; Documentation shows the template. Only fault: a whole-number float sent in JSON (T67, 2).
  Not tried: Slicer, Querier, Instantiate, Activity.

- *With the book's fs catalogue (Luc: "I would use the fs or transport templates").* `provenance-templates-library` (repository
  `provenance-templates`) already sets `"javascript_dir": "target/generated-js"` in its three catalogues (fs, transport, ptm); its
  `prepare-webjar` needs one more folder under `<js>` (tried in a scratch copy; then added to Luc's checkout at his request,
  2026-12-22, not committed there):

      <js><directory>${project.build.directory}/generated-js</directory></js>

  Then its webjar has `js/past-bundle.js` (302 modules; the fs, transport and ptm builders load in node). Built against the
  branch (`-Dprov.toolbox.version=2.6.1-SNAPSHOT`), the archetype's service as `run.book.fs` makes it (context `/book`), in a
  scratch compose. In a browser, `form2.html` (no JSweet): Composer stores `FileInit` (CSV and JSON), `FileTransforming` on
  that file (answer in CSV, the bean rebuilt from it), `FileMerging` of two files, `FileTransformingComposite` (CSV and JSON),
  and the relations are in the database (generation, usage, derivation, association, specialization); Browser lists the
  records, their hashes checked; Navigator walks from `file_transforming_1` back to `file_init_1` (menus of templates and
  properties from the builders); Slicer draws the path between them. No JavaScript error, none in the service's log (but the
  lexicon, not configured there). Not tried: transport, Querier, Instantiater, Documentation of fs.

- *Then (Luc: "Fix float cast", "Slicing, I don't see icons").* A whole-number float in JSON is read (T67, 2). Tried on `service-templates` (plead catalogue), war rebuilt: `score_value` `16`, which gave the 500, is now
  stored as 16, like `16.5`, `"16"` and `"16.5"`. The Slicer
  had its icons, but only when its Icons switch was on before Slice: the switch is read when a graph is drawn, and is off
  when the page opens. The Icons switch of the Navigator and of the Slicer now redraws the graph they show (archetype's
  `forms.html` and `form2.html`); tried on the fs service: 0 icons, 2 once switched on, 0 again.
- *Brought up to `forms.html` (asked by the T50 session, which merged T53 into `development2_0` as 4b845eefa).* `form2.html`
  had been copied before T28 (the Browser tab checks the hashes of the rows drawn, a `failed` verdict tried again), T60 (the
  record read up to the first line break outside quotes, `firstCsvRecord`) and T56 (a forward search from an output in the
  Navigator and the Slicer); the T50 session's patch, from a three-way merge, applied. With `past-bundle.js` the builders'
  `getOutputs()` and `getInputs()` are JavaScript arrays, as with JSweet. Tried on the fs service: every hash reproduced,
  `FileTransforming` 4 with a line break in a quoted text too (the old cut at the first line break refuses it); with the
  record requests failing, every row shows "not checked", and a sort checks them again; the menus of a forward search list
  inputs and outputs, marked, and the Navigator and the Slicer walk from `file_init_1`'s output `entity`.
- *The same cut in `service-templates` (Luc agreed, 2026-12-23).* Its own `forms.html` and `form2.html` still hashed a record up to
  its first line break; both now read it with `firstCsvRecord`. They do not have T28 or T56.

- *Querier and Instantiater (Luc, 2026-12-23).* Tried in `form2.html` of the fs service (the archetype's page, line for line).
  Neither tab uses the generated classes, and their code is the same in `forms.html`. **Querier**: the service needs
  `TPL_QUERY_CONFIG` (a folder of `name.sql`, and `name.plotly.json` for a chart); with two queries there, the menu lists
  them, a query gives its JSON, its table and its bar chart; a parameter takes its declared default or the value given,
  and a value with quotes stays a value (no rows); an unknown query and bad JSON are reported. **Instantiater**: the
  example template and bindings fill the form, and jsonld, json, provn and svg give the instantiated binaryop (the form
  posted by a click too, `documents/r9.svg` drawn). Found on the way, in both pages or in the service:
  - With the index `"memory"` the Instantiater always fails, 500: `ExtendedDocumentResourceIndexFactory.getIndex()`
    returns `null`, and `ActionExpand` closes it. With Redis it works.
  - The template's address is the page's origin plus its path (`provservice.js`, `updateRootURLInputBox`), which the
    service fetches itself: behind a port mapping or a proxy it cannot reach it ("Connection refused", 400).
  - The bindings menu's Clear calls `updateBindingsBoxupdateBindingsBox('')`, which does not exist.
  - Querier: after an error the Table tab keeps the columns of the query before; a query without `.plotly.json` shows
    a 404 in the Plot tab.

- *Page tests (Luc, 2026-12-23: "the real one is the archetype", "can this be all by the docker deployment of the
  archetype?", "new test catalogue but start with string, int, double, boolean and dateTime").* `make test.pages` in the
  archetype's docker module (`src/test/sh/test-pages.sh`, `src/test/pages`): its own stack of the image (project
  `tpl-pages-test`, port 18081, no login, the test queries of `src/test/pages/queries` as `TPL_QUERY_CONFIG`) and Playwright
  1.66.1 in a container on the stack's network, the page at `http://provtemplates:8080` (`TPL_PUBLIC_URL` too), which the
  service can reach for the Instantiater. The tests read the catalogue from the page (builders; each variable's type from its
  bindings; shared variables from the schema), so they run on any catalogue: 18 tests, 22 with the chains below (Composer: every value of each type in
  every template, JSON and CSV encodings, both buttons, the stored record compared, the provenance's literals, an answer in
  CSV, the explanation, the CSV Logger; composites of three elements, a token for the shared variables; texts with line
  breaks; Browser hashes; Navigator in each of its 7 styles; Slicer; Querier; Documentation; Activity; API; Instantiater in
  4 formats), each failing on a JavaScript error of the page too. The test catalogue, `tp_datatypes.json` in
  `prov-template-library` (`-datatypes`; `DtMeasuring`, `DtDeriving`, the composite `DtMeasuringComposite`; templates in
  `src/main/templates-datatypes`, added to the webjar's templates by `src/build/add-templates.js`): `xsd:string`, `xsd:int`,
  `xsd:double` (`double precision`), `xsd:boolean`, `xsd:dateTime` (`timestamptz`); the other types, T70. Run end to end:
  the archetype installed, a service generated with the catalogue (context `/dt`), its war and image built, `make
  test.pages`: 18 passed, two of them expected failures. Found and fixed: the archetype's own build replaced `${name}` and
  `${id}` in the tests (Maven filtering; `src/test/pages` now copied as is); in `form2.html`, the Querier's table failed
  ("Incorrect column count", the table and header of the query before kept) when a query had other columns than the one
  before, the bindings menu's Clear (above), and the Instantiater's example template, whose folder differs between
  `provenance-templates-library` (`templates/simple`) and `prov-template-library` (`prov/templates/generic`): its
  address is now taken from the library's `templates/index.json`. Found, not fixed:
  - A composite's answer gives its elements' identifiers in another order than the elements submitted (element 0 stored as
    record 4, answered as 3): the page's links and CSV Logger pair them wrongly (expected failure in `03-composite`).
  - An `xsd:dateTime` value is typed `xsd:string` in the provenance: the expansion types a value from its Java class,
    `vc.getXsdType(x)`, and a date is a `String` (`StatementCompilerAction2`; expected failure in `02-composer`).
  - A composite that shares an input variable (`"sharing": ["measuring", "operator"]`, `operator` an input) has SQL that
    does not load: `insert_<composite>` uses `input_operator`, its parameter is `composite_operator`, and the array
    function reads `_operator_tokens`, never made (`CompilerSqlComposer`); the service does not start. The test catalogue
    shares `measuring` only.
  - The documentation fragment links `../css/provtemplate.css` (`CompilerDocumentation`), out of the service's context once
    in the page (404).
  - `GET provapi/resources/...` of a missing resource answers 200 with "Resource ... not found".
  - The form cannot leave an optional boolean empty (a checkbox, `false`), nor put a line break in a text (an input).
- *Chains (Luc, 2026-12-23: "test catalogue to be such that it allows recursive queries on longer chains").* In the test
  catalogue a derived value is a measurement too (`DtDeriving`'s output `derived` in table `measurement`, `msr:`), so it can
  be derived again, and a new template, `DtCombining`, makes a measurement from two (`first`, `second`: chains that branch
  and join; a string, a double, a boolean and a date as its values). `05-chains` (4 tests) finds in the catalogue a template
  that takes its own output (a link), one that joins two (a join) and one that starts a chain, makes the records through
  the API, and walks them with the service's recursive queries: a chain of 21 records, the Navigator backward from its end,
  forward from its start and both ways from its middle; the Navigator's bounds (max depth, max nodes), the walk cut to the
  nearest records and the notice said, none when the chain fits; the Slicer between the chain's ends, between two of its
  middle records, and "No path found within these bounds" with a depth of 3; a lattice of 42 records, each joining the two
  before (paths from its top to its root growing as Fibonacci's numbers, about 10^8), each record drawn once by the
  Navigator both ways and the Slicer, in about 150 ms each. The query `ancestors` of `src/test/pages/queries` (any
  catalogue: `backwardtraversal_star` from a record's output, within a depth) gives the same records in the Querier. The
  identifiers the tests give their records' inputs are now 1000000 + i, no record of a run, so that their records link to
  none and the walks find only the chains' (with derived values as measurements, `100 + i` had linked the Composer's
  records into the lattice). The Querier asks for every query's chart (`query.plot/<name>`), and the browser logs the 404
  of a query without one as an error: ignored by the tests. Run: 22 passed, the two expected failures above.
- *Activity (Luc, 2026-12-23: "have you checked the load metrics / charts returned by ps?").* The Activity test had checked
  one count (`ps.records` in the last hour, above 0) and that a chart was drawn. `06-activity` replaces it: a known load
  through the API (four messages of one record, one of three, two that fail, a template the service has not), then
  `provapi/activity/summary.json`: `ps.statements`, `ps.records` and `ps.statements.failed` grown by it exactly in the hour,
  day and week (at least by it in the minute), minute ≤ hour ≤ day ≤ week, last seen within the minute; `series.json` of
  each window: steps of its width (10 s, 1 min, 30 min, 6 h), aligned, adding up to the summary's counts. In the page, for
  each window: its table is the service's summary (every kind and count, its description, "s ago"), its chart a stacked
  bar per step of the window for each kind, dense, adding up to the series, with its title and legend; paused, it asks
  nothing; resumed, every second as its field says, with a new record counted; hidden, it stops. Found and fixed: the
  chart's legend was drawn over its title in every window (`form2.html`, `renderActivitySeries`: the title at the top of
  the chart, the legend under it); the test now checks they are apart, and failed on the old page.

**Left.** The plugin-only catalogue's service faults, T66 (relations not stored, Browser tab, black cells); JSweet, the `.0` of
floats and a test of the library's JavaScript, T67; the other data types in the page tests, T70; the faults found above and
before (the in-memory index, the template address behind a proxy, the Querier's table after an error).

---

### 🟡 T52: The service fails to start when the catalogue has no dispatch rows

**Priority**: 🟡 MEDIUM.  **Category**: Service / SQL.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

`TemplateQuery.generateClearAndPopulateBackwardDispatch` (`TemplateQuery.java`, about line 5189 on `development2_0`) always
appends `INSERT INTO backward_dispatch (...) VALUES`, then the rows. With none, PostgreSQL answers `syntax error at end of input`,
from `generateTraversalMethods`, and the service does not start. Found with the one-template catalogue of the blog post "Build and
share your own template catalogue".

**Fix (proposed).** Write the `INSERT` only when there are rows (keep `CREATE TABLE`, `TRUNCATE` and the indexes).

**DoD.** A service for a one-template catalogue starts, and its traversals return nothing rather than failing; a test of the
generated SQL with no rows.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. No `INSERT` without rows, for `backward_dispatch` and for `predecessor_table`, which had the same fault.
*Tests*: `BackwardDispatchRowsTest` (two new cases); the SQL generated for no rows was run on PostgreSQL, and the traversals return nothing.
Not tried by starting a service with a catalogue of one template.

---

### 🟡 T51: `IndexedDocument.add` takes time quadratic in the number of relations that share a node

**Priority**: 🟡 MEDIUM.  **Category**: Core / prov-model.  **Filed 2026-12-22**, from the blog posts of the book launch (`provenance-blog-drafts`).

Measured for the blog post "What does provenance cost?" (`provconvert` 2.6.1-SNAPSHOT, `-log2prov` with the `Plotting`
template of post 20): 1,000 lines 1.24 to 1.37 s (0.4 s of which to start), 2,500 lines 4.0 s, 5,000 lines 16.5 s, 10,000 lines
70.6 and 77.8 s; PROV-JSON output the same as PROV-N. Every run uses the same curve, configuration and agent, so the lists of
relations on those nodes grow with the log. A thread dump shows `Used.equals` and `WasAttributedTo.equals` (through
`getIndexedAttributes`) under `IndexedDocument.add` (`IndexedDocument.java`, lines 597, 609, 703) from `IndexedDocument.doAction`.

**Fix (proposed).** Look relations up in a hash set (or map) keyed on the relation, alongside the per-node lists; check that
`hashCode` agrees with `equals` for the vanilla relations, attributes included.

**DoD.** 10,000 lines in about ten times the time of 1,000; the merge gives the same document as before on the library's
tests.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. An equal relation has the same nodes, so a new one is compared only with those of the same effect, cause,
id, and activity (delegation) or plan (association): no need of `hashCode`. *Measured* with `provconvert -log2prov` and `PleadTransforming`, one agent
and one method for all the lines: 10,000 lines 0.9 s instead of 25.5 s, 1,000 lines 0.6 s instead of 1.0 s, and the same file, byte for byte. The
102 readable documents of the library and of the tests give the same merge, in the same order. *Tests*: `IndexedDocumentTest` (two new). *Left*: relations
with the same nodes and no id, which differ by their attributes or times only, are still compared with one another. Not measured with `Plotting`.

---

### 🟡 T49: Structured values: decimals, dates, records and lists

**Priority**: 🟡 MEDIUM.  **Category**: Template compiler / Flow.  **Filed 2026-12-08.**

An application whose requests are typed JSON bodies needs amounts that keep their cents, calendar dates and lists of small
records (an order's lines). Today these are `xsd:double` and `json` strings in the typed bean and the request and reply
classes. Design: `docs/T36-INJSON-SUBTYPES-DESIGN.md` §15 (Part G), proposals H1–H5. **Done when**: the compiler's tests
green; the applications' libraries generated identically without the new declarations; the test of §15.5 green.

**Built 2026-12-08** on `claude/fp-p1c-structured-values` (design §15.6, what is not verified §15.7): the compiler's 294 tests
green (`T49StructuredValuesTest` new; `T36InJsonTest`'s example of an unknown type changed from `xsd:decimal` to
`xsd:duration`). The first application's library (4,532 files) generated with the compiler before and after the change:
identical, but for the generator's own line numbers in comments, timestamps, and the key order of one JSON schema, which
differs between two runs of the compiler before the change too. Not released: the version is unchanged.

**Extended 2026-12-09** (design §15.8, H6 and H7), same branch: lists of a scalar type (`@list` on an `xsd:long`, an
`xsd:string`, …: `List<Long>`, `List<String>`), and a key declared by two values of one carrier, each subtype carrying one
of them (the key once per subtype, not once per template), so subtypes sharing a carrier can each type a key their own way.
**Extended 2026-12-09** (design §15.9, H8), same branch: `"jacksonNames": true` in the project configuration (off by
default) gives the request and reply classes Jackson's annotations: a field whose name is not its key is named by the key
(`@JsonProperty`), a request's map of other keys takes and gives the undeclared members (`@JsonAnySetter`,
`@JsonAnyGetter`), and a `json` value is written as its JSON (`@JsonRawValue`) and read through a Java-only
`@JsonSetter` method, so a plain Jackson mapper reads and writes the message's JSON through them.

---

### ⬜ T48: The python tests of the template library fail

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler / Python / Tests.  **Found 2026-11-19** (Luc: "The provenance template library has got some tests in python, they will need to be tried").

**What was run.** `modules-template/prov-template-library/src/test/python/test.py` and `test2.py` (Makefile targets `test.py` and `test.py2`: `PYTHONPATH=target/generated-python:src/main/python`), against the Python the library's own build generates (`tp_plead`, `tp_ptm`, `tp_pg`: 309 files), generated twice in a scratch copy of the module: with the compiler installed before T38–T47 (the original `2.6.0-SNAPSHOT` jar) and with this branch's compiler. **Both fail identically in both**, so none of it is caused by this branch's changes. The two generated trees differ only in the examplar timestamps and in three lines (below). Also run: the compiler module's `src/test/python/test.py` and `test2.py` (Makefile `py`, `py2`; `PYTHONPATH=target/libs/python:src/test/python:../prov-template-library/src/main/python`, the last for the `past` package, which the Makefile does not say): `test.py` passes; `test2.py` fails at its first import.

**The failures.**
1. `test.py` (library): `NameError: name 'Logger' is not defined`: line 2 is `#from ….plead.client.logger.Logger import Logger`, commented out, and the body calls `Logger.logPlead_approving`. With the import enabled (a scratch copy) it passes.
2. `test2.py` (library): `AttributeError: type object 'int' has no attribute 'valueOf'` in `Plead_approvingBuilder.examplar()`: the Python emitter writes a Java static call as written. In the library's generated Python: `int.valueOf(` 205 times, `str.concat(` 16, `str.replace(` 12 (works as `str.replace(x, a, b)`), `float.valueOf(` 4, `str.valueOf(` 3. With `int(`/`float(` substituted (a scratch copy) the test goes on to fail at: `'Plead_approvingBuilder' object has no attribute 'processorConverter'`: Python has no overloading, so the emitter names the overloads `processorConverter_function` and `processorConverter_plead_approving_processor`; the test calls the Java name.
3. compiler module `test2.py`: `ModuleNotFoundError: org.example.templates.block.logger`: the generated Logger is `org.example.templates.catalogue.client.logger.Logger`; with the path corrected (a scratch copy) it passes.

**Found on the way, and fixed by T38**: with the original compiler the library's three `LocalEnactor.py` (pg, ptm, plead) had `super().unknown(BeanLocalEnactor3(...), List())`; they now have `super().__init__(...)`. No other difference in the generated Python.

**Since then**: T50 writes `String.concat` as `+` and `String.valueOf` as `str(...)`; the `int.valueOf` and `float.valueOf` calls remain.

**Not run by the build**: the library pom's `python.test` execution is commented out, so nothing ever ran them since the PAST emitter replaced the earlier Python writer. **Proposed**: (a) map the Java static calls the library's templates use in the Python emitter (`Integer.valueOf` → `int(...)`, `Double.valueOf`/`Float.valueOf` → `float(...)`, `String.valueOf` → `str(...)`, `String.concat` → `+`), with a test that compiles and imports the generated Python; (b) update the tests (the imports, the overload names), or retire them; (c) decide whether `python.test` runs in the library's build. Related: T33 (fixed): the shape is now `None if record[5] is None else int.valueOf(...)`. **Not done**: any of it.

**Built 2026-12-22** with T63: (a) `Integer.valueOf(x)` and `Long.valueOf(x)` are `int(x)`, `Double` and `Float` `float(x)`, and
`Boolean.valueOf(x)` compares the text with `true`; (b) the four scripts are corrected and pass; (c) the library's build runs its two
scripts from a JUnit test, `PythonTest`, which does nothing when python3 is not installed; the commented `python.test` is removed.

---







### ⬜ T41: The flow entry expresses more requests

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler / Flow.  **Opened 2026-11-16**, at Luc's word relayed by the session that started this one ("Delegate the extension to the T36 session"; ticket chosen by him: "New ticket T41 (Recommended)"). Branch `claude/t41-flow-extension`, from `origin/development2_0` at `78e095819`.

T36's `flow` entry (design §13) came from one example: one request, one previous record of the same template as the one made, one record made. The first application tried it on all of its 46 commands: 2 are expressible; 44 are not, for four reasons: **NS** (12 commands: nothing stood: `stood` may not be empty), **XT** (18: the record that stood was made by another template), **MR** (10: one request makes several records, some of them a number that depends on the request), **LD** (4: statements written through a ledger enactor, not a document template).

**Design**: `docs/T36-INJSON-SUBTYPES-DESIGN.md`, part F (§14); rulings G1 to G5 and the findings recorded there (§14.7), what was built in §14.10.

**DoD.**
- A flow with nothing that stood (NS), a stood record of another template (XT) and a flow of several records in order (MR) can be declared, each with a real case in the test fixture (made-up names).
- Every input of every record is still accounted for exactly once, the six kinds stay, each assignment marked with its kind in every language.
- Compatibility: the stage 9 declarations compile to the same classes (or to classes shown equivalent); a catalogue without a flow is unchanged.
- LD: what it would take is reported to Luc; it is not built unless he says so (G5: not built; the application declares its ledger statements as templates).
- The compiler findings of the first application are put to Luc as tickets or fixes (not fixed silently): done: finding (2) fixed in T41, (1), (3), (4) are T42, T43, T44.

**Built** (branch `claude/t41-flow-extension`, from `origin/development2_0` at `78e095819`, 2026-11-16; never pushed):
- **Stage A, NS**: a flow may stand on nothing (G1). **Stage B, XT**: a stood record is typed by its own template, `of` any subtype or template (G2). **Stage C, MR**: `records`, chaining from an earlier record's bean and outputs, one method for each record, replies naming their record (G3); the stage 9 members stay as the shorthand. **Stage D**: the type checker knows the JSON text runtime's types.
- Tests: `T36FlowTest` (26), `T36FlowCompatTest` (1: the stage 9 declaration compiles to the same Java, Python and JavaScript, against goldens), the fixture with three more templates (`exchanging`, `registering`) and a case for each gap with made-up names.
- **Continuation (2026-11-17)**: a request that gives nothing has no request class and `ask` takes none; `rest: absent` narrows a shared subtype (G7a); the composite record (G6): `composite`, `elements`, `shared`, three methods, the application loops (design §14.12 to §14.15). `spread` is T45.
- **Not verified**: the Python and JavaScript are parsed, not run; the first application's own 44 commands are not run through the new shapes; two flows of one request tied by the application (G4) are the application's.

---





### ⬜ T36: `@inJson` values and template subtypes

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler.  **Branch**: `claude/t36-injson-subtypes-d38753` (off `development2_0`; the app named it).
**Filed 2026-11-16** (Luc), from the first application's design of user-interaction records. **Design**: `docs/T36-INJSON-SUBTYPES-DESIGN.md`, proposed
and ruled 2026-11-16 (R1–R11, below and design §8).
**Checked against the code 2026-11-16** (design §11): one real correction. The `subtype` entry cannot live in
`configs.templates`: 47 loops in 31 files take a non-simple entry for a composite and 13 cast it. Luc ruled (R11) that it is a third
class that every loop skips, not split out.

**The need.** Applications use one compiled template for many kinds of act (nextgen: 73 templates for 213 act types)
and put what differs in text variables holding a JSON object (`attributes`, `pattributes`), because a new key there
changes no table and no bean. Nothing declares those keys, and every caller writes them by hand.

**Asked** (Luc, 2026-11-15 and 2026-11-16):
- "we could introduce new annotations, @inJson, indicating which pattributes it gets encoded in, under which
  variable. These annotations would not change the java api to the template or its sql annotation, but it would
  allows to encode all the values encoded in a template."
- "can a compiler generate the user beans like we do with the prov-template-compiler, using the roster supplementary
  definitions. The ttl files should also define the subtypes and their relation to the general template."
- "The compiler extension would have to generate PAST expressions so that generated beans can be compiled to
  multiple target languages."

**What it comes to.**
- **`@inJson`** on a value's descriptor names the text variable (the carrier) the value is encoded in. Such a value is
  no bean field and no column: the template's beans and SQL are what they were. It is listed in the documentation and
  the JSON schema.
- **A third kind of template, `subtype`**, in the project configuration: it names the template it refines, the inputs
  it fixes (the act type) and the in-JSON values it carries, required or optional. An application writes these entries
  from its own roster of act types; the roster is not ProvToolbox's.
- **A typed bean per subtype**, built as a PAST class and emitted for each target language: one typed field per
  carried value, a conversion to the general template's input bean (which writes the carrier's JSON text) and one
  back. The JSON text is written through one small runtime class per language, as `@escape` reaches `escapeCsv`.
- **No server side for a subtype**: no table, no insert function, no builder. Its record is the general template's.
- **The descriptions**: documentation, JSON schema, and a Turtle file declaring each subtype as a subclass of its
  general template with what it fixes and carries.

**Touches**: T33 (Python wrote `null` as `0`: an absent optional value; fixed and retired 2026-11-19) and T34 (the generated jsweet build; fixed and retired 2026-11-19); Rust
has no mapping for a static runtime call.

**DoD.**
- A catalogue that uses neither `@inJson` nor `subtype` compiles to exactly what it compiled to before.
- Adding in-JSON values to a template changes its documentation and schema and no other generated file.
- For a case table of subtypes: the typed bean compiles in each language emitted, converts to the general bean and
  back without loss, refuses a missing required value, and the carrier's text is the same from each language.
- The provenance-templates specification says what `@inJson` and a subtype are (stage 6, with parts D and E: committed `fb01ff2` on the branch `t36-injson-subtypes` of the specification's repository, 2026-11-16, at Luc's word; never pushed).

**Rulings** (Luc, in his words, dated, as given):
- **R3, in effect (2026-11-16)**, written while R1–R3 and R11 were being asked: "It should be our expectation that
  @InJson does not declarate all variables. Additionally, we have to allow for extensibility, for attributes that had
  not been anticipated as design type." So a carrier is open: the typed bean keeps the other keys in a map per carrier
  and writes them back (design §4.1, §5.2, §5.3). Three details are put back to him (the design's R3).
- **R1, R2, R4–R11, given 2026-11-16** (answers to the questions put to him, quoted as the option he picked):
  R1 "Separate list at loading"; R2 "Allow @inJson.key"; R3's three details "All three as stated"; R4 "Fields only,
  conversions not in Rust"; R5 "Accept, with RFC 8785 numbers"; R6 "Own ticket after T36"; R7 "Compiler writes it; name
  from subtype's name"; R8 "Refuse the combination"; R9 "Generate it per catalogue now" (a dispatcher is in T36);
  R10 "Accept as proposed"; R11 "Third class, all loops skip it" (47 loops in 31 files taught to skip it). R9 and R11
  are the two where he did not take the proposal. Table in the design, §8.
- **R12–R16, ruled 2026-11-16**: part D of the design (§12), added at Luc's word ("Add the asking
  and the answer classes to the T36 design. Does it require change to the declarations?"). Two more generated classes
  per subtype: the request (only what the caller gives) and the reply (only what the service returns), each copied into
  and out of the typed bean. It needs one optional annotation on the values concerned; no existing declaration has to
  change. **R14, Luc: "go for performative"**: the annotation is `@performative` (first proposed as
  `@side`), and with it, as proposed to him and not worded by him, the values `request` and `reply`, the classes
  `<Name>Request` and `<Name>Reply`, and `tpl:performative` in the Turtle. **R16, Luc: "and then request
  the subsession to implement"**: part D is stage 7 of T36, built on its branch by its own session. Then, asked in this
  session: **R12 "Annotation on the variable (Recommended)"**; **R13 "Map only for all-request carriers (Recommended)"**
  (the request class has `<carrier>Other` where every value the template declares in the carrier is a request value);
  **R15 "Yes, a term for it (Recommended)"** (an ordinary value that has a performative has a Turtle term); **the methods
  "into and of (Recommended)"**. Table and text in the design, §12.8.

**Built** (branch `claude/t36-injson-subtypes-d38753`):
- **Stage 1, `@inJson`, 2026-11-16** (R1, R2, R3 given; nothing else was needed):
  - Descriptor: `@inJson` and `@inJson.key` on `AttributeDescriptor`; `@inJson` is also read on `NameDescriptor`, only to refuse it by name.
  - Split at loading (R1): `InJsonSplitter.split`, called by `CompilerUtil.getBindingsSchema(String)` right after the file is read and
    before the privacy policy. `TemplateBindingsSchema.getVar()` keeps the ordinary variables, so no generator changed;
    `getInJson()` and `getInJsonOf(carrier)` hold the in-JSON values in the order of the file (`InJsonValue`).
  - Refusals, each naming the file, the template and the variable (`InJsonException`, "T36: …"): carrier absent, a node,
    itself in-JSON, or not `xsd:string`/`json`; `@inJson` on a node; no `@type` or one `getPastClassForType` does not know; an
    empty `@inJson` or `@inJson.key`; `@inJson.key` alone; a repeated carrier and key; and `@inJson` with `@sql.type`,
    `@sql.foreign`, `@unique`, `@escape`, `@output`, `@transient` (R8) or `@pseudonym` (R8). The same key in two carriers is accepted.
  - Listing: the documentation page lists each carrier's keys under it, saying other keys are allowed; the generated JSON
    schema adds them to the carrier's description (its type stays a string, and no property is added). A machine-readable
    form waits for the Turtle (stage 5).
  - The bindings schema of `prov-template` accepts the two members (see T37 for what else it lacks).
  - Tests: `T36InJsonTest`, 7 cases. The whole module: 175 tests, 0 failures (168 before).
- **Stage 2, the `subtype` kind, 2026-11-16 (R11: a third class that every loop skips, committed `f60c1c077`)**:
  - `SubtypeTemplateCompilerConfig` (`refines`, `fixed`, `carries`), `@type: subtype` in `TemplateCompilerConfig` and
    `TemplatesProjectConfiguration`, `TemplateConfigurationEnum.isSubtype`, and `SubtypeTemplateCompilerConfig` in the project
    schema `template-project-schema.json`.
  - All 47 loops over `configs.templates` (31 files) start with a skip of a subtype entry; the two other uses (the number of
    builders in `CompilerBuilderInit`, the template names in `CompilerLogger`) filter it. Lookups by name are safe because the
    checker refuses a subtype whose name or fully qualified name is already used.
  - `SubtypeChecker`, called by `ConfigProcessor.processTemplateGenerationConfig` after `setupPrivacy` (`SubtypeException`,
    "T36: subtype …"): refines nothing or a non-simple template; a fixed variable that is unknown, a node, an output, not an input,
    a carrier, an in-JSON value, or whose constant does not fit its type (or is null); carries a name that is no in-JSON value,
    or a mode other than `required`/`optional`; two subtypes of one template fixing the same values; a reused name; a missing member.
  - Tests: `T36SubtypeTest`, 5 cases (parsing, 19 refusals, and generation through the whole pipeline). The whole module: 180 tests, 0 failures.
- **Stage 3, the typed bean in Java, 2026-11-16 (committed `f60c1c077`)**:
  - Runtime `org.openprovenance.prov.utils.JsonText` in prov-model (R5: RFC 8785 numbers; objects written in the order of the map, declared keys first):
    `write`, `read`, `parse`, `toText`, `newObject`, `merge`, `others`, `getString/Integer/Long/Double/Float/Boolean/Json`, `same`. Its own parser, no dependency.
    The conformance vectors (29 canonical, 14 refused, 15 getters) are `src/test/resources/t36/json-text-vectors.json`, to be run by every port.
  - `CompilerSubtype`, all PAST: per subtype a class in the package of the refined template's input bean (`Approval_bigInputs`), with `isA`, the constant
    `refines`, a field per ordinary input (not the fixed ones, not a carrier it carries in), a field per carried value, a `<carrier>Other` map per such carrier, `toGeneral()`
    and static `fromGeneral(general)`; and the per-catalogue dispatcher `Subtypes` (R9) with `which<Template>` and `fromGeneral<Template>` (the subtype with most fixed
    values first). Generated before the client POM, which then depends on prov-model (only when there is a subtype).
  - Rust (R4): the typed fields and `isA`, no conversion, no constant, no other-keys map, no dispatcher; the file was checked with `cargo check` alone with serde (not in the generated project, which has no `Cargo.toml`).
  - The checker also refuses a subtype for a catalogue with `"integrator": false` (the input beans exist only for an integrator catalogue) and one carrying values in a carrier that is not an input.
  - Tests: `T36JsonTextTest` (4), `T36SubtypeTest` (now 9: the generated beans are compiled with `javax.tools` against the generated tree and run by reflection: conversions, round trip with an undeclared key,
    required values, clash, fixed-value mismatch, a `json` value nested, the dispatcher). The module: 188 tests, 0 failures, prov-model's tests too.
- **Verified, stage 3**: catalogues without a subtype are unchanged (T31's 25 cases, 2410 files, and `CompilerTest`'s 93 source files equal the base commit's, as above, run with `CompilerTest` passing).
- **Stage 4, Python and JavaScript, 2026-11-16 (committed `f60c1c077`)**:
  - Python: the port `org/openprovenance/prov/utils/JsonText.py` in `prov-template-library/src/main/python` (with `JsonObject`, an ordered `dict` with the `put`/`containsKey` the emitted code calls). It gives the 58 vectors
    their answers (`run_json_text_vectors.py`).
  - JavaScript: the candy `JsonText.java` in `prov-jsweet-candy-java` (JavaScript's own number text is RFC 8785's: `"" + d`), transpiled by the module's own build into `dist/` (533 lines added, nothing else changed). It gives the
    58 vectors their answers in node (`run_json_text_vectors.js`). Limit: JSweet keeps a string-keyed map as a JavaScript object, so a key that reads as an array index (`"1"`) is written before the others.
  - Emitters (PAST, for every emitter that needed it): the Python and JavaScript emitters no longer import the class being emitted (a typed bean that makes one, or whose static method calls its own class,
    imported itself: a circular import in Python, a redeclared `const` in JavaScript). Nothing else changes: see the comparison below.
  - The emitted Python of the two typed beans and the dispatcher, run with python3 against the port (`check_typed_beans.py`): conversions, round trip with an undeclared key, nested `json`, clash, fixed-value mismatch, wrong type, dispatcher.
    **Was blocked by T33, fixed 2026-11-19 (no `BLOCKED` line is printed now)**, said by the test (`[T36] BLOCKED T33 …`, not a failure): an absent required value is not detected (`x == 0`), an absent optional value is written as `null`, and the dispatcher's "none" is `0`.
    **Blocked by T38**: the whole pipeline cannot write Python for a subtype catalogue with assertions on (an integrator catalogue is needed for subtypes), so the test emits the generated PAST classes with the Python emitter directly.
  - The emitted JavaScript of the typed bean parses (`node --check`). Its `require` of `org/openprovenance/prov/utils/JsonText.js` is provided by nothing, as for any static call of the PAST JavaScript route (`escapeCsv` is no different).
  - The jsweet route, checked by hand (not a test): the generated Java of the typed beans and the dispatcher, with the candy and a stand-in general bean, transpiled by jsweet 3.1.0 in a scratch project (the candy's own `pom-jsweet.xml`, with
    the same `MAVEN_OPTS`), and run in node: conversions, round trip, other keys, nested `json`, required, clash, fixed-value mismatch, wrong type, dispatcher (22 checks, 0 failed). **T34** blocks doing this through the generated client project.
  - Tests: `T36SubtypeTest` is 13 cases (the four ports' tests skip with a message when python3 or node is absent). The module: 192 tests, 0 failures.
- **Stage 5, the descriptions, 2026-11-16 (committed `f60c1c077`)**:
  - Documentation: under each template that has subtypes, a list of them: the fully qualified name, the typed bean, what each fixes (`name = value`) and carries (key, carrier, type, `required`/`optional`, documentation), HTML-escaped. Nothing for a template without.
  - JSON schema: for each subtype a definition `<subtype fqn>` for its typed bean (`CompilerJsonSchema.generateSubtypeJSonSchema`): `isA` of its own, the inputs kept as fields of their own (not the fixed ones, not the carriers),
    each carried value as a typed property (a `json` value as a string, said to be JSON text; its key and carrier said in the description), each carrier's other keys as an object with free members, `required` = `isA`, compulsory inputs and
    required values, `additionalProperties: false`, and the `if isA then $ref` block. The general template's schema is as it was.
  - Turtle (R7, ruled): two new catalogue members, `turtle` (the file, written beside the JSON schema) and `turtleNamespace` (the IRI of the terms; refused when absent; names mine: R10 gave none for these). `CompilerTurtle` writes the `tpl:` vocabulary
    (`http://openprovenance.org/ns/tpl#`: `fullyQualifiedName`, `inJson`, `key`, `fixes`, `variable`, `value`, `requires`, `mayCarry`), then for each simple template with in-JSON values or subtypes an `owl:Class` named from its `name`, each in-JSON value as a datatype
    property `<template>-<value>` (domain, range, `tpl:inJson`, `tpl:key` when it differs), and each subtype as an `owl:Class` named from its `name`, `rdfs:subClassOf` its template, with `tpl:fixes [ tpl:variable ; tpl:value ]`, `tpl:requires` and `tpl:mayCarry`.
    A property named after the template and the value, not the value alone, so that two templates may use one name (a property with two domains would belong to both).
  - Tests: `T36DescriptionsTest` (6): the documentation (taking the subtypes out gives the page without), the schema (its properties, types, required, and records valid and invalid against the subtype's definition with networknt), the Turtle (text, and read by rdflib when installed, 28 checks).
    The module: 198 tests, 0 failures. The test fixture moved to `T36Fixture`.
  - The project schema accepts `turtle` and `turtleNamespace`.
- **Verified, stage 5**: catalogues without subtypes, `turtle` or `turtleNamespace` are unchanged (T31's 25 cases, 2410 files, and `CompilerTest`'s 93 files, against the base commit, as above).
- **Not verified, stage 5**: the Turtle with another parser than rdflib; the documentation page in a browser; `ajv` on the project schema; the JSON schema of a subtype in jsonform (the schema is used by a form generator).
- **Committed on 2026-11-16 at Luc's word, on my branch only (never pushed)**: `9f19ddcf9` the loop-skip lines, the config class and `isSubtype` (32 files, compiled alone in a clean worktree); `f60c1c077` the rest of stages 2 to 5 (30 files); the next commit, this file and the design. Stage 6 is in the specification's repository, uncommitted.
- **Stage 6, the specification, 2026-11-16 (committed `fb01ff2`, with the text of parts D and E, on the branch `t36-injson-subtypes` of the specification's own repository, provenance-templates; never pushed)**:
  - `provenance-templates-specification/prov-template/index.html`: two rows in the table of annotations (`@inJson`, `@inJson.key`); a section **In-JSON values** (`#in-json`: what an in-JSON value and a carrier are, the refusals as MUST NOT, a carrier is open, the text of a value by RFC 8785's number rule with
    declared keys first); a section **Subtypes** in the template compiler's description (`#template-subtypes`: the catalogue entry and its rules, the typed beans and their two conversions, the `Subtypes` class, the JSON text class, the documentation, the JSON schema, the Turtle and its `tpl:` vocabulary);
    a sentence in the compiler's introduction; a line in "Changes since PROV-TEMPLATE 2014-06-07".
  - `prov-template/schemas/bindings-schema.json` (the specification's copy): `@inJson` and `@inJson.key` on the value descriptor.
  - Editor's notes on the page, as T31 did, say what disagrees: the schema's `@type` list (five types) is narrower than the compiler's (it rejects `xsd:double`, `xsd:long`, `xsd:date`, `json`); in Rust the typed bean has fields and no conversions; Python writes an absent optional value as 0; the generated JavaScript build transpiles nothing.
- **Verified, stage 6**: the page's sections, tables and lists are balanced, its ids are unique and every `#` link on it resolves; the schema parses; `ajv` accepts a bindings file with `@inJson` and `@inJson.key` against the new schema, rejects it against the schema before (additional property), and rejects `"@inJson": 3`.
- **Not verified, stage 6**: the page rendered by ReSpec (it loads ReSpec from w3.org; not opened); the bibliography entry `[[RFC8785]]` resolving; `ajv` on T36's own fixture files (they use `xsd:double`, which the schema's type list rejects, as above, and `@escape`-style members the specification's note already lists); the text of the specification read by anyone but me.
- **Stage 7, the request and the reply (part D), 2026-11-16 (committed, the commit after `97f4b566f`)**:
  - `@performative` (`request` or `reply`) on `AttributeDescriptor` (read on `NameDescriptor` only to refuse it); `PerformativeChecker` refuses, naming file, template and variable: a node, a word other than the two, an output, a value that is no input
    (a refusal the design did not list: such a value would be in neither class), a carrier that holds in-JSON values. It is allowed on an ordinary input value and on an in-JSON value. Added to `bindings-schema.json` of `prov-template`.
  - Per subtype, `<Name>Request` and `<Name>Reply` (`CompilerSubtype.generateRequestReplyClasses`), PAST classes through the existing emitters: a field per value, `into(typed)` and static `of(typed)`, no runtime class. The request has `<carrier>Other` for a carrier all of
    whose template-declared values are request values (R13); `into` copies it when present. A class is generated only when the subtype has a value of that kind.
  - Descriptions: the documentation says each value's performative and groups a subtype's values (request, reply, the service's own); the JSON schema has the definitions `<subtype fqn>Request` and `Reply` (no `isA`), and says the performative in a value's description;
    the Turtle declares `tpl:performative` and gives it to the properties of in-JSON values and, R15, of ordinary values (which are then described, their template too). Nothing is added for a catalogue without `@performative`.
  - Rust: tried, and not possible without extending the Rust emitter, which was not done: it writes `typed.f = Some(self.f.to_string())` (does not compile for an `Option` field; `cargo check`). The Rust classes are fields only, with a comment saying why.
  - Tests: `T36PerformativeTest` (12), `check_request_reply.py` and `.js`. Module: 209 tests, 0 failures (run with `-am`, so that `JsonText` is on the class path: without it the tests that compile the generated Java are skipped with a message).
  - The specification (in its own repository, committed with stage 6): `@performative` in the table and the schema, a section Performatives (`#performative`), a section Requests and replies (`#requests-replies`), a line in the changes.
- **Verified, stage 7**: T31's 25 cases (2410 files) and `CompilerTest`'s catalogue (93 files) equal the base commit's (a worktree at 0a8d9f4b1, same normalisations and method as above); the same catalogue with and without the annotation differs in exactly the four classes, `doc.html`, `schema.json` and the copy of the bindings schema;
  the Java classes compile and run (the Jackson body of the design's §12.1 cannot set a value the caller does not give); the emitted Python and JavaScript run against a stand-in typed bean; a request body is valid and invalid against the request definition (networknt); the Turtle is read by rdflib.
- **Not verified, stage 7**: the Turtle with another parser than rdflib; the request schema in jsonform; the classes in a real application's build (the first application's worked example was read, not compiled with the new classes); T33 (Python `into` copies `None` over the typed bean's map of other keys when the request has none) and T34 (no JavaScript client is built) are not fixed;
  the specification page rendered by ReSpec; `ajv` on the specification schema was run on one file with the member, accepted, and one with a wrong word, refused.
- **Stage 8, two findings of the first application, 2026-11-16 (rulings F1 and F2, Luc: "Yes, fix a node's local part (Recommended)", "Honour the declared package (Recommended)")**:
  - A subtype may fix a node input by its local part (a text without prefix): `SubtypeChecker` accepts it (an output or a non-input is still refused, with the right message), the typed bean has no field for it, `toGeneral`/`fromGeneral`/the dispatcher and the Turtle treat it as a fixed text.
  - The typed bean, the request and the reply are generated in the package the subtype declares (under `.client.integrator`), no longer in the general template's; `ConfigProcessor` registers the subtype's package, the dispatcher imports from it.
  - Tests: `T36NodeAndPackageTest` (3); T36's fixture subtypes now declare the general template's package, so the existing tests keep their paths.
  - Part E of the design (§13, the flow) is written, its rulings E1 to E6 recorded (§13.8). The flow itself is stage 9.
- **Stage 9, the flow (part E of the design), 2026-11-16 (rulings E1 to E6)**:
  - A new kind of catalogue entry, `"@type": "flow"`, a `ClientSideTemplateCompilerConfig` like the subtype (the 49 skip sites now call `TemplateConfigurationEnum.isClientSide`). It names the user subtype (`from`) and the backend subtype (`to`), the things that stood
    (`stood`: node, madeBy, addressed, identity, of), and says for each input which of six kinds it is (as asked, chained, carried over, constant, supplied, as made; and absent). `FlowModel` refuses a declaration that leaves an input out or names one twice, with the flow, the value and the places named.
  - `CompilerFlow` writes PAST: a class with `ask`, `record`, `answer`, `refused`, `failed`, one assignment per origin each preceded by a COMMENT statement naming its kind, the two guards, and an interface `<Flow>Rules` with a method per supplied value (the beans in scope as arguments). PAST needed nothing added. Java, Python, JavaScript; Rust none (E6).
  - `JsonText.text(value)` (a number or a boolean as the carrier writes it, a string as itself, null as null) in Java, the Python port and the candy (dist rebuilt), with 13 vectors (71 in all); `2.50` is `"2.5"` until a decimal type (R6).
  - The documentation lists each flow as a table of where each value comes from; the Turtle describes it (`tpl:Flow`, `tpl:from`, `tpl:to`, `tpl:origin` with `tpl:step`, `tpl:target`, `tpl:kind`, `tpl:source`; the names are mine); nothing in the JSON schema. The project schema has the entry.
  - Tests: `T36FlowTest` (12) and `T36FlowFixture`: the generated Java compiled and run against stand-in rules and previous records (each kind, the open keys copied and the act's not, the guards, the replies, a changed price changes exactly the two values that came from it), the kinds beside the assignments in Java, Python and JavaScript, the Python and JavaScript parsed, the documentation, the Turtle read by rdflib, a catalogue without the entry unchanged but for the documentation, 37 refusals. `T36NodeAndPackageTest` has a fixed `xsd:int` node.
  - The real case: the first application's flow, written in this declaration against a copy of its catalogue in a scratch directory, generates the 31 assignments of the hand pattern and compiles against the beans generated for it.
- **Verified, stage 9**: T31's 25 cases (2410 files) and `CompilerTest`'s catalogue (93 files) equal the base commit's (a worktree at 0a8d9f4b1, same normalisations and method as above); the module's 226 tests pass.
- **Not verified, stage 9**: the emitted Python and JavaScript flows are parsed, not run (T33 spoiled the Python guards and T34 stopped a JavaScript client: both fixed and retired 2026-11-19; still parsed, not run); the flow was not run against a store; `of` on a stood thing, two flows in one catalogue and a user subtype with no reply value are not tested; the Turtle with another parser than rdflib; the table in a browser; the specification page rendered by ReSpec.
- **Verified, stage 4**: catalogues without a subtype are unchanged, Python files included (T31's 25 cases, 2410 files, and `CompilerTest`'s 93 source and Python files, against the base commit, as above).
- **Not verified, stage 4**: the generated jsweet client project built as a whole (T34); numbers beyond 2^53 (the vectors avoid them: Java and Python read them exactly, JavaScript cannot); a JavaScript or Python `float` for `xsd:float` (they have one number type; Java's `Float`
  writes its own shortest digits).
- **Not verified, stage 3** (now partly checked, see stage 4): the Python and JavaScript output of the typed bean (stage 4: it shows `.put(` on a map, `== 0` for null (T33), and an import of its own class, which are emitter matters), the generated project built by Maven
  with the new prov-model (not installed to `~/.m2`: the tests run in one reactor with prov-model), Rust beyond the single file.
- **Verified, stage 2**: a catalogue with two subtype entries (before and after the simple template, and with a composite beside
  them) generates the same tree as without them, file for file. Taking the skip out of one loop makes that test fail. And a
  catalogue using none of T36 compiles as before: T31's 25 generated cases (2410 files) and `CompilerTest`'s catalogue (93 source
  files) equal the base commit's after the earlier normalisations and the generators' own "at line N" comments, which my inserted
  lines shift.
- **Not verified, stage 2**: the project schema was only checked as JSON, not run through `ajv` (the plugin's `validate-catalogue`).
- **Verified, 2026-11-16** (stage 1): with in-JSON values added to a carrier of T31's approval template, the generated tree differs from
  the tree without them in exactly `doc.html` and `schema.json` (apart from the verbatim copy of the bindings file), and no
  other generated file mentions an in-JSON value's name. And a catalogue using none of T36 compiles as before: T31's 25
  generated cases (2410 files) and `CompilerTest`'s catalogue (93 source files) are identical to the base commit's, run
  in a second worktree at 0a8d9f4b1 and compared after the normalisations of T31's R14 (build date, `tmp_Conv`
  counters, JSON key order) and the absolute path of the run.
- **Not verified**: the Python, JavaScript and Rust trees of the second comparison beyond what the first two lists cover
  (the Python files of `CompilerTest`'s catalogue are in it; Rust and jsweet output are not generated by either).
  A reader of a `cbindings` file outside the compiler (the webjar copies it verbatim, with the `@inJson` entries).

**Checked 2026-12-22** on the branch `claude/t50-generated-python-8deb06`: the project schema through `ajv`, not done at stage 2, on the 45 catalogues found on this machine. It had faults, now fixed: only the *first*
template of a catalogue was checked (`"items": [...]` describes the elements by position; the same for `sharing`, `search` and others); `@type` could be any text; `interfaces` of a simple template was
refused, though the compiler reads it; `script`, `script_dir`, `jsweet`, `jsonschema` and `documentation` were required, though the compiler does without. No catalogue that was valid is now
refused; the blog's catalogues are now valid. `CatalogueSchemaTest` fails with the earlier schema. Still refused, as before: two catalogues in an old format, and one whose `sql.tables` have no
`created_at` (whether the compiler needs it was not looked at).

---



### ⬜ T30: ttf execution: one dot run per layout

**Priority**: ⬜ BACKLOG.  **Category**: Template / Build.
**Filed 2026-10-24**, what T29 (`DONE.md`) left: after it, the time of a template tasks file is the `dot` runs that remain,
one per image output, overlapping where the cores allow.

- One `dot` run per layout: png and svg (and qualified.png/qualified.svg) of a document share a layout; `dot -Tpng -o a.png
  -Tsvg -o b.svg f.dot` lays out once — `ProvToDot` would gain a multi-output `convert`, and the tasks a way to group the
  formats sharing a `ProvToDot` configuration (prov-template does not depend on prov-dot: a small interface in prov-model,
  or a `layoutKey` on the serialiser). In provenance-templates-library ~265 pairs, so half the process starts; the gain is
  the process start and the layout, dearer on macOS, smaller when the renderings already run concurrently.
- `validate-ttf` (`TtbSchemaValidator`) starts one `ajv` (node) process per ttf, 26 per build in the library's first
  execution: validate every ttf in one `ajv` run (`-d` repeated), or in the JVM with networknt, which `SchemaCheck` already uses.
- `ProvToDot.convert(Document, OutputStream, type, title)` neither drains nor waits on `dot`'s stderr: a chatty `dot` could
  block on a full pipe, more so now that several run at once; redirect stderr or read it on a thread, and `waitFor`.
- `MergeTask` re-reads its inputs from disk although the tasks that generated them left them in the executor's document cache;
  reading them is cheap (~1 s in all) and `IndexedDocument.merge` may mutate the statements it is given, so leave as is unless profiled.
- The library's `pom.xml` also runs 47 `provconvert` executions and 24 `exec` ones at `test`; they are outside the ttf path
  and were not measured.

**DoD.** The png and svg of one document come from one `dot` run; `validate-ttf` starts one process per batch; the timing
harness of T29 (a `BatchExecutor` subclass timing tasks and serialisers) shows the ttf time as the necessary `dot` runs.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`, the first three points. The formats with one layout (png, svg) come from one run of `dot` (`LayoutSerialiser` in
prov-model, implemented by prov-dot's `ProvSerialiser`, grouped by the tasks' `BatchExecutor`); `validate-ttf` runs `ajv` once; `ProvToDot` waits for
`dot`, reads its messages, and **reports its failure**, where one got an empty file. *Checked*: the tasks files `ttf-generic.json` and `ttf-pg.json` make 8 runs
instead of 13, with identical images; `DotRunTest`; `ajv` with three files, one of them invalid. *Not checked*: the timings on provenance-templates-library,
and the plugin's goals in a build. The last two points are as they were.

---

### 🟡 T28: The Browser tab checks every record's hash at once

**Priority**: 🟡 MEDIUM.  **Category**: Service / Dashboard.
**Filed 2026-10-16** (found retaking the book's Browser screenshots, `book-ptm/project/service-book/src/test/js/fs.screenshotter.js`, Luc: "add this task in the provtoolbox todo").

**What happens.** `forms.html` (`modules-tools/prov-template-archetype/src/main/resources/archetype-resources/__rootArtifactId__-service/src/main/webapp.filter/forms.html`),
`submitBrowse()`: the records come back from `POST provapi/templates/records` and fill a DataTable whose hash column renders
through `cleanSignature()`, which calls `getRecordAsCsv()` the first time it sees a signature — one `GET provapi/template/<template>/<id>.csv`
per record, the page re-hashing the first CSV line and appending a green tick or a red cross to the signature's `div`.
DataTables renders every row when the table is built (no `deferRender`), so every record of the result is fetched at once,
not only the ten on the page.

**Measured** on the book service (`localhost:7075/book`, 2026-10-16), base relation `activity`, limit 10000, To date
2026-10-15: 1,959 rows, ~1,800 CSV requests sent in one go; headless Chromium completed ~1,400 and failed ~400 with
`net::ERR_INSUFFICIENT_RESOURCES`. The failed ones included the rows on screen, which stayed with no tick or cross for good:
`xhr.onerror` only logs, `seen[sig]` stays undefined and nothing retries. A desktop Chrome showed the ticks for the same query,
so whether the rows on screen survive depends on the browser and the order the requests come back.

**Also seen in the same session** (to be confirmed, not yet diagnosed):
- With a limit, the records list keeps the *oldest* N records from the From date, while the table sorts newest first — with
  limit 100 or 1000 the first page showed records from March 2026, not the latest ones.
- Records before 2026-05-01 do not reproduce their hash (red crosses); those of 2026-05-01 and later do.
- Composite rows (`org.openprovenance.templates.fs.FileTransformingComposite`) have no hash and widen the `table_name` column.

**Workaround in place** (book scripts only): `fs.screenshotter.js` / `fs.browser.screenshotter.js` wait for the verdicts and,
after 15 s, rerun the page's own `getRecordAsCsv` for the rows on screen still without one (`waitForHashVerdicts`).

**Fix (proposed).** Check only what is drawn: compute the verdicts on the table's `draw` event for `rows({page: 'current'})`
(with `deferRender: true`), keeping `seen` as the cache; or queue the checks with a small number in flight. Either way, a
failed check should be shown (and retried), not left blank.

**DoD.** With ~2,000 records listed, every row on screen gets its tick or cross in headless Chromium without the book
script's recheck, the page sends at most a page's worth of checks per draw, and a failed check is visible as such.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`: the hashes are checked when their rows are drawn, one request for each row of the page; a check that failed
shows an orange question mark, and the next draw tries it again. With a limit, the list is of the *latest* records (`TemplateQuery`: the query grouped
and limited without an order). A record with a line break in a text is read to its end, where it had a cross before. *Checked* in the built-in browser
(Chromium), with the page's functions in a small page and 2,000 records: 10 requests for the first page instead of 2,000; the record changed in the
store has a cross, the others a tick; with the requests failing, ten question marks, and ten ticks once they work. *Not checked*: the whole dashboard, and
the book's service. *Left*: the hashes of before 2026-05-01 that are not reproduced (not looked at: it needs the book's store), and the composite rows.
**For the book's scripts**: `getRecordAsCsv` is gone, and with it the need for `waitForHashVerdicts`.

---

### 🟡 T26: log2prov cannot read composite template records

**Priority**: 🟡 MEDIUM.  **Category**: Template compiler / log2prov.
**Filed 2026-10-09** (found from provenance-templates T-5).

1. Generated `Init` (`CompilerBuilderInit.generateInitializer`) sizes `builders`/`typeManagers` for every
   catalogue entry but fills only the simple templates; composite slots stay `null`, and
   `FileBuilder.registerBuilders` calls `Class.forName(null)` → `NullPointerException` (`FileBuilder.java:178`).
   Repro: `provconvert -infile x.csv -log2prov org.openprovenance.templates.catalogue.transport.Init -outfile x.provn`
   with provenance-templates-library on the classpath (transport catalogue: 9 slots, 7 filled,
   `packing_composite`/`unpacking_composite` null) dies before reading a line. Fix: skip null slots at least,
   and emit a FileBuilder for composites.
2. A composite record's first field is the fully qualified name (`logPacking_composite` writes
   `org.openprovenance.templates.transport.PackingComposite`), but `FileBuilder.registry` is keyed by
   `getName()` (`packing_composite`); simple records use the name. Make them agree.
3. Composite `args2csv` (`CompilerCommon.generateCommonCSVConverterMethod`) joins header and element records
   with a literal two-character `\n` (`sb.append("\\n")` in the generated source), so `FileBuilder.reader`'s
   `CSVParser` sees one record with fields run together (`type\npacking`, ...). Emit real line breaks
   (or one record per element tied to the header) and have the reader regroup them.
**From T32 (2026-11-11, retired):** `FileBuilder.registerBuilders` skips a null slot with a warning (item 1's
trivial part), and the registry is keyed by fully qualified name and short name (item 2, once composites have a
builder). Still open here: a FileBuilder for composites, the composite `toBean`'s `List<Object[]>` parameter (log2prov's
proxy calls it with an `Object[]`), the literal `\n` in composite records.
DoD: a log of `packing_composite` records round-trips through `-log2prov` to the same PROV as the composite's expansion.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. There is no builder for a composite, as its provenance is that of its elements: the generated `Init` declares each composite
(`FileBuilder.registerComposite`: qualified name, short name, template of the elements), so its slot is gone, and log2prov takes its record for a header and reads the elements' records
as any others. The generated Java and Python clients write real line breaks between the records; logs with the literal `\n` of earlier clients are still read, and the service splits
both forms. *Checked*: `T26CompositeLogTest` (t50's composite, not `packing_composite`): the elements logged by a composite, and logged by themselves, give the same documents, one for
each element; `CompositeCsvLinesTest`. The hash of a composite's elements is that of each element's line, without separators, so it does not change. *Not checked*: the transport
catalogue; the SQL and kernel outputs of log2prov on a composite log.

---

### ⬜ T21: Bindings files in yaml format

**Priority**: ⬜ BACKLOG.  **Category**: Templates / Bindings.
**In TODO.md by 2026-05-24.**

Accept bindings files in yaml format, update schema validation, and add -bindingsformat option to template instantiation, update service instantiation page, change chapter 5 book entry.

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. Bindings in yaml are read by `provconvert` (`-bindformat yaml`, an option that existed and did nothing; by default
the extension `.yaml` or `.yml` decides), by the tasks files (extension), and by the translator's instantiation form (what does not start with `{` is
taken for yaml; the page says so). `validate-bindings` converts them to JSON for `ajv`. A key with an at sign must be quoted: `"@id": ex:a`. *Checked*:
`BindingsFormatTest`; the same document from both formats, on the command line and from the service. The service stored, and served as `/bindings`,
bindings without their variables, in either format: also fixed. *Left*: the compiler's `cbindings` are JSON only; **chapter 5 of the book** (Luc).

---

### ⬜ T2: TableConfigurator generic per method

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler.
**In TODO.md by 2026-04-15.**

template-compiler: Revisit TableConfigurator so that generic type is per method, rather than class level, allowing unnecessary casts.

```
public interface TableConfigurator {
  <T>T pg_capturing(Pg_capturingBuilder builder);
}

public class CsvConfigurator4Outputs implements TableConfigurator {
/**
* Gets configuration
* @param builder builder for template pg_capturing
* @return String[]
  */
  public final Function<Pg_capturingOutputs, String> pg_capturing(Pg_capturingBuilder builder) {
  // Generated by class org.openprovenance.prov.template.compiler.CompilerConfigurations, method generateConfigurator;
  // in file CompilerConfigurations.java, at line 114;
  return o -> o.process(builder.aArgs2CsVConverter);
  }
  ...
}
```

**Looked at 2026-12-22, not built; to be closed if Luc agrees.** The form above compiles, but with an *unchecked* warning for each method of each configurator (a plain method that
implements a generic one). What it would remove is few casts: those in the generated configurators (`((XBuilder) builder)...`, `((XBean) o)`) come from `Function<Object,String>`, the
common type that the dispatcher's maps need. What it would lose is the check of `Logger.initializeBeanTable(TableConfigurator<T>)`: with a type for each method nothing ties the
map's type to the configurator, and in a trial a `Map<String,String>` filled with functions was accepted by the compiler and failed with a `ClassCastException` when read. It would
also break the hand-written configurators of the users' projects (`implements TableConfigurator<...>`).

---

### ⬜ T3: script.sh points to the proper library

**Priority**: ⬜ BACKLOG.  **Category**: Template compiler / Build.
**In TODO.md by 2026-04-15.**

script.sh in prov-template-compiler needs to point to the proper library

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`. The script named three jars, of which `<name>-<version>.jar` never exists (that project has only modules). It now names the
two there are, says which one is missing, and takes other jars from `TEMPLATE_LIBRARY`, for a catalogue compiled into a library with its own name
(as `prov-template-library`); `PROVCONVERT` can be set too. It uses bash, which its arrays need. *Checked*: `T54NoScriptTest`, with a stand-in for
`provconvert`.

---

### ⬜ T4: No delegation without delegate and responsible

**Priority**: ⬜ BACKLOG.  **Category**: Template service / Store.
**In TODO.md by 2026-04-15.**

should not insert delegation if delegate/responsible empty

```sql
INSERT INTO
__PROV_DELEGATION (delegate, delegate_rel, responsible, responsible_rel, activity, activity_rel, template, template_id, rel) VALUES
(,'agent',,'agent',1517,'activity','plead_filtering',152,'--0--');
```

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`: no row of `__PROV_DELEGATION` when the record has no delegate or no responsible (`RelationMapping`); before, a row with
a null. An end that is not a variable of the template is still written as null. The other relations are as they were. *Tests*: `DelegationRowsTest`.
*Left*: the rows already in the stores: `DELETE FROM __PROV_DELEGATION WHERE delegate IS NULL OR responsible IS NULL` removes them, but also those of the
templates with an agent that is not a variable.

---

### ⬜ T5: PC1FullTest in prov-dot

**Priority**: ⬜ BACKLOG.  **Category**: prov-dot / Tests.
**In TODO.md by 2026-04-15.**

PC1FullTest.java in prov-dot no longer working

**Works, 2026-12-22**: the test passes as it is, with graphviz 14.1.5 and JDK 25 (its drawings were not looked at). For Luc to retire.

---

### ⬜ T6: Upgrade Scala

**Priority**: ⬜ BACKLOG.  **Category**: Build.
**In TODO.md by 2026-04-15.**

upgrade scala version

**Done already**: `pom.xml` has Scala 3.9.0, the latest LTS (noted 2026-12-22). For Luc to retire.

---

### ⬜ T7: templateIT fails with Mongo

**Priority**: ⬜ BACKLOG.  **Category**: Template service / Tests.
**In TODO.md by 2026-04-15.**

templateIT fails when service is usign mongo.

**Works, 2026-12-22**: the test is `InstantiaterIT` now. It passes, and the 159 tests of `TranslateIT` too, on the translator service with MongoDB 6.0
and Redis 8, in containers made for the test. On the way: **`mongo_port` was ignored**, and the port always 27017; fixed on the branch `claude/t50-generated-python-8deb06`. The unit tests of
`prov-storage-mongodb` write to `localhost:27017`, whatever is there: not run, and not changed.

---

### ⬜ T8: DeleteJob and Redis

**Priority**: ⬜ BACKLOG.  **Category**: Service / Storage.
**In TODO.md by 2026-04-15.**

Template expansion fails to clear one of the provn files (the original template)

```agsl
06:01:18.861 [main] INFO  org.openprovenance.prov.service.translator.StorageConfiguration - Configuration --- {PSERVICE_DEL_PERIOD=600, PSERVICE_REDIS_PORT=6379, PSERVICE_DBNAME=prov, PSERVICE_STORAGE=fs, PSERVICE_INDEX=redis, PSERVICE_AUTODELETE=true, PSERVICE_CACHE=200, PSERVICE_REDIS_HOST=localhost}
```
```
6:21:41.389 [DefaultQuartzScheduler_Worker-6] ERROR org.quartz.core.JobRunShell - Job graph.r26572 threw an unhandled Exception: 
redis.clients.jedis.exceptions.JedisConnectionException: java.net.SocketTimeoutException: Read timed out
    at redis.clients.util.RedisInputStream.ensureFill(RedisInputStream.java:201) ~[jedis-2.8.1.jar:?]
    at redis.clients.util.RedisInputStream.readByte(RedisInputStream.java:40) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Protocol.process(Protocol.java:141) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Protocol.read(Protocol.java:205) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Connection.readProtocolWithCheckingBroken(Connection.java:297) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Connection.getBinaryMultiBulkReply(Connection.java:233) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Connection.getMultiBulkReply(Connection.java:226) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Jedis.hmget(Jedis.java:671) ~[jedis-2.8.1.jar:?]
    at org.openprovenance.prov.storage.redis.RedisDocumentResourceIndex.get(RedisDocumentResourceIndex.java:85) ~[prov-storage-index-redis-2.0.0-SNAPSHOT.jar:?]
    at org.openprovenance.prov.service.core.jobs.JobDeleteDocumentResource.execute(JobDeleteDocumentResource.java:37) ~[prov-service-core-2.0.0-SNAPSHOT.jar:?]
    at org.quartz.core.JobRunShell.run(JobRunShell.java:202) [quartz-2.3.2.jar:?]
    at org.quartz.simpl.SimpleThreadPool$WorkerThread.run(SimpleThreadPool.java:573) [quartz-2.3.2.jar:?]
Caused by: java.net.SocketTimeoutException: Read timed out
    at java.net.SocketInputStream.socketRead0(Native Method) ~[?:?]
    at java.net.SocketInputStream.socketRead(SocketInputStream.java:115) ~[?:?]
    at java.net.SocketInputStream.read(SocketInputStream.java:168) ~[?:?]
    at java.net.SocketInputStream.read(SocketInputStream.java:140) ~[?:?]
    at java.net.SocketInputStream.read(SocketInputStream.java:126) ~[?:?]
    at redis.clients.util.RedisInputStream.ensureFill(RedisInputStream.java:195) ~[jedis-2.8.1.jar:?]
    ... 11 more

```


```agsl
org.quartz.SchedulerException: Job threw an unhandled exception.
    at org.quartz.core.JobRunShell.run(JobRunShell.java:213) [quartz-2.3.2.jar:?]
    at org.quartz.simpl.SimpleThreadPool$WorkerThread.run(SimpleThreadPool.java:573) [quartz-2.3.2.jar:?]
Caused by: java.lang.ClassCastException: class java.lang.Long cannot be cast to class java.util.List (java.lang.Long and java.util.List are in module java.base of loader 'bootstrap')
    at redis.clients.jedis.Connection.getBinaryMultiBulkReply(Connection.java:233) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Connection.getMultiBulkReply(Connection.java:226) ~[jedis-2.8.1.jar:?]
    at redis.clients.jedis.Jedis.hmget(Jedis.java:671) ~[jedis-2.8.1.jar:?]
    at org.openprovenance.prov.storage.redis.RedisDocumentResourceIndex.get(RedisDocumentResourceIndex.java:85) ~[prov-storage-index-redis-2.0.0-SNAPSHOT.jar:?]
    at org.openprovenance.prov.service.core.jobs.JobDeleteDocumentResource.execute(JobDeleteDocumentResource.java:37) ~[prov-service-core-2.0.0-SNAPSHOT.jar:?]
    at org.quartz.core.JobRunShell.run(JobRunShell.java:202) ~[quartz-2.3.2.jar:?]

```

**Built 2026-12-22** on the branch `claude/t50-generated-python-8deb06`, two causes. (1) The entry of the original template was not put back in the index with its storage id (`ActionExpand`): with
Redis, the job found it empty and left the document in the store, which is the file of this task. (2) The threads of the requests and the job shared one
Redis connection, hence the `ClassCastException` and the time-outs: each operation now takes one from the pool. *Checked*: the translator service with
Redis, MongoDB and a deletion after 4 s: one entry and one document stayed before, none after; `RedisConcurrencyIT` (needs `-Dtest.redis.port`) fails
before and passes after. *Left*: what earlier versions did not delete is still in the stores.
