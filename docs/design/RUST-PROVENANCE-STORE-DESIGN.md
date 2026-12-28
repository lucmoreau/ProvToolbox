# A provenance store in Rust: design

Status: **approved by Luc 2026-12-23, with the rulings of §2 and §13; built, stage by stage, to the board (2026-12-23): the "as built" parts of §4 to §10 say what
was made and compared. Q14–Q24 of §13, met on the way, await a ruling.** The guide is `modules-rust/README.md`. The questions for Luc are numbered Q1–Q12 in §13, each with
a recommendation; the design below is written as if every recommendation were accepted.
Companion: [RUST-PROVENANCE-STORE-BOARD.md](RUST-PROVENANCE-STORE-BOARD.md), the stages, their tests and the branch rule.
Grounded in `development2_0` at 11b50b501. §12 says what was tried and what was not.

Abbreviated paths:
`compiler/` is `modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/`;
`service/` is `modules-services2/service-templates-core/src/main/java/org/openprovenance/prov/service/core/`.

## 1. Goal and scope

A provenance store written in Rust that:

1. **records templates**: takes the beans that the template compiler generates in Rust, and stores them;
2. **answers a set of core queries** about what it stored: records, searches, traversals, named SQL queries.

**In scope**

- Every template that the compiler can compile, simple or composite, with its shared ids, `@unique` keys, SQL types and privacy
  annotations.
- Use as a **library**, inside a Rust program, and as a **server**, over HTTP.
- The compiler changes that this needs.

**Out of scope**

- The endpoints that exist for the interactive pages (`forms.html`, `form2.html`): visualisations, plots, activity counters.
- Explanations: the store writes none. (Since 2026-12-25 the server can ask a program of the deployment for one, §8.4.)
- The expansion of a record into a PROV document (PROV-N, JSON-LD, SVG). It needs PROV documents in Rust, which ProvToolbox did
  not have (Q8). *Built since, 2026-12-25*, to a design of its own: [RUST-PROV-DOCUMENTS-DESIGN.md](RUST-PROV-DOCUMENTS-DESIGN.md).
- CSV submissions (Q9).
- Replacing the Java service. It stays, and the two can work on the same database.

## 2. The design in one page

```
   catalogue (templates + configuration)
        │  prov-template-compiler
        ├────────────► SQL script            (as today, one correction: §6.3)
        ├────────────► Rust beans            (as today, in a crate that compiles: §4.1)
        ├────────────► catalogue descriptor  (NEW, JSON: §4.2)
        └────────────► impl TemplateInput    (NEW, Rust: §4.3)

   Rust program ──typed beans──►┌──────────────────────┐
                                │  provstore (library) │──bound parameters──► PostgreSQL
   HTTP client ──JSON──►┌───────┴──────┐               │                         ▲
                        │ provstore-   │  recording    │                         │ same schema,
                        │ server       │  queries      │                         │ same functions
                        └──────────────┴───────────────┘                    Java service
```

| | Decision | Section |
|---|---|---|
| D1 | PostgreSQL, with the schema and the functions that the compiler already generates. No second schema. | §3 |
| D2 | The store is **generic**: it is driven by a catalogue descriptor written by the compiler, not by code generated per template. | §4.2 |
| D3 | The Rust API is **typed** by a small generated trait, and **fallible**: every call returns a `Result`. | §4.3, §5 |
| D4 | Every value is a **bound parameter**. No value is ever written into the text of a statement. | §6.1 |
| D5 | A submission is **one transaction**: record, index, hash and relations are committed together or not at all. | §6 |
| D6 | The elements of a composite are answered **in the order they were sent**. Today's SQL does not ensure it. | §6.3 |
| D7 | The hash of a record is **the one the Java service computes**. | §6.5 |
| D8 | The server speaks the Java service's protocol for the endpoints it has. | §8 |
| D9 | The traversal SQL has **one source**, read by both stores. | §7.3 |

### Rulings (Luc, 2026-12-23)

| | Ruling |
|---|---|
| D1 | Yes, absolutely. |
| D2 | Yes: generic, like the Java one. |
| D3 | The generic typed trait (§4.3), with the JSON call underneath and the adapter to the existing generated traits. The options not taken: JSON only; the existing traits alone, which cannot report an error; generated code per template. |
| D4 | Yes. |
| D5 | Yes, if it is the same approach as Java. It is, for the Java service configured with a connection pool (`jdbc.pool.size`). |
| D6 | Yes. |
| D7 | Yes. |
| D8 | Yes: entire compatibility for the endpoints that the two servers share. |
| D9 | Yes. |

## 3. Storage: the compiler's PostgreSQL schema (D1)

The compiler writes one SQL script per catalogue. It creates a table and an insert function for each template
(`insert_<template>`), and for each composite an array insert, a linker table and `insert_<composite>_and_linker`; it also
creates `record_index` (owner, submission key, hash), `access_control`, and the search functions. The Rust store loads that script
and calls those functions.

Why not a schema of its own, or an embedded database:

- The rules for allocating and sharing identifiers are in those functions. A second implementation would drift from the first.
- The Java and the Rust store can open the **same database**, so the Java service is the reference in the tests (§10).
- The traversals and all named queries are PostgreSQL.

What the script does not create is created today by the Java service when it starts. The Rust store must do the same:

| Object | Today | Rust store |
|---|---|---|
| `__PROV_DERIVATION`, `__PROV_GENERATION`, … | `service-templates-core/src/main/sql/utils.sql` | same file |
| Unique indexes for `@unique` | `TemplateQuery.generateUniqueIndexes` | from the descriptor. **Required**: the insert function of a `@unique` template has an `ON CONFLICT` clause that fails without its index |
| `predecessor_table`, `backward_dispatch`, traversal functions and indexes | `TemplateQuery` | §7.3 |
| `record_index.signature` | `ALTER TABLE`, when signing is configured | not created (Q10) |

**Installing is explicit**: `Store::install(config, catalogue, sql)` in the library, `provstore-server install` or `--install` for the server. A store that is
only opened changes no definition; it checks that the objects it needs exist and names those that are missing. A program must be
able to run with a database role that cannot create tables.

*(As built in RS6.)* `install` runs, in one transaction: the script of the tables of relations (the Java service's own file,
`utils.sql`, embedded in the crate), the catalogue's SQL script, and a `CREATE UNIQUE INDEX` for the unique variables of each
template, unless its table already has a unique index on those columns. All of it or nothing; installing again changes no
definition and no data, and a store that is open meanwhile goes on. The generated crate embeds the catalogue's script as
`catalogue::SQL`, beside `catalogue::DESCRIPTOR`: a program that has the crate needs no other file to install its catalogue.
What the Java service installs for traversals is added in RS9.

## 4. What the compiler must provide

### 4.1 A Rust crate that compiles

With `rust_dir` set, the compiler writes Rust beans. Around them, `RustProjectGenerator` writes a project that works for one
catalogue only: the output directory is fixed (`target/generated-rust`, whatever `rust_dir` says), the crate is always
`transport_template_library`, only the first catalogue of a JVM gets a project, and `Cargo.toml` declares a `src/main.rs` that is
not written for other catalogues. For the *plead* catalogue of `prov-template-library`, `cargo` stops there:

```
couldn't read `src/main.rs`: No such file or directory
```

With the `[[bin]]` section removed, the same generated code compiles as a library (§12). So the beans are sound and the project
around them is not. The correction: the project is written in `rust_dir`; the crate is named after the catalogue, or by a new
optional entry `rust_crate`; it is a library; each catalogue of a run gets its own; the example `main.rs` is written only for the
catalogue it belongs to; and `cargo` is not run by the generator unless asked.

### 4.2 The catalogue descriptor (D2)

One JSON document per catalogue, written next to the SQL script (`x.sql` gives `x.catalogue.json`) and embedded in the generated
crate (`catalogue.json`, and `catalogue::DESCRIPTOR`). It says what a generic store must know, and nothing that it can compute.
Its format has a JSON schema, `schema/catalogue-descriptor-schema.json` in the compiler's resources. *(As built in RS3; the sketch
this section first had used other names.)*

