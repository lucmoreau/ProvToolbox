# PROV documents in Rust: implementation board

Status: **proposed 2026-12-25; nothing is started.** It starts when Luc has ruled on the design's P1, P4 and P6.
Design: [RUST-PROV-DOCUMENTS-DESIGN.md](RUST-PROV-DOCUMENTS-DESIGN.md) (sections are cited as §, questions as P).

## Rules

- **Branch.** The work is on `claude/rust-generation-idiom`, one commit or more per stage, each naming its stage (`DR1`, …). Merged and pushed on Luc's word only.
- **A stage is complete** when its "Done when" is met, its tests pass, the ordinary Maven build passes for the modules it touches, and this board says so, with what was not verified.
- **Nothing generated today changes**: the Java, Python, JavaScript and Rust written for the template library are compared before and after each change of the compiler. New files are the only difference.
- **Java does not change behaviour**, except for DR1.
- **The reference is Java**, run by the tests in UTC, on the JDK of the build. A difference is corrected in Rust, or ruled by Luc; a test is never loosened to pass.
- **A question met on the way** is added to §12 of the design with a recommendation, and noted here. If it does not block, the work goes on with the recommendation.

## Stages

| | Stage | Needs | Size | Status |
|---|---|---|---|---|
| DR1 | Java: a copied statement keeps its attributes (T78) | P4 | S | ⬜ |
| DR2 | The crate, the model and the factory | P1, P2 | M | ⬜ |
| DR3 | The two serialisers, and Java's orders | DR2 | L | ⬜ |
| DR4 | Merging | DR1, DR3 | M | ⬜ |
| DR5 | The generated builder: one template, then the way is chosen | DR2, P6 | M | ⬜ |
| DR6 | The generated builders of every template | DR3, DR5 | L | ⬜ |
| DR7 | The server: a record as a document | DR4, DR6, P3 | M | ⬜ |
| DR8 | The server: lists, one variable, live nodes | DR7, P8 | M | ⬜ |
| DR9 | Comparison with the Java service over HTTP | DR7, DR8 | M | ⬜ |
| DR10 | Documentation, packaging, final check | all | S | ⬜ |

Sizes compare the stages with each other (S, M, L); they are not durations.

```
DR1 ───────────────┐
DR2 ──► DR3 ──► DR4 ──► DR7 ──► DR8 ──► DR9 ──► DR10
  └───► DR5 ──► DR6 ────┘
```

After DR3 a document made by hand in Rust can be written. After DR6 a record of any compiled template can, as a library: the first aim. After DR8 the store answers all that the Java service does with documents, except SVG.

---

### DR1. Java: a copied statement keeps its attributes (§7, P4)

**What**: `ProvFactory.newStatement` copies labels, types, locations, roles, values and other attributes, for every kind of statement.

**Touches**: `prov-model`: `getAllAttributes` (the second `HasRole`), and the copying constructors that leave out labels.

**Tests**: one test over every kind of statement and attribute: the copy equals the original. It fails today. Expected files of `modules-core` that change are listed here, with the reason.

**Done when**: the test passes, and the tests of `modules-core` and `modules-services2` pass. T78 goes to `DONE.md`.

**If P4 is ruled otherwise**: this stage is dropped, and DR4 reproduces the loss, with a test that says so.

### DR2. The crate, the model and the factory (§3)

**What**: `modules-rust/prov-documents`, in the cargo workspace, without dependency: qualified names, values, attributes, statements, bundles, documents, namespaces; the 22 methods of the factory;
the types of values (`getXsdType`); numbers in Java's notation; times (reading Java's accepted forms, writing UTC and milliseconds); the context (source of identifiers, variables); typed errors.

**Touches**: `modules-rust/Cargo.toml`, the new crate.

**Tests**: names: equality without the prefix, escapes, unknown prefix. Prefix clashes. Doubles and floats against a reference file by Java, ties and limits included. Times: the 18 forms of §3.5 and random
ones, against a reference file by Java. The substitution of variables, one undefined among them.

**Done when**: these pass, and the difference on the years before 1582 (§3.5) is stated in the crate's documentation.

### DR3. The two serialisers, and Java's orders (§5, §6)

**What**: the `jsonld` and `provn` modules; the emulation of `HashMap`, `HashSet` and `Hashtable`; `updateNamespaces`. The Java program that makes random documents, and writes them in the neutral form and in both formats.

**Touches**: the crate; `modules-rust/prov-documents/java`; the Maven profile `rust`, to compile and run that program.