```json
{
  "descriptor_version": 1,
  "name": "template_library",
  "root_package": "org.openprovenance.prov.template.library.plead",
  "sql_file": "prov-template-library-plead.sql",
  "search": ["activity", "file", "agent"],
  "base_relations": ["file", "agent", "activity", "method"],
  "templates": {
    "org.openprovenance.prov.template.library.plead.PleadTransforming": {
      "name": "plead_transforming",
      "kind": "simple",
      "outputs_class": "org.openprovenance.prov.template.library.plead.client.integrator.Plead_transformingOutputs",
      "variables": [
        {"name": "transformed_file", "sql": "transformed_file", "input": false, "output": true, "node": true,
         "type": "Integer", "sql_type": "INT", "conversion": null, "table": "file",
         "stored": true, "logged": true, "unique": false, "privacy": null, "compulsory": false},
        {"name": "start", "sql": "_start", "input": true, "output": false, "node": false,
         "type": "String", "sql_type": "timestamptz", "conversion": "timestamptz", "table": null,
         "stored": true, "logged": true, "unique": false, "privacy": null, "compulsory": false}
      ],
      "nodes": [1, 3, 4, 5, 6, 7],
      "semantic_type": null,
      "relations": {"PROV_USAGE": {"--0--": [7, 3]}},
      "successors": {"3": [1]},
      "typed_successors": {"3": [1, 9]}
    },
    "org.openprovenance.prov.template.library.plead.PleadTransformingComposite": {
      "name": "plead_transforming_composite",
      "kind": "composite",
      "consists_of": "org.openprovenance.prov.template.library.plead.PleadTransforming",
      "sharing": ["transformed_file", "transforming"],
      "linker": "plead_transforming_composite_linker"
    }
  }
}
```

- **`variables`** are in the order of the record: of the table's type, of the CSV line that the hash covers (§6.5), and of the
  positions in the other tables, which count from 1 (0 is `isA`), as in the generated Java.
- The parameters of the insert function are the variables that are `input` and `stored`, in that order, each named `input_<sql>`;
  the function answers `id` and then the `output` variables. RS3 checked this against what PostgreSQL reports (`pg_proc`).
- **`stored`** and **`logged`** are false for a variable that a privacy annotation keeps out of the store, or out of the line: it
  is then not a parameter of the insert function, or its field of the line is empty. **`privacy`** names the annotation
  (`transient`, `pseudonym`).
- **`conversion`** is how a text is stored (`nullableTEXT`, `nonNullableTEXT`, `timestamptz`, `date`, `json`).
- `relations`, `successors` and `typed_successors` are the tables of the generated builders (`__relations`, `__successors`,
  `__successors2`), collected in `CompilerCommon` as the builders are generated.
- **`outputs_class`** is the Java class of the template's bean of outputs: the answer to a composite names it for its elements
  (`consistsOf`), as the Java store's answer does. Null for a catalogue without `integrator`.
- A reader refuses a descriptor of another version, one with a field it does not know, and a composite whose elements' template is
  not in the catalogue.

Why a descriptor and not generated Rust code per template, as in Java: the logic exists once, is tested once, and does not grow
with the catalogue. A server can also read it when it starts, so **one server binary serves any catalogue** without a Rust
compiler.

### 4.3 The generated trait (D3)

The one thing generated per template is the link from an input bean to its output bean:

```rust
impl TemplateInput for PleadTransformingInputs {
    type Outputs = PleadTransformingOutputs;
    const TEMPLATE: &'static str = "org.openprovenance.prov.template.library.plead.PleadTransforming";
}
```

`TemplateInput` must be known to both the generated crate and the store. It lives in a very small crate, `provstore-api`, with the
descriptor's types and no dependency but `serde`. The generated crate depends on it under a cargo feature, `store`, so a program
that only wants the beans takes nothing more.

## 5. The library

Three crates (names: Q3):

| Crate | Content |
|---|---|
| `provstore-api` | the trait, the descriptor's types |
| `provstore` | the store: open, install, record, query |
| `provstore-server` | the HTTP server, a thin layer on `provstore` |

```rust
let store = Store::connect(config, Catalogue::from_json(plead_catalogue::DESCRIPTOR)?).await?;

let made: Recorded<PleadTransformingOutputs> = store
    .record(&inputs, &Submission::by("joe").key("order-17"))
    .await?;

made.outputs.i_d;      // the record's id
made.replayed;         // true if the key had been used: this is the first answer again
made.hash;             // the digest stored with it
```

- **Untyped entry**: `record_json(&Value, …)`, for a bean that arrives as JSON. The typed call goes through the same path, so there
  is one implementation of recording.
- **Several records in one transaction**: `store.transaction(…)`. The typed and untyped calls exist on it too.
- **Asynchronous**, on `tokio`, with a blocking façade for programs that are not (Q4).
- **The generated traits** `InputOutputProcessor` and `TemplateInvoker` return an output and no `Result`; a store behind them can
  only panic when the database fails. An adapter is provided for the code that already uses them, its behaviour is documented,
  and new code uses `record` (Q5).

Errors are one enum, whose cases a caller can act on:

| Error | Meaning | HTTP |
|---|---|---|
| `UnknownTemplate` | `isA` names no template of the catalogue | 400 |
| `Invalid` | a value of the wrong type, no value for a variable that must have one, an unknown field | 400 |
| `ReshapedResend` | the key names a composite with another number of elements, or a record of another template | 409 |
| `NotFound` | no such record, or not visible to this principal (not distinguished, so as not to reveal it) | 404 |
| `Unsupported` | the template has a value that the store cannot hash as the Java store does (§6.5): nothing is recorded | 501 |
| `Catalogue` | the descriptor and the database do not agree: another catalogue's functions, or none | 500 |
| `Database` | PostgreSQL refused or is unreachable; carries the SQLSTATE | 500 / 503 |

*(As built in RS5 and RS6.)* `Invalid` also covers what PostgreSQL itself refuses as a value: a date that is not one, a NOT NULL or
CHECK constraint, such as the form of a pseudonym. A record without a value for a compulsory variable, and an element of a composite
without a token for a variable that its elements share, are refused as the Java store refuses them, in its words
(`The variable file has no value, in a record of template plead_transforming`). The store is stricter than the Java service on two
points: a field that is no variable of the template, and a text where a number is declared, are `Invalid`; the Java service ignores
the first and converts the second.
`Store::connect` checks the database against the descriptor: the tables and their columns, the tables of the relations that the
catalogue has, the index of the submission keys, the indexes of the unique variables, and each insert function (`pg_proc`: names,
order, types). It refuses to open on a difference, and its error names everything that is missing or different.

## 6. Recording

### 6.1 Values (D4)

The Java code composes the text of each insert, value by value. The Rust store sends the values as parameters:

- **Simple template**: `insert_<t>($1::text::int, $2::text::timestamptz, …)`. A value travels as text and PostgreSQL converts it
  to the declared type, so a date is read by the same parser as in Java.
- **Composite**: one JSON parameter, turned into the `<t>_type[]` that the function takes, with
  `jsonb_populate_record` and an explicit order. One parameter whatever the number of elements: PostgreSQL accepts at most 65,535.

The conversion rules are those of `sqlConversionFor` in the compiler: a missing text is stored as an empty one, unless it is
declared `nonNullableTEXT`, which is an error; a missing number or date is null.

### 6.2 One submission

In one transaction (D5):

1. call the insert function; it allocates the ids and returns the outputs;
2. insert the `record_index` rows: for a composite, one per element, and one for the composite, which carries the submission key;
3. read the record back, compute its hash (§6.5), store it;
4. insert its PROV relations in the `__PROV_*` tables, by the rules of `RelationMapping`.

Steps 1 and 2 are one statement, as in Java.

*(As built in RS6, from what the Java store does, which the comparison of §10 showed.)* An element of a composite is a record of its
template too: it has its own hash, in its own row of `record_index`, and its own relations, under its template and its identifier.
The composite's hash is kept in the composite's row. The hash is kept in the row of `record_index` that the submission made, and in
no other (the Java store updates every row of the record's key and principal; see Q19). The relations of all the elements of a
composite are written by one statement for each kind of relation.

An end of a relation is an identifier, and the columns of the tables of relations are integers. A catalogue may have an identifier
as a text (*ptm*: `template`, `bindings`): its value must then read as an integer. Otherwise the record is refused (`Invalid`), in
words. The Java store refuses it too, but by accident: see Q17.

The first answer for a composite has `count` (the number of its elements), `type` (their template) and `consistsOf` (the class of
their answers). The answer to a composite's key that is used again has `isA`, `ID` and `__elements` only: so it is in the Java store
(Q18), and so it is here.

### 6.3 The order of a composite's elements (D6): a defect to correct first

A client sends a composite's elements in an order and reads the answer by position: the generated Java completer does so
(`BeanCompleter2Composite`), and so did the Rust prototype. **The generated SQL does not keep that order.** `insert_<composite>_array`
joins the elements to their newly allocated shared ids, without an `ORDER BY`, and inserts in whatever order the join produces.

Measured on the generated SQL of `plead_transforming_composite`, PostgreSQL 14:

| Elements | Tokens | Answers out of place | Linker rows out of place |
|---|---|---|---|
| 3 | -7, -9, -8 | 2 | not measured |
| 200 | all distinct, in descending order | 0 | not measured |
| 200 | one for all | 0 | not measured |
| 5,000 | shuffled, repeated | **5,000** | **5,000** |

So the client is told that element 2 got the id of element 3. No error is raised, and the records themselves are right; it is the
correspondence that is lost. The answer to a repeated submission is read in the linker's order, so it is wrong in the same way.
Often the order is kept by luck, which is why it can go unnoticed.

The correction is in the compiler (`CompilerSqlComposer.generateSQLInsertArrayFunction`): number the elements with
`unnest(…) WITH ORDINALITY`, order the joined rows by that number before inserting. Applied by hand to the generated function, it
gave 0 out of place in every case above, answers and linker. **It corrects the Java service as well**, once the SQL is
regenerated and loaded. It is proposed as a stage of its own, which can be taken separately (Q2).

Correspondences already recorded wrongly cannot be repaired by this, and are not visible in the store.

### 6.4 Submission keys

A submission may carry a key. `record_index` has a unique index on it, so a repeat fails with SQLSTATE 23505 on
`record_index_submission_key`, and the transaction is rolled back. The store then reads the first record by its key and
returns the first answer, marked `replayed`.

As in Java, the key is trusted: a repeat whose *values* differ is answered with the first record, except that a composite of another
size is refused. Comparing the values is possible, and would be stricter than the Java service (Q6).

A `@unique` template has its own idempotence in SQL: registering a known key returns the existing record. The behaviour is the
SQL's, so it is the same.

### 6.5 The hash (D7)

SHA3-512 of `<id>,` followed by the record's CSV line; for a composite, of a header with its id, name and number of elements, and then the
elements' lines. The line comes from the values **read back** from the database.

Two stores that hash the same record differently would each find the other's records altered. The rules that must be reproduced
exactly:

- the escaping of texts (`RecordCsv`), an empty text being written as a missing one;
- a date as `Instant.toString` writes it: UTC, with 0, 3, 6 or 9 decimals;
- a double as Java writes it (`1.0E10`, `0.1`, `100.0`), which is not how Rust does;
- the columns left out by a privacy annotation, which stay as empty fields.

A file of records with their hashes, **written by the Java code**, is the test (board, stage 4). If a type cannot be reproduced, the store refuses
to hash it rather than write another digest.

### 6.6 The size of transactions

The insert functions allocate shared ids with sequences. A transaction that is rolled back leaves gaps in them, as in Java. No code may
assume that ids are consecutive.

## 7. Core queries

### 7.1 The list

| Query | Library | HTTP: the Java service's path, or "new" |
|---|---|---|
| A record, with typed or JSON values | `get(template, id)` | `GET /template/{template}/{id}.csv`, the line that the hash covers; as JSON: new (Q7) |
| A composite and its elements, in order | `get(template, id)` | same |
| The last *n* records of a template | `recent(template, n)` | `GET /template/{t}/last/{n}.json`, `/records/{n}.json` |
| Search by base relation, dates, limit | `search(…)` | `POST /templates/records` |
| The records that mention a node | `mentioning(relation, id)` | new (Q7). Java's `GET /live/{relation}/{id}` answers a PROV document |
| Backward, forward, and slice between two nodes | `backward`, `forward`, `slice` | new (Q7). Java's `POST /templates/slice` answers a drawing (SVG) |
| The hash of a record, stored and recomputed | `hash`, `verify` | `GET /hash/template/{t}/{id}`, `/rehash/…` |
| A named SQL query | `query(name, params)` | `POST /query/{name}/post` |
| The list of named queries | `queries()` | `GET /query/list-of-queries` |

Where the Java service answers a question only as a PROV document or a drawing, which are out of scope (§1), the Rust server answers the
records themselves, as JSON, under a path of its own.

### 7.2 Access

As `RecordAccess`: a principal sees the records it owns (`record_index.principal`), those granted to it (`access_control`), or all if it is
a configured reader. The library takes the principal as an argument of every call. Named queries are SQL that the operator wrote:
the store applies no filter to them, as in Java.

**As built (RS7).** Every call of `query.rs` takes the principal, and the principal is a bound parameter. The readers are part of
the store's configuration (`StoreConfig::readers`). A record that the principal may not see is answered as a record that does not
exist: the two are not told apart, in the Java service nor here. The names that go into the text of a query (a table, a base
relation) are checked against the catalogue before, not only for their characters: `recent("record_index", …)` is refused.

What the comparison with the Java store showed of its rules, all reproduced, and one question on them (Q21):

| Question | Who is answered, in the Java store and in the Rust store |
|---|---|
| `get`, `search`, `mentioning` | who made the record, who has a grant for it, a reader |
| `recent`, `recent_records` | who made the record only: a grant or being a reader gives nothing |
| `hash` (the hash kept) | who made the record only |
| `verify` | who may `get` the record; the hash kept is compared only for who made it, so a reader or a grantee has `kept: None`, and `intact()` is false for them |
| a composite | the composite must be visible, and then each element by itself: a grant for a composite without grants for its elements shows no element |

`verify` reads the record and hashes it again; for a composite, all its elements in their order, which the Java service's
`/rehash` does not do (it answers "not found" for a record that reads as other than one line). `Store::audit` (RS6) is the same
without a principal, for the operator.

The entries of a search are the Java service's `RecordEntry2`, field for field. With `include_composite`, the Java service looks for
the composite of a record in the first composite of the catalogue only that has the record's key in its linker, whatever the
record's template; the Rust store composes the same query, and so has the same answer, right or wrong, for a catalogue with several
composites (the library's catalogues have one each, where it is right). The records that mention a node come in no stated order,
and their `limit` cuts them in no stated order either; the comparison sorts them.

### 7.3 Traversals (D9)

A traversal is done by PostgreSQL, by functions installed when the Java service starts. Their text, thousands of lines, is in Java
string constants in `service/TemplateQuery.java`; most of it does not depend on the catalogue. Copying it into the Rust store would make two
sources of the hardest SQL in the project.

It is moved into resource files under `service-templates-core/src/main/sql/`, which the Java service reads and the Rust store embeds. The
move changes no SQL: a test compares what the service installs before and after, character for character. The part that does depend on the
catalogue (`predecessor_table`, `backward_dispatch`, the indexes, the wrappers by semantic type) is computed from
the descriptor, and is compared with what Java computes for the same catalogue.

Every traversal has limits of depth and of nodes, with the Java defaults (100 and 2,000), and its answer says whether it was cut. A
truncated answer must never pass for a complete one.

**As built (RS9).**

*One source.* Nine files in `service-templates-core/src/main/sql/traversal/` hold the functions that do not depend on the
catalogue: the two single steps (`backward_traversal.sql`, `forward_traversal.sql`), the bounded walks that say when they were
cut, the adapters from an input and from an output, the slicer, and their wrappers. The Java service reads them as resources
(`TemplateQuery.traversalText`), in place of seven text constants and two methods that built a fixed text; the Rust store embeds
the same files. The move changed nothing of what the service installs: the texts are the constants' own, byte for byte, and the
functions, indexes and the two tables of a database after the service starts are identical before and after, on three catalogues
(189 KB of definitions). The module's build copies the files without Maven's filtering, which would rewrite a `${…}` in them. The
constants that the service no longer installed (earlier forms of the walks, kept for the record) are where they were.

*What depends on the catalogue* is computed from the descriptor in `traversal.rs`, as the Java service computes it from its
dispatcher: `predecessor_table` (template, output, input, relation: from the typed successors), `backward_dispatch` (an input of
a template, and each output of a template that it can hold, by the table of nodes that both name; a template with no output in a
table stands by its inputs that are subjects of its relations), the indexes on each table and column of the dispatch (under the
Java service's names, cut to 63 characters with a suffix of SHA-1), and the four functions that add the semantic type of each
end. `Store::install` installs all of it, in the Java service's order, in the transaction of the installation; with an empty
catalogue script it installs only this, on a database where the catalogue's script was run by hand. The check on opening looks for
the functions that the store calls and compares the rows of the two tables with those of its descriptor.

*The calls.* `backward(node, bounds, principal)`, `forward`, `slice(upstream, downstream, …)`; a node is a record (template, by
its full name, and identifier) and one of its variables that is an entity, an activity or an agent. `Bounds` has the kinds of
relation to follow (by their positions in the Java enumeration, `KINDS`; all if none), the depth and the number of nodes; its
default is the Java service's when a request says nothing: derivations, depth 100, 2,000 nodes. The answer is the connections,
each the Java service's `TemplateConnection` (`in_`: the record that used a node; `out_`: the record that made it), in order, and
`truncated`.

*Access.* A connection is answered if the principal may see the records of **both** its ends; a reader sees all. The walk itself
passes through every record, and `truncated` is said to whoever asks. The Java service does the same since
2026-12-27 (T76); before, its traversals answered every connection to every principal (Q23).

*Columns.* The properties of the two tables are the columns of the variables. The Java service writes the variables' names, which
are the same unless a column is renamed (`order`, stored as `_order`: Q20).

*Catalogues.* The functions of traversal compare a node's column with an integer; a catalogue whose nodes are texts is not walked
by them. *ptm* is such a catalogue, and is not one for these queries (Luc, 2026-12-23): its installation is compared, its
traversals are not.

### 7.4 Named queries

`.sql` files on a configured path, with `:name` parameters and `-- :name default value` headers. The Java service substitutes the
values in the text, with care for literals, comments and casts. The Rust store finds the parameters by the same rules, and then **binds** them. One
difference follows: a parameter can only stand for a value, not for a piece of SQL such as a column name. A query that needs that is
refused with a message that says so. How many of the project's own query files need it is to be counted in stage 8.

The result is that of the Java service: a JSON array of rows, the first being the column names.

**As built (RS8)**, `named.rs`. The text of a query is read as `QueryService.substituteParams` reads it: a literal, a comment and
a cast `::` are passed over, a name matches whole, a name without value is left where it is. Each place of a parameter then becomes
a bound parameter of its own, so that one parameter can stand at places of two types, as a literal can.

*The type of a place.* The Java service writes `'value'`, a literal of no type, which PostgreSQL reads in the type that its place
asks for: an integer in `WHERE id = :id`, a time in `:d::date`. A bound text would not be read so (`integer = text` is an error).
The store therefore asks PostgreSQL once for the types it deduces for the places left open, and writes each place as
`CAST($n::text AS that type)`; a place of which nothing says the type (`SELECT :a`) is a text, as a literal there is. The
conversion from text is the one PostgreSQL applies to a literal. The text so written is kept, by the text of the query; a file
that changes is read again.

*The answer.* `Table { columns, rows }`, of cells of the types that the Java service answers; `Table::body()` is the body of
the Java service's answer, character for character: a `numeric` in the digits of Java's `BigDecimal` (`12.50`, `1E-8`), a double
as Java writes it (`2.5E10`, `100.0`), `NaN` and the infinities as texts, a time with zone as milliseconds since 1970, a `json`
or `jsonb` as the object that the Java service makes of it (`{"type":"jsonb","value":"…","null":false}`, the driver's object,
by accident rather than by design: Q22), a `bytea` in base 64.

Differences from the Java service, all deliberate:

| | Java service | Rust store |
|---|---|---|
| A parameter as a piece of SQL (a column's name, a keyword) | not possible either: the value is always a quoted literal | the same |
| A literal that PostgreSQL's grammar wants written, not computed (`interval :x`, `date :d`) | works | a syntax error; write `:x::interval` |
| A parameter given as null where the grammar wants the word (`v IS :v`) | `v IS NULL` | a syntax error; write `:v::text IS NULL`, or `IS NOT DISTINCT FROM :v` |
| A parameter without value and without default | PostgreSQL's syntax error at `:` | the same error, with the parameters concerned named |
| A value that is an object or an array | Java's writing of the map (`{k=[1, 2]}`) | refused |
| A column of a type without JSON form (an array, an interval, a range) | an error of serialisation for an array; the driver's object for an interval | refused, the column and its type named, before the query is run |
| A `timestamp` without zone, a `date` | milliseconds, read in the time zone of the Java machine | milliseconds, read as UTC |
| A query that writes | writes | refused, 501: the query runs in a transaction that is read only (Q22) |
| A query that makes a temporary table, which PostgreSQL takes for a write | answered | answered if the query declares it by a line `-- @temporary-tables`: it is then run in a transaction that may write, rolled back at its end (T74, T75 of `TODO.md`); refused otherwise, and the refusal names the line |
| The name of a query | any text, joined to the path's directory | letters, digits, `_`, `-`, `.` and blanks, not starting with `.`: a name cannot lead out of the path |
| The list of queries | in the order of the directories' listing, with repeats | in order of name, each once |

Of the project's own query files (three, in the archetype's page tests), none needs a parameter as a piece of SQL; two are in
the comparison of RS8, and the third, `ancestors.sql`, which calls the traversal functions, since RS9: all three are compared.

## 8. The server (D8)

- Reads its configuration from a file and the environment: database, descriptor, query path, listening address, pool size, limits,
  readers.
- **`POST /statements`**: content type and `Accept` are `application/vnd.kcl.prov-template+json`; one JSON bean or an array, of one or several templates; `Idempotency-Key`, for a single bean, as in Java. The answers are those
  of the Java service, field by field, and the tests compare them.
- **Array submissions**: Java commits each record of an array separately, so an error in the middle leaves the first ones stored. The Rust server
  does the same by default; one transaction for all can be asked for (Q11).
- The queries of §7.1; `GET /health`, which also checks the database.
- **Authentication**: the server has no login. It listens on the loopback address by default, and takes the principal from a header set by a proxy, only
  when that is configured. Without it, the principal is `nil`, as in Java (Q12). Since 2026-12-24 it can also check a bearer
  token itself, and serve its paths under a prefix (§8.3).
- It logs the template, id, duration and outcome of a request, never the values of a record.

### 8.1 As built (RS10)

`modules-rust/provstore-server`: a library (`Config`, `Server`, `serve`) and the program `provstore-server [configuration.json]`.

*Configuration.* A JSON object, each value of which a variable of the environment replaces (`PROVSTORE_DATABASE`, …; a list as
its items separated by `:`); a name that is not one of these is refused, so that a misspelt one is not ignored.

| Name | Default | |
|---|---|---|
| `database` | (required) | the connection to PostgreSQL |
| `descriptor` | (required) | the file of the catalogue's descriptor |
| `listen` | `127.0.0.1:7071` | the loopback address: the server has no login |
| `connections` | 8 | the pool |
| `queries` | none | the directories of named queries; none, and the query service is disabled, as in Java |
| `readers` | none | the principals who read every record |
| `principal_header` | none | the header in which a proxy gives the principal; unnamed, no header is read and every request is by `nil` |
| `max_body` | 16 MiB | a larger body is refused from its stated length, before it is read (413) |
| `public_url` | empty | what the `Location` of an answer starts with |
| `all_or_nothing` | false | the records of one request in one transaction (Q11) |
| `path_prefix`, `bearer_*` | none | the prefix of the paths, and the check of a bearer token (§8.3) |

*The endpoints shared with the Java service*, with its paths, media types and bodies:

| | |
|---|---|
| `POST /statements` | `Content-Type` and `Accept` `application/vnd.kcl.prov-template+json`; a bean or an array; `Idempotency-Key` for one bean. 200: the array of answers; `Location` of the last record; with `Accept-PROV-hash`, a `PROV-Hash` per record (base 64 of `{"SHA3-512": …}`), or `PROV-Receipts-Omitted` beyond 6 KB |
| `GET /template/{template}/{id}.csv` | the lines that the hashes cover; empty for who may not read |
| `GET /hash/template/{template}/{id}`, `GET /rehash/template/{template}/{id}` | the hash kept; the hash now, what is hashed, and the check |
| `GET /template/{relation}/last/{n}.json`, `…/records/{n}.json` | the latest of the principal |
| `POST /templates/records` | a search, as CSV, composites included |
| `POST /query/{name}/post`, `GET /query/list-of-queries` | named queries (§7.4) |

*Of its own* (Q7), as JSON: `GET /record/{template}/{id}` (the record, and for a composite its elements: values and lines);
`GET /mentioning/{relation}/{id}?limit=` (the records that mention a node); `POST /traversal/backward`, `/forward` (`from`: a node,
`template`, `id`, `property`) and `/slice` (`from`, `to`), with `relations` (kinds by name; `null` for all), `max_depth`,
`max_nodes` (`null` for none; unsaid, the defaults of §7.3), answered `{"edges": […], "truncated": …}`; `GET /health`, 200, or 503
when the database does not answer; `GET /openapi.json` (2026-12-25), the addresses described in OpenAPI 3.0, made from the catalogue and
the configuration, where the Java service has its own.

*The rights of the server's role* (2026-12-25): `SELECT` and `INSERT` on the tables, `UPDATE` on `record_index`, `USAGE` on the
sequences. A unique value registered again used to need `DELETE` too, its row of `record_index` being added and then removed; the row is now added only
when the principal has none. The numbers of the rows of `record_index` therefore have no gap there, where the Java store's have.

*Where it differs from the Java service*, by decision or by what it is:

- A CSV submission is refused (415; Q9). A record asked as `provn`, `jsonld` or `svg` is refused (501; Q8) by the generic program; since 2026-12-25 the service
  built for a catalogue answers it ([RUST-PROV-DOCUMENTS-DESIGN.md](RUST-PROV-DOCUMENTS-DESIGN.md), §8). No signature (Q10).
- The body of a refusal is JSON, `{"error": kind, "message": …}`; the Java service's is a page of HTML. The statuses are the
  Java service's where its code gives one: 400 for a template that is not of the catalogue, a record that is not valid, an
  `Accept` or a key that is not as it should be; 409 for a key of another submission; 404 and the Java service's words for a
  named query that is not there. Others are the server's own: 415, 413, 411, 405, 501, and 503 when the database cannot be reached.
- `GET /catalogue/backward-dispatch` is not offered. `GET /live/{relation}/{id}` is answered by the service built for a catalogue only; `/mentioning` answers its records in both.
- HTTP/1.1 written for the purpose, on `tokio`, with `httparse` for the head of a request: a body of a stated length (no chunked
  request: 411), connections kept open, a head of 64 KB at most, a minute of silence at most. No TLS: behind a proxy. At a signal
  to end, it takes no new connection and lets the requests under way end, ten seconds at most.
- The search's CSV begins with an empty line, as the Java service's does (Q24).

*The log.* One line a request: the method, the endpoint with the template and the identifier it names, the status, the time. The
store warns of a key used again with other values, naming the template and the identifier. Neither writes a value of a record,
at any level. The library that speaks to PostgreSQL writes the parameters of a statement at the level of debugging; the program
logs from the level of information and offers no way to lower it.

### 8.2 The comparison over HTTP, as built (RS10)

The Java service's web layer is not run: the driver (§10.1) makes the calls that its endpoints make, and for the search writes
the CSV with the endpoint's own lines of code. The same scripts as §10.1 and §10.2, sent to the server over HTTP:

- *Submissions*, on *plead*, *ptm* and *datatypes*: 49, 28 and 28 requests (46, 27 and 25 records; 9, 4 and 6 refused): the
  bodies, the hashes of the `PROV-Hash` headers, the kind of each refusal with its status, and afterwards every table (25, 16 and
  20), equal to the Java store's.
- *Questions*, on *plead* and *datatypes*, about records made by the Java store, for who made them, one with a grant, a reader
  and a stranger: 945 and 590, the bodies equal to the Java store's answers (the CSV of a search character for character); the
  stranger is answered nothing. A named query, the list, a query that is not there, with and without a path of queries. 1,008 and
  660 traversals of chained records (628 and 226 connections), equal to the store's own answers, which §10.4 compares.
- *Refusals*: what is not JSON, not a record, of no template or of one unknown (after a valid record in the same request), of
  another type, CSV, another `Accept`, a key for two records, a body beyond the limit, a body without a stated length, bytes that
  are not HTTP, a head without end, an unknown address, another method, an identifier that is not a number, a relation that is not
  a name: each refused with its status, and no row in `record_index` afterwards; then two requests on one connection, answered.
- *Transactions*: three records of which the third is refused: two rows by default, none more with `all_or_nothing`.
- *The principal*: with no header named, a request with three headers that say `joe` is by `nil`; with the header named, by what it says.
- *The log*: 61 requests of every outcome (recorded, replayed, replayed with other values, refused): none of 50 values of the
  records in what the store and the server log at any level, nor in what anything logs from the level of information.
- *The database stopped* under the server, its connections cut: `/health`, a submission and a reading answer 503; started again,
  the server answers without being started again; the submission that was refused, sent again under its key, is recorded once.
- *The program*: started from a file, with the database from the environment; a wrong configuration said, exit 2; `/health`;
  ended by a signal, exit 0.

### 8.3 A prefix for the paths, and a bearer token checked by the server (2026-12-24)

Asked after RS11, for a server with nothing in front of it: clients written for the Java service call it under a context path,
and send it a bearer token. Both are off unless configured, and the server is then as in §8.1. `modules-rust/README.md` is the
guide; here, what was decided in building, for Luc to confirm (Q26, Q27).

*The prefix.* `path_prefix` (`PROVSTORE_PATH_PREFIX`), as `/x/provapi`: every path is served under it and answered 404 outside
it. `GET /health` is answered under the prefix and at the root too, since what watches a server is seldom told a prefix. The
`Location` of a submission is `public_url`, the prefix, then the path: where the record is read. The log names the endpoint without the prefix.

*The token.* On when `bearer_issuer` or `bearer_keys` is named; `principal_header` is then refused in the configuration, so
that there is one source of the principal, and a header that a client sends is never believed beside a token.

| Setting | Default | |
|---|---|---|
| `bearer_issuer` | none | the `iss` a token must have; alone, the keys are those of `<issuer>/.well-known/openid-configuration`, whose `issuer` must be the same |
| `bearer_keys` | none | a file (a JWKS or one JWK, read at start: unreadable, and the server does not start) or the `http(s)://` address of a JWKS |
| `bearer_ca` | none | (2026-12-25) a PEM file of certificate authorities, trusted beside the public ones when keys are fetched; read at start, and refused if no key is fetched |
| `bearer_audience` | none | one of them in `aud` |
| `bearer_clients` | none | `azp`, or `client_id` if there is no `azp`, among them |
| `bearer_role` | none | among the values of `bearer_roles_claim` |
| `bearer_roles_claim` | `realm_access.roles` | a claim of that name, or else the path of names; an array of texts, or one text of words |
| `bearer_principal_claim` | `preferred_username` | the Java service's (`TemplateService`) |
| `bearer_leeway` | 30 | seconds, on `exp` and `nbf` |
| `bearer_keys_refresh` | 3600 | seconds |
| `bearer_keys_max_age` | 86400 | seconds for which keys are kept when they cannot be fetched again |

- Signatures: RS256/384/512, PS256/384/512 (keys of 2048 bits at least), ES256, ES384, EdDSA (Ed25519). `none` and the `HS`
  algorithms are refused before any key is looked at. A key of the set is used for the algorithm of its type only, for `alg` if
  it states one, and not if its `use` is other than `sig`. A token that names a key (`kid`) is checked with that key alone.
- `exp` is required. `iat` is not looked at.
- Keys by address: fetched at the first token, not at start (the server starts whether or not the issuer answers); again when
  older than `bearer_keys_refresh`, and when a token names a key that is not in the set; never more often than once a minute,
  one fetch at a time; five seconds for the issuer to answer, one megabyte at most, no redirection followed. A fetch that fails
  keeps the keys fetched before for `bearer_keys_max_age`; after that no token is checked (503) until a fetch succeeds, so that
  a key the issuer withdrew is not trusted for as long as the issuer cannot be reached.
- Refusals: 401 `{"error":"unauthorized"}` with `WWW-Authenticate: Bearer` (`error="invalid_token"` when a token was sent);
  403 `{"error":"forbidden"}` for a valid token whose client or role is not let in; 503 `{"error":"keys unavailable"}` when
  no key was ever fetched, or those fetched are too old. The message says which check failed, never anything of the token. A refusal is logged without the
  token or its claims.
- Open without a token: `GET /health`. A path outside the prefix is 404 with or without a token; an unknown path under it asks
  for a token first.

*Built with* `ring` (signatures) and `ureq` with `rustls` (the fetch): 53 more packages in `Cargo.lock`, where the server had
`httparse` and `tokio`. The root certificates are compiled in (`webpki-roots`), so the image `FROM scratch` needs none; `bearer_ca` adds to them the authorities of a file (`rustls` and `webpki-roots`, which
`ureq` already used, are named as dependencies for it).

*Tested* (`provstore-server/tests/access.rs`, tokens signed by the test with keys of its own, the issuer a listener of the
test): each kind of key; tokens forged, unsigned, of another algorithm, of another key, expired, not yet valid, of another
issuer, audience, client, without the role, without principal; keys fetched, fetched again when the issuer changes its key,
kept for a time when it goes away and no longer, eight requests together making one fetch; the issuer's discovery, and an issuer that says it is
another; over HTTP, a record made by the token's principal and not read by another's, the refusals with their status, headers
and body, and nothing recorded by a refused request; the prefix on every endpoint. *Tested 2026-12-25*: an issuer over HTTPS whose
certificate is of a private authority, trusted when `bearer_ca` names it and not otherwise. *Not tested* here: an issuer with a
certificate of a public authority; a real
issuer's tokens (Keycloak or other); the image of the Dockerfile, not built since these dependencies were added; a browser
client, whose preflight `OPTIONS` request the server does not answer (it never did).

### 8.4 The explanation of a record, asked of another program (2026-12-25)

The Java service answers `GET /explanation/template/{template}/{id}` with sentences made from the record by plans and a
dictionary. The Rust server does not make them: it hands the record to a program that the configuration names, the
**explainer**, and passes the answer on. Off unless `explainer` is set (501). `modules-rust/README.md` has the protocol; here, what was
decided in building.

- *The rights* are the store's: the record is read as by `/record`, for the principal of the request. The explainer is sent the
  record and not who asks, and needs no access to the store.
- *No record*, or one that the principal may not see: the explainer is asked all the same, about no record, and says what it says
  of nothing. A composite is sent with those of its elements that the principal may see, and `"partial": true` if there are others: that some are hidden, not which nor how
  many. (`/record` does not say it.)
- *The descriptor's digest* is that of the bytes of the file, not of its content: the same catalogue written otherwise is another
  file. Simple, and errs on the side of refusing.
- *What the rest of the server risks*: nothing. The connection to the database is given back before the call; a call has a limit of
  time and of size; `explainer_calls` limits the calls under way, one more being refused before the record is read. A call that
  its caller gave up counts until it ends. No connection to the explainer is kept open between calls: one that it had closed would
  fail a call, which is not made again.
- *The health* of the server does not depend on the explainer's. It says what `GET <explainer>/health` last answered, asked in the background
  at most every ten seconds, and forgotten after five minutes.
- *A failure is answered* 503 `{"error":"explanations unavailable"}`, the reason in the log; but for a 422 or a 500 of the explainer,
  which are of this record and are answered 500 `{"error":"explanation failed"}` so that nobody asks again and again (Q29); and for a 406, a type in `Accept` that the explainer does not write, which is the caller's to correct and is answered 406.

*Tested* (`provstore-server/tests/explain.rs`, a stand-in for the explainer): what is sent for a simple record, a composite, a
composite partly visible, a record not visible; the answers passed on; each failure, and what the log says of it; the prefix; no token, no call; the health;
and, with one connection to the database, records made and read while calls hang. *Not tested*: a real explainer; an address in `https://`.

### 8.5 Sign-in by a browser (2026-12-26)

Designed apart, and built: [RUST-SIGNIN-DESIGN.md](RUST-SIGNIN-DESIGN.md). Sign-in is the default, and a server without any check of who asks has to be asked for
(`access`): this changes what §8, §8.1, §8.3 and Q12 say of a server that names no issuer.

## 9. Where it goes

A Cargo workspace, `modules-rust/`, beside the Maven modules. `mvn install` neither needs `cargo` nor builds it, unless the
profile `rust` is active. The compiler changes are in the existing modules and are tested by the ordinary build; the tests that need
`cargo` or PostgreSQL are skipped, and say so, where those are absent.

Dependencies, as built: `tokio`, `tokio-postgres`, `serde`, `serde_json`, `log`; `httparse` (server only). The pool, SHA3-512 and SHA-1, and the
server's HTTP are written in the crates: the needs are small, and the build adds nothing to fetch. All SQL is composed by
the store: no object-relational layer, and no macro that needs a database to compile.

## 10. How it is tested

1. **Unit tests**: conversion, CSV line, hash, parameters of named queries. No database.
2. **Against PostgreSQL**: a throwaway cluster per run; never an existing database.
3. **Against the Java service** (conformance), the test that matters most: the same submissions are sent to both, each on its
   own empty database, and the tables and the answers are compared, apart from times of creation. Then the two on **one** database: each reads what the other wrote,
   verifies its hashes, and answers its repeated submissions.

The catalogues are the library's own (*plead*, *ptm*, *pg*) and *datatypes*, the test catalogue of T53 (`tp_datatypes.json`), which has every data type, records that
chain and join, and composites.

### 10.1 The comparison with the Java store, as built (RS6)

`provstore/tests/conformance.rs`. The Java store is run without the web service: `StoreConformanceDriver`, a test class of
`service-templates-core`, assembles the parts of the service's store as `TemplateService` does, with a pool of connections (each
submission one transaction), and sends each submission by the path of a request posted to `/statements`
(`TemplateLogic.processIncomingJson`). The Rust test starts it with the classpath that the module's build writes in
`target/test.classpath`. What is compared is therefore the store, not the HTTP layer: that is for the server (§8).

The script of a catalogue has, for every simple template: a full record, a sparse one, a keyed one, its key again with the same
values and with others, a request of two records, a record without a compulsory value, and, where a relation has a text at an end,
a record whose text is not an integer and one without it. For every composite: four elements, one element, a keyed one of three,
its key again with three and with two, an element without a token. Then a template that the catalogue does not have. The values
include texts with quotes, commas, line breaks, backslashes and SQL; doubles such as `1.0E-7`, `1.0E21` and `0.30000000000000004`;
times with offsets and microseconds; two principals.

**Equal**: every answer, with its hashes; every row of every table that the installation makes (the records, the linkers, the
tables of nodes, `record_index`, the tables of relations), apart from `created_at`. On one database: each store answers the other's
keys as the other did, nothing is recorded by a key used again, the Rust store finds every record of the Java store intact, and the
Java store computes for every record of the Rust store the hash that the Rust store kept.

**Differences that remain**, each by decision:

| Difference | Reason |
|---|---|
| The words of a refusal, except for a variable without value, which has the Java store's words | The cases are the same (unknown template, reshaped resend, …); the texts are each store's. For the server, the HTTP status is what is compared (RS10). |
| A text at an end of a relation that is not an integer: the Java store fails with PostgreSQL's syntax error; the Rust store refuses the record with `Invalid` | Refused by both, and nothing is recorded by either. See Q17. |
| The rows of the tables of relations are compared without their own `id`, and in any order | The Java store writes the relations of a record in the order of a hash table. |
| The Rust store refuses an unknown field and a text for a number | §5. Not in the script: the Java store would record them. |
| `record_index.signature` | Not made by the Rust store (Q10). |

**Not compared**: *pg*, whose Java dispatcher cannot be constructed (a null namespace in `Pg_capturingBuilder.make`); the Rust store
records its templates (RS5), alone. A catalogue with a unique variable: the Java service cannot make the index of the only test
catalogue that has one (Q20). What the Java service installs when it starts beyond the catalogue's SQL (the traversal functions,
`predecessor_table`): RS9.

### 10.2 The comparison of the questions, as built (RS7)

The driver of §10.1 also answers the questions of the reading endpoints, by the methods that the endpoints call: `csv`
(`/template/{t}/{id}.csv`), `last` and `records` (`/template/{relation}/last|records/{n}.json`), `search` (`POST /templates/records`),
`live` (the records of `/live/{relation}/{id}`), `stored_hash` (`/hash/…`), `rehash` (`/rehash/…`), and `readers`, which sets the
readers. One test, on *plead*, *ptm* and *datatypes*: records made by the Java store and by the Rust store, of two principals (joe
and ann); grants to bob of a simple record of joe, of a composite without its elements, and of a composite with them, written into
`access_control`; rita a reader; zoe a stranger. Then every question about every record, every table and every base relation, for
each of the five (1,620, 690 and 1,020 questions): the two stores' answers are equal. Of the questions, those answered with
something: joe and ann about half, bob the few of his grants (22, 2 and 17), rita more than anyone, zoe none. Last, a value of a
record is changed in its table behind the stores: both stores answer `false` for the check of its hash.

Not in the comparison: the HTTP form of the answers (RS10); dates of a search other than two fixed instants; a catalogue with
several composites.

### 10.3 The comparison of named queries, as built (RS8)

The driver's step `query` is the Java service's `/query/{query}/post` from the text of a file: `substituteParams`, the query, and
the body as the service's mapper writes it. One test, on *plead* with records in it: 30 queries with their parameters (every type
that the two stores answer, among them 14 numerics and 8 floating-point numbers at the edges of Java's writing; texts with quotes,
control characters and other alphabets; parameters with a quote, with SQL, with the name of another parameter; a parameter as an
integer, a date, an array, a limit, and at two places of two types; defaults used, replaced, and used for a parameter given as
null; two of the project's own files; whole tables of records): the bodies are equal, character for character. Three queries
that the Java service fails are refused by the Rust store too.

Not in the comparison: a `timestamp` without zone and a `date` (the Java answer depends on the machine's time zone; tested for
UTC on the Rust side only); the paths, the list and the answers when there is no such query, which are tested on the Rust side
with the Java service's messages, and compared over HTTP in RS10.

### 10.4 The comparison of traversals, as built (RS9)

*The installation.* For *plead*, *ptm* and *datatypes*: a database installed by the Rust store, and one installed by the Rust
store on which the Java service then starts, installing its own over what it finds. The definitions of every function, every
index, and the rows of `predecessor_table` and `backward_dispatch` are equal (46, 26 and 38 functions; 25, 20 and 14 indexes;
20, 18 and 5 rows; 37, 36 and 9 rows).

*The traversals.* For *plead* and *datatypes*: records that use what other records made, three rounds deep, from every row of the
dispatch, by two principals (123 and 33 records). The driver's steps `traverse` and `slice` are the Java service's
`recursiveTraversal` and `sliceTraversal`, from which it draws. From every node of every record, backward and forward, with the
default bounds; for one record in five, also by all relations, by three of them, to depth 1, and to depth 2 and 3 nodes; and
slices from one node in four to the far ends of what is forward of it and to a node elsewhere, with three bounds each: 3,324 and
593 traversals, 714 and 135 of them slices, 2,523 and 376 connections, 250 and 25 answers cut. For a reader, the two stores answer
the same connections and the same cut. For four other principals (the two who made the records, one with grants for a third of
one's records, a stranger), the Rust store's answer is the reader's without the connections that have a record the principal
may not see, computed apart by the test; the cut is the same.

Not in the comparison: a catalogue with semantic types (none of the library's has one: the functions that add them answer
`None1` everywhere, and their `CASE` by template is built but never compared); a name of index longer than 63 characters (the
SHA-1 is tested on known values, the name against no Java name); an empty list of relations, which the Java service cannot ask
(`ARRAY[]` without type) and for which the Rust store answers no connection.

## 11. Risks

| Risk | Answer |
|---|---|
| The hash differs for some value | reference file written by Java; refuse rather than differ (§6.5) |
| The descriptor and the generated Java disagree | a test compiles the Java dispatcher and compares its tables with the descriptor's |
| Moving the traversal SQL changes the Java service | character-for-character comparison (§7.3); done as a separate commit |
| The SQL correction (§6.3) slows a large composite | measured in its stage, on 5,000 elements, before and after |
| A `cargo` build in the Maven build is unwelcome | optional profile (§9); since 2026-12-27, on Luc's word, it is on by itself where `~/.cargo/bin/cargo` exists |

## 12. What was tried, and what was not

**Tried**, on 2026-12-23, with PostgreSQL 14 and Rust 1.92, on the *plead* catalogue, with throwaway code:

- The generated project does not build as generated; without its `[[bin]]` section it compiles as a library.
- Generated beans were recorded through a generic function, with the trait of §4.3 and bound parameters: a simple record, with a text
  containing quotes, a line break and SQL, stored unaltered; a composite through one JSON parameter.
- A repeated key was refused with 23505 on `record_index_submission_key`, and left one record, not two.
- The elements' order, before and after the correction (§6.3), directly in SQL and from Rust.
- 500 simple records, one after the other, took 0.09 to 0.16 s, `record_index` row included, hash and relations not. An indication, on a local
  database, not a benchmark.

**Not tried**: the hash; the relations; the traversals; `@unique`, `json`, `long`, `decimal` and privacy annotations from Rust; ids that are not
integers; concurrent submissions with the same key; other versions of PostgreSQL; the correction of §6.3 on composites other than
`plead_transforming_composite`, or through the Java service.

## 13. Questions for Luc

**Ruled 2026-12-23**: the recommendations stand, except: **Q5**, the generated traits are changed to report errors ("a change is cleaner"), see below; **Q8**, no; **Q9**, CSV later; **Q12**, to be explored later, so the server is built as recommended and its authentication stays an open subject.

**Q5 as ruled.** The generated Rust traits `InputOutputProcessor` and `TemplateInvoker` return `Result<Outputs, E>`. They are written by the compiler's shared emitter, so the change is a rule of the Rust emitter for these interfaces, their generated implementations (`BeanLocalEnactor2`, `BeanLocalEnactor3`, `BeanHistory`, `LocalEnactor`) and their generated callers; Java and JavaScript are unchanged. Hand-written Rust that calls them must handle the result: in this repository, the transport example. It is stage RS2b of the board. The store then implements the traits directly, and the adapter of §5 that could only panic is not needed.

Each has a recommendation, which the board assumes.

| | Question | Recommendation | Alternative |
|---|---|---|---|
| **Q1** | PostgreSQL only? | **Yes** (§3). | An embedded database as well: a second implementation of id allocation and traversals. |
| **Q2** | The order of composite elements (§6.3) also affects the Java service. Correct it as stage 1 on this branch? | **Yes, as a separate commit**, so that it can be taken earlier. By the branch rule it reaches `development2_0` only with the rest, unless you say otherwise. | Correct it now on `development2_0`, on its own. Worth considering if composites are in use with shared ids. |
| **Q3** | Names and place? | `modules-rust/`, crates `provstore-api`, `provstore`, `provstore-server`; not published on crates.io for now. | Your choice of names; cheap now, costly later. |
| **Q4** | Asynchronous? | **Yes, with a blocking façade.** | Blocking only: simpler, but the server would need threads. |
| **Q5** | The generated Rust traits cannot report an error. Change them? | **Leave them**; provide the adapter, and `record` for new code. | Make them return `Result`: cleaner, but breaks existing Rust code. |
| **Q6** | A repeated key with other values: return the first answer, as Java does? | **As Java**, and log it. | Refuse with 409; stricter, and different from the Java service. |
| **Q7** | HTTP for what the Java service answers only as a PROV document or a drawing: a record, the records that mention a node, and the three traversals, as JSON? | **Add them under new paths**, settled in stage 9 and documented as additions; never give an existing path another meaning. | Library only. |
| **Q8** | PROV documents (template expansion) in Rust? | **Not in this work.** A separate design if wanted. *Asked for, designed and built on 2026-12-25: `RUST-PROV-DOCUMENTS-DESIGN.md`.* | Include it: it needs a PROV model and its serialisations, probably as much work as the store. |
| **Q9** | CSV submissions? | **Not now**; JSON only, CSV is answered with 415. | Add a CSV reader driven by the descriptor. |
| **Q10** | Signed receipts? | **Not now.** The hash is stored, so a signature can be added later. | Add them in the server stage, with the format of `ReceiptSigner`. |
| **Q11** | An array of records: one transaction each? | **Each its own**, as Java, with an option for all in one. | All in one by default: safer, but different from Java. |
| **Q12** | Authentication in the server? | **None of its own**; loopback by default, principal from a trusted proxy. | Verify JSON Web Tokens in the server. *Ruled 2026-12-24: the server also checks a bearer token itself, with no proxy in front (§8.3).* |
| **Q13** | (added 2026-12-23, RS2) Without `rust_crate`, the compiler still writes its former Rust project in `target/generated-rust`, and runs cargo on it at every compilation of a catalogue with `rust_dir`, in tests too. Retire it? | **Not in this work**: its example belongs to a catalogue outside this repository. Retire it when that catalogue has `rust_crate`. | Retire it now. |
| **Q14** | (added 2026-12-23, RS4) The Java store hashes a composite from its elements as the database returns them, by a query without `ORDER BY` (`TemplateQuery.queryComposite`). Since RS1 the elements are inserted in the order sent, so the database returns them so in practice, but nothing says it must. The Rust store reads them in the order of the linker's rows (`ORDER BY l.id`), as the Java store does when it answers a repeated key; that is the order sent. Say so in Java too? | **Yes, later, as a change of its own**: `ORDER BY linker.id` in `queryComposite`. It changes no hash that is right today. Not done in this work: it is the Java store's behaviour. | Leave it. |
| **Q15** | (added 2026-12-23, RS4) Two limits of "the same hash as Java" (D7), found when reproducing it. (a) A double is written by `Double.toString`, which changed in Java 19: the Rust store writes what Java 19 and later write. A Java store on an older JVM would hash some doubles differently, from the Java store on a newer JVM too. (b) A time before 1583 reaches the Java store through JDBC in another calendar, and one after 9999 is written with a sign: the Rust store refuses to hash such a time rather than risk another hash. | **Accept both**: the build needs Java 21, and such times are not provenance of this era. The refusal is an error on recording, with the reason. | Reproduce the old JVM's doubles as an option; investigate the old times. |
| **Q16** | (added 2026-12-23, RS5) A submission key is looked up whoever uses it: in the Java store, a principal who repeats another principal's key is answered with that principal's record (its identifiers), and so it is in the Rust store, for D8. Also, the Java store answers a key that names a record of another template with that record; the Rust store refuses it (409), because its typed answer could not hold it. | **Keys per principal, in both stores, later**: answer 409 when the key belongs to another principal. It is a change of the Java service's behaviour, so it is not made here. Keep the refusal for another template. | Leave as it is. |
| **Q17** | (added 2026-12-23, RS6) **A defect of the Java service, of security.** `RelationMapping` writes the values of the ends of a relation into the text of its `INSERT`, as they are, without quotes (`getEntryIfNotMinus1`: `o.toString()`). For an identifier that is an integer this is harmless. For a catalogue that has an identifier as a text (*ptm*: `template`, `bindings`; the privacy test catalogue: `approver`, `order`), the text of a submission becomes SQL: a value that is not a number makes the statement fail, and the submission with it (seen in the comparison: `(2,'file',template 10 two lines,'file',…`); a value written for the purpose could do more. I did not build such a value; nothing in the code prevents one. The Rust store sends these values as parameters, and refuses a text that is not an integer. | **Correct the Java service**: bind the values, or refuse a text that is not of digits before composing the statement. A small change, with a test beside `RequestValuesInSqlTest`. Not made here: it is the Java service's behaviour, and yours to decide. | Leave it, if every deployed catalogue has integer identifiers only: then it cannot be reached. |
| **Q18** | (added 2026-12-23, RS6) In the Java store, the first answer for a composite has `count`, `type` and `consistsOf`; the answer to its key used again (`recoverBySubmissionKey`) has `isA`, `ID` and `__elements` only. A client that reads `count` of a replayed answer finds nothing. The Rust store does the same, for D8. | **Make the replayed answer the same as the first, in both stores, later.** | Leave as it is. |
| **Q19** | (added 2026-12-23, RS6) `TemplateQuery.updateHash` sets the hash in every row of `record_index` that has the record's key, table and principal. With a unique variable, a value registered again has several such rows, one for each registration; twenty registrations at once, each in its transaction, then wait for each other's rows: PostgreSQL reported deadlocks when the Rust store did the same. The Rust store now sets the hash in the one row that its submission made, which gives the same table. The Java service with a pool of connections is exposed to the same deadlock. | **Correct the Java service likewise** (update by the row's own `id`), when unique variables are used with a pool. | Leave it: without a pool, the Java service runs one statement at a time. (2026-12-23: with T73 a principal has one such row, so the wait can no longer arise between registrations of one principal.) |
| **Q20** | (added 2026-12-23, RS6) Two observations on unique variables. (a) `TemplateQuery.generateUniqueIndexes` names the column by the variable's name, not by its column's: for a variable whose column is renamed (`order`, stored as `_order`), its `CREATE UNIQUE INDEX … (order)` is not valid SQL, and the insert function's `ON CONFLICT` then has no index. The Rust store uses the column's name. For a variable that is not renamed the two make the same index, under the same name. (b) Registering a unique value again answers with its first record, and writes one more row of `record_index` and the relations once more, in both stores: the insert function says nothing of whether it inserted. | **(a) Correct the Java service**, one line. **(b) Corrected in the Rust store** (2026-12-23): what was written here of the relations was wrong, see Q25. The Rust store now writes the relations of a record once; and keeps one row of `record_index` for each principal who registered the value (Q25). | (b) Have the insert function say whether it inserted, and write nothing more for a value already registered: a change of the generated SQL. |
| **Q21** | (added 2026-12-23, RS7) In the Java store, the latest records (`/template/{relation}/last/…`, `/records/…`) and the hash kept (`/hash/…`, and the check of `/rehash/…`) are those of who made the record: a principal with a grant, and a reader, read the record but not its hash, and do not find it among the latest. The Rust store does the same, so that the two answer alike. Is it meant? A reader who audits records would need the hash kept; the store's `audit`, without principal, gives it to the operator. Recommended: leave it, and decide with authentication (Q12). |
| **Q22** | (added 2026-12-23, RS8) Two choices for named queries. (a) The Rust store runs a named query in a read-only transaction, so that a query file cannot write; the Java service does not. (Corrected 2026-12-23: temporary tables are not excepted, PostgreSQL refuses them there too. A query that needs them declares it: T74, and T75 for what that gives up.) A query file that writes on purpose would be refused. Recommended: keep read only; say if such files exist. (b) The Java service answers a `json` or `jsonb` column as the JDBC driver's object, `{"type":"jsonb","value":"<text>","null":true}`; the Rust store answers the same, for the same wire. The JSON value itself would be the natural answer. Recommended: keep the same wire now; change both stores together if wanted. |
| **Q23** | (added 2026-12-23, RS9) **Access, in the Java service's traversals.** `recursiveTraversal` and `sliceTraversal` join `record_index` and `access_control` and then add the condition of access with `andAccessControl`, which lands in the `ON` clause of the last `LEFT JOIN`, where it removes no row. Measured: a stranger is answered the same connections as a reader (1,028 and 1,393 over the test's questions, for each of four principals). The connections carry identifiers, templates, properties and semantic types, not values; what the service then draws from them was not examined. The Rust store answers a connection only if the principal may see both its records. Recommended: the same in the Java service (the condition in a `WHERE`, on both ends). **Ruled 2026-12-27: the same; done (T76).** |
| **Q24** | (added 2026-12-23, RS10) The CSV that the Java service answers to a search (`POST /templates/records`) begins with an empty line: its printer is given a header of no column, and writes it. The Rust server writes the same line, for a client that skips it. **Recommendation**: remove it in the Java service when its clients allow, and then in the Rust server. |
| **Q25** | (added 2026-12-23) **A defect of the Java service, found by reading, not by running.** A unique value registered again without a submission key has one more row of `record_index`. `TemplateLogic.submitPostProcessing` then reads the record by a query that joins `record_index`, which returns the record once for each of those rows; more than one row is taken to be a composite. So (i) the hash kept is that of a composite of the repeated lines, different at each registration, and not the hash of the record; `updateHash` writes it in every row of the record; (ii) the relations are not written again, which is right, but by this accident. The Rust store had been made to write the relations at each registration, believing that the Java store did (Q20 b): each registration added a copy. It now writes them once, and keeps the hash of the record in the row of each registration, as before. The two stores then have the same relations, and differ in the hash kept for such a record: the Rust store's is the one that `/rehash` computes. | **Correct the Java service**: hash the record once, whatever the number of its rows in `record_index`, and say on purpose that relations are written at the first registration only. To decide with it: whether a registration that changes nothing needs a row of `record_index` at all. | Leave it: a client that gives a submission key to its registrations meets neither effect. **Ruled 2026-12-23: one row of `record_index` for each distinct principal, in both stores.** Done in the Rust store and in the Java service (T73 of `TODO.md`, which says what is not yet tested in the service). |
| **Q26** | (added 2026-12-24, §8.3) Four choices in the bearer check. (a) A valid token whose client or role is not let in is answered **403**, not 401, so that a client can tell "log in again" from "this account may not". (b) When the issuer's keys were never fetched, a request with a token is answered **503**; when a later fetch fails, the keys fetched before are kept **without limit of age**. (c) The principal is `preferred_username` by default, as in the Java service; the roles are read in `realm_access.roles` by default, which is where Keycloak puts them. (d) `principal_header` and the bearer settings together are refused at start. | As built. **Ruled 2026-12-24**: (a) 403; (b) 503, and kept keys are dropped after `bearer_keys_max_age`, a day by default (built after the ruling: they were kept without limit); (c) and (d) as built. | (a) 401 for all. (b) A limit of age after which the kept keys are dropped (503). (c) Other defaults (`sub`; `roles`). |
| **Q27** | (added 2026-12-24, §8.3) Two choices in the prefix. (a) `GET /health` is answered at the root as well as under the prefix, and without a token. (b) `Location` did not take the prefix by itself: `public_url` carried it. | **Ruled 2026-12-24**: (a) as built; (b) `Location` = `public_url` + prefix + path (built after the ruling). | (a) Health under the prefix only. (b) `Location` = `public_url` + prefix + path. |
| **Q28** | (added 2026-12-25, §8.3) With `bearer_ca`, are the public certificate authorities still trusted for the fetch of the keys? | **Ruled 2026-12-25: yes**, those of the file are added to the public ones, so that the file is not to be changed for each public certificate that is met. | Those of the file alone (as first built): no public authority could vouch for a private issuer. |
| **Q29** | (added 2026-12-25, §8.4) What is answered when the explainer says that it cannot explain a record (422), or fails on it (500)? Today 503, as when it does not answer, so that a client that asks again after a 503 asks for ever. The Java service answers 500 when an explanation fails. | **500**, `{"error": "explanation failed"}`, for these two; 503 stays for what may pass (no answer, too many calls, 503, another descriptor). The reason stays in the log only. **Ruled 2026-12-25: as recommended**, and built. | The explainer's own status, passed on: 422 would tell the caller that its request is wrong, which it is not. |