**Tests**: every kind of statement of §3.1, alone, then random documents with bundles, languages, special characters and prefix clashes: the same bytes, for at least 3,000 sets with a printed seed. Reference files
in the repository, read by `cargo test` without Java. A sample of Rust's files read back by the Java readers.

**Done when**: no file differs, for three seeds, on JDK 21 and on a later one.

### DR4. Merging (§3.4)

**What**: the part of `IndexedDocument` that `constructDocument` uses: flattened bundles, statements united, relations with and without identifier.

**Touches**: the crate, and the Java program.

**Tests**: the random sets of DR3, merged: the same bytes. Sets made to collide: the same entity with other attributes, the same relation twice, the same identifier for two relations, the same prefix for two namespaces.

**Done when**: no file differs, with Java as corrected by DR1.

### DR5. The generated builder: one template, then the way is chosen (§4.2, P6)

**What**: the smaller PAST class for Rust, for `plead_transforming`, through the present emitter; the feature `documents` of the generated crate.

**Touches**: `CompilerExpansionBuilder` (a second `SpecificationFile`, for Rust), `RustProjectGenerator`, and `Rust.java` only for what an annotation switches on.

**Tests**: the crate compiles without a warning, with and without the feature. Four records of `plead_transforming` give the same bytes as Java. What is generated today is unchanged.

**Done when**: that is so, and this board says which way is kept: **the emitter**, if its changes are switched on by annotations of the Rust class alone; **the dedicated writer** otherwise. The changes needed are listed here either way.

### DR6. The generated builders of every template (§4)

**What**: every form of statement that `StatementCompilerAction2` writes; `make`, `from_bean`, `from_values`; `CatalogueDocuments`; transient variables; templates whose names are given whole (*pg*) and escaped names; composites through their elements.

**Touches**: as DR5.

**Tests**: the 15 builders of the library, each with a full record, an empty one, special characters and random ones: the same bytes, alone and merged. Small templates written for the forms the library lacks
(conditional statements, specialisation, membership, invalidation, influence, qualified variants). A transient value appears in no file. The archetype's catalogue compiles.

**Done when**: no file differs, and every statement written by the compiler is in at least one test; those it omits silently are named in the guide.

### DR7. The server: a record as a document (§8)

**What**: the trait `Documents`; `main` of `provstore-server` moved to a function that takes it; the generated program (feature `server`); `prov_api`; `GET /template/{template}/{id}.jsonld` and `.provn`.

**Touches**: `provstore-server`, `RustProjectGenerator`.

**Tests**: a simple record and a composite, by who may read them, by who may not, and by who may read a part. The generic program still answers 501. A value that is not a time: a refusal that names the variable and not the value. The log holds no value.

**Done when**: these pass, and the present tests of the server pass unchanged but for the 501 of a program that has builders.

### DR8. The server: lists, one variable, live nodes (§8.1, P8)

**What**: `POST /templates.jsonld|provn`; `GET /template/{template}/{id}/{variable}[.ext]`; `GET /live/{relation}/{id}[.ext]`; the choice by `Accept`.

**Touches**: `provstore-server`; the reading of several records in `provstore`, if one by one is too slow.

**Tests**: lists with an unknown template, a record twice, a record not readable, an empty list. A variable that is a node, that is not one, that does not exist. A live node with several records, none, and more than 30. An `Accept` of each type, of several, and of SVG (501).

**Done when**: these pass.

### DR9. Comparison with the Java service over HTTP (§10)

**What**: the Java service and the Rust server on one throwaway database, asked the same questions.

**Tests**: for the catalogues *plead*, *ptm* and *datatypes*: records of every template, composites, the four endpoints, both formats, several principals. Status, type and body are compared. The time of a composite of 5,000 elements in each.

**Done when**: no body differs, or each difference is ruled and stated in the design. The Java service runs in UTC. (*pg*'s SQL does not install, as the store's board says: its builders are compared in DR6 only.)

### DR10. Documentation, packaging, final check

**What**: the guide (`modules-rust/README.md`): the feature, the program of a catalogue, `prov_api`, UTC, what is not covered. A `Dockerfile` for a catalogue's own server. The store's design (Q8, §8.1) and T72 brought up to date.

**Tests**: the guide followed from an empty directory: from a catalogue to a server that answers a document. The image built. The full tests of `modules-rust`, and the Maven build with and without the profile `rust`.

**Done when**: the guide works as written, and this board lists what was not verified.

---

## History

| Date | |
|---|---|
| 2026-12-25 | Design and board proposed. A throwaway prototype gives Java's bytes for documents, merges and the 15 builders of the library (§11 of the design). T78 filed. |
