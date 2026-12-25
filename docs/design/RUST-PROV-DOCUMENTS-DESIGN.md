# PROV documents in Rust: design

Status: **proposed 2026-12-25, awaiting Luc's rulings on P1–P9 (§12)**. Nothing is built. A throwaway prototype was run against Java (§11).
The design is written as if every recommendation were accepted.
Companion: [RUST-PROV-DOCUMENTS-BOARD.md](RUST-PROV-DOCUMENTS-BOARD.md), the stages and their tests.
It takes up question Q8 of [RUST-PROVENANCE-STORE-DESIGN.md](RUST-PROVENANCE-STORE-DESIGN.md), "a separate design if wanted".
Grounded in `development2_0` at d051464b4.

Abbreviated paths:
`compiler/` is `modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/`;
`model/` is `modules-core/prov-model/src/main/java/org/openprovenance/prov/`;
`service/` is `modules-services2/service-templates-core/src/main/java/org/openprovenance/prov/service/core/`.

## 1. Goal and scope

In Java, the compiler generates for each template a builder, such as `Plead_transformingBuilder`. It takes the values of a record and
makes a PROV document with a `ProvFactory`, which is then written as PROV-JSONLD or PROV-N. This design gives the same to Rust:

1. **a generated builder** per template, from the values of a record to a PROV document;
2. **the PROV model** it needs: statements, attributes, qualified names, namespaces, and a factory;
3. **two serialisers**, PROV-JSONLD and PROV-N;
4. **the document endpoints** of the Rust server, which today answer 501.

The result is **compatible with Java**: the same record gives the same document, byte for byte (§6).

**Out of scope**

- Reading PROV-JSONLD or PROV-N in Rust.
- SVG: Java makes it with Graphviz, a separate program. It stays 501.
- The expansion of a template at run time from bindings; only compiled templates are expanded.
- The other members of the Java builder: the variants of `make` with a continuation, typed records, type propagation, `main`.
- PROV statements that the Java builder does not write today (§4.4), dictionaries, `mentionOf`.

## 2. The design in one page

```
   template + bindings
        │  prov-template-compiler
        ├──────► Java builder        (as today)
        └──────► Rust builder        (NEW, in the catalogue's crate, feature "documents": §4)
                     │ calls
                     ▼
        ┌─────────────────────────── modules-rust/prov-documents (NEW) ──────────────────────────┐
        │  model + factory + namespace (§3)      merge (§3.4)      jsonld (§5.1)    provn (§5.2) │
        └────────────────────────────────────────────────────────────────────────────────────────┘
                     ▲
   record ──► provstore-server ──► GET /template/{template}/{id}.jsonld | .provn   (§8)
```

| | Decision | Section |
|---|---|---|
| E1 | One new crate, `prov-documents`, independent of the store. It holds only what builders and serialisers use. | §3 |
| E2 | The builder is **generated code**, from the same PAST statements as the Java one. The compiler's logic for templates is not written twice. | §4 |
| E3 | Jackson is **not ported**. Each serialiser is a short hand-written writer of one fixed layout. | §5 |
| E4 | Compatible means **the same bytes** as Java, tested so. This includes Java's order of hashed collections, which is emulated. | §6 |
| E5 | Whatever depends on the machine (time zone, random identifiers, `PROV_API`) is **given by the caller**. | §3.5 |
| E6 | The server receives the builders through a **trait**. A catalogue that wants documents has its own server program, generated. | §8.2 |

## 3. The model

### 3.1 What is needed is small

`ProvFactory` has some hundred methods that make something; the generated builders call few. The 15 builders of the template library use:
`newDocument`, `newNamedBundle`, `newNamespace`, `newQualifiedName`, `newAttribute`, `newISOTime`, `newEntity`, `newActivity`, `newAgent`,
`newUsed`, `newWasGeneratedBy`, `newWasDerivedFrom`, `newWasAssociatedWith`, `newWasAttributedTo`, `newActedOnBehalfOf`. The compiler can also
write `newWasInvalidatedBy`, `newWasInfluencedBy`, `newSpecializationOf`, `newQualifiedSpecializationOf`, `newAlternateOf`, `newHadMember` and
`newQualifiedHadMember`. These 22, all that `compiler/expansion/StatementCompilerAction2.java` and its caller write, are the factory; nothing else is ported.

### 3.2 The beans

Java has interfaces (`model/model/`) and one implementation (`model/vanilla/`), with a class per statement. In Rust, one implementation is enough:

```rust
pub struct QualifiedName { pub namespace: Rc<str>, pub local: Rc<str>, pub prefix: Option<Rc<str>> }  // equal by namespace and local, as in Java
pub enum  Value         { Name(QualifiedName), Lang { value: String, lang: Option<String> }, Text(String) }
pub struct Attribute    { pub kind: AttributeKind, pub element: QualifiedName, pub value: Value, pub datatype: QualifiedName }
pub enum  Statement     { Entity(Entity), Activity(Activity), Agent(Agent), Used(Used), WasGeneratedBy(WasGeneratedBy), /* … */ }
pub struct Bundle       { pub id: QualifiedName, pub statements: Vec<Statement>, pub namespace: Namespace }
pub struct Document     { pub items: Vec<StatementOrBundle>, pub namespace: Namespace }
```

(Sketch. `Arc` replaces `Rc` if documents cross threads in the server.) There is no `ProvFactory` trait: with one implementation it would add nothing (P2).
The factory is a struct with the methods of §3.1, named as the emitter names them (`new_entity`, …).

A value that is not text is kept as Java's `toString()` writes it, with its datatype. For a double or a float this is Java's own notation
(`1.0E10`, not `1e10`). Rust's shortest digits, with ties taken to the nearest even digit, give the text of JDK 19 and later: 300,000 values were compared.

### 3.3 Namespaces

`Namespace` registers prefixes, resolves `prefix:local`, and gives `pre_0`, `pre_1`… to a prefix already taken by another namespace, as Java does.
`updateNamespaces` visits the statements in Java's order, since the order decides which namespace keeps the prefix.
An unknown prefix is an exception in Java; here, a typed error.

### 3.4 Merging

The Java service does not write the document of a builder directly: `TemplateQuery.constructDocument` merges the document of each record in an
`IndexedDocument` that **flattens bundles**. Statements with the same identity become one, and their attributes are united. The part of `IndexedDocument` that this path
uses is ported; the rest (traversals, dictionaries) is not. One consequence is useful: the bundle's random identifier disappears from the service's answers,
which are therefore the same from one call to the next.

### 3.5 What depends on the machine

- **Time zone.** Java's `newISOTime` converts a time to the *default zone of the JVM*, and cuts it to milliseconds: `2026-07-01T10:00:00Z` is written
  `2026-07-01T10:00:00.000Z` by a server in UTC and `2026-07-01T11:00:00.000+01:00` by one in London. Rust writes **UTC**, always (P5).
  The two agree when the Java service runs in UTC, which is the default of its container image.
- **Which texts are times.** Java accepts more than date-times: `2026-07-01`, `2026`, `10:00:00`, `T24:00:00`, and refuses `2026-07-01 10:00:00` and
  `2026-07-01T10:00Z`. A text without zone is taken in the JVM's zone (here UTC). A refused text is an exception in Java, a typed error in Rust.
  For the year 0001 Java answers two days later (`0001-01-03`), an effect of its calendar; Rust writes the day given, a stated difference.
- **Random identifiers.** A bundle without a value gets a random `uuid`. The caller passes the source of identifiers, so that tests can fix it.
- **`PROV_API`** and the other variables substituted in prefixes (`${PROV_API}/live/file/`) are passed by the caller; one that is undefined is left as written, as in Java.

## 4. The generated builder

### 4.1 What is generated

For `plead_transforming`, in the catalogue's crate, under the optional feature `documents`:

```rust
impl PleadTransformingDocument {
    /// The document of the values of a record, in the order of its columns
    pub fn make(cx: &Context, transformed_file: Option<i32>, filename: Option<&str>, /* … */) -> Result<Document, DocumentError>;
    /// The same, from the bean
    pub fn from_bean(cx: &Context, bean: &PleadTransformingBean) -> Result<Document, DocumentError>;
    /// The same, from a record as the store reads it
    pub fn from_values(cx: &Context, values: &Map<String, Json>) -> Result<Document, DocumentError>;
}
/// Every template of the catalogue, by its full name: what the server asks (§8.2)
pub struct CatalogueDocuments;
```

`generator`, which holds the statements of the template, is private. `make` turns each value into a qualified name and calls it, as in Java.

### 4.2 How: from the same PAST

`compiler/expansion/CompilerExpansionBuilder.java` already describes the builder in PAST, for Java, and `generateRust` turns PAST into Rust. Sending the class to it unchanged
was tried, on `plead_transforming`. The emitter accepts it, and writes a file of the right shape that **does not compile**. The causes:

| What the emitter writes | What is needed |
|---|---|
| the whole class, with typed records, type managers and a file-builder superclass that do not exist in Rust | a smaller class |
| parameters `method: QualifiedName`, then `method.is_none()` | `Option<QualifiedName>` |
| `end: Box<dyn Any>`, then `vc.get_xsd_type(end)` | a value type: `Option<Value>` |
| `attrs = None`, then a `Vec`; `attrs` moved by each call | one typed vector, taken by each call |
| `q_prov_type`, `pf`, `vc`, `generator(…)` without `self.` | fields and methods of `self` |
| `String::concat("file:", file, "")` | `format!` |
| an assignment to a parameter that is not `mut` | a local variable |
| twenty `Option<QualifiedName>` fields, filled by moving `pf` | names made without the factory |
| part of a Java object's text (`Plead', simpleName='…`) for a generic constructor | not reached with the smaller class |

So the class sent to Rust is **a second, smaller PAST class made of the same parts**: the names, `generator` and the typed `make`. The statements still come from
`StatementCompilerAction2`, the single place that knows what a template becomes. The rest of the table is settled in this order of preference: by the shape
of the Rust runtime (functions that accept `&Option<QualifiedName>`), by the PAST of the Rust class, by an annotation as the store's work introduced,
and only then by a change of the emitter.

**The guard**: the Java, Python and JavaScript generated for the library, and the Rust generated today, stay the same byte for byte.

**The way back.** The body of a builder uses about ten forms of statement. If DR5 shows that the emitter needs more than Rust-specific annotations, these forms are
written by a small dedicated writer over the same PAST statements, leaving `Rust.java` alone. The prototype did this from the generated Java, for the 15 builders, in about 60 lines.

### 4.3 Privacy

A variable marked transient is not bound at expansion: the Java generator writes no value for it (`descriptorUtils.keeps(…, EXPANSION)`). The Rust class is made from the
same call, so the value never reaches a document. DR6 tests this on its own.

### 4.4 What the Java builder leaves out

`StatementCompilerAction2` writes nothing for `wasStartedBy`, `wasEndedBy`, `wasInformedBy`, `mentionOf`, qualified alternates and dictionaries: a template that has one loses it, silently.
Rust does the same, since both come from the same PAST. Adding them to Java would add them to Rust, once the factory has the method. This is not part of the board.

## 5. The serialisers

### 5.1 PROV-JSONLD

In Java, Jackson writes the beans with annotations, mix-ins and custom serialisers. Porting Jackson is not needed, because the output has **one fixed shape**: `@context`, then `@graph`, with a known
list of properties, in a known order, for each kind of statement. The serialiser is a function per kind of statement over a small JSON writer.
What it must reproduce, all of it checked by the prototype:

- the layout of Jackson's pretty printer: two spaces, `" : "`, arrays on one line (`[ a, b ]`), `{ }`, no line break at the end;
- its escapes: `\u0001` in upper-case hexadecimal, short forms for tab and line breaks, and a character beyond U+FFFF as two `\uXXXX`. `serde_json` writes the last differently, so its strings cannot be used;
- values: `@value`, `@language`, `@type` in this order, with `@type` left out for `xsd:string`;
- bundles: `@type`, `@context`, `@id`, `@graph`;
- the order of the prefixes in `@context`, and of the attributes, which come from hashed collections (§6).

### 5.2 PROV-N

Java's writer (`modules-core/prov-n`) is direct code, and is ported as such: the prefixes, the statements of the document, then the bundles; attributes in the order type, label, location, value or role, others;
`-` for an absent argument; and the `provext` prefix, declared only when a statement needs it.

### 5.3 Size

The model, merging, both serialisers and the emulation of §6 take about 150 dense lines in the prototype. A readable and documented version will be several times longer, but remains a small crate. It needs no dependency.

## 6. Compatible with Java: what it means

Three meanings were considered:

| | What is compared | For | Against |
|---|---|---|---|
| **A. The same bytes** (recommended) | the files | One simple test, that hides nothing. A document can be hashed, cached or compared whichever server wrote it. | Java's order of hashed collections must be emulated. |
| B. The same document | sets of statements | No emulation. | The comparison needs a reader, which could hide a difference; two servers give different files for one record. |
| C. Java made to sort | the files | The cleanest order. | Every document that Java writes changes, with its users' expected files. |

A is feasible at low cost, which was the open question. The order of Java's `HashMap`, `HashSet` and `Hashtable` depends on the hash of the keys, the size of the table and
the order of insertion, all of which are specified or stable. The emulation is some 40 lines.

**Its limits**, stated so that nobody relies on more:

- The order follows **JDK 19 or later**: from that version a `HashMap` copied from another has a different size. The modules are compiled for 21, so no earlier JDK can run them.
- When eight or more keys fall in one bucket of a large table, Java turns the bucket into a tree, and the order may change. This is not emulated. It needs names chosen for it; the consequence is an order, never a content.
- A future JDK could change `HashMap`. The tests would show it, since the reference files are made by the JDK of the build.

## 7. Defects found in Java

Copying a statement in Java loses attributes. `ProvFactory.newStatement` was run on one statement of each kind, each with a label, a type and another attribute:

- the **label is lost** on `used`, `wasDerivedFrom`, `wasAttributedTo`, `actedOnBehalfOf` and `wasInvalidatedBy` (also on entities and activities, which the merge does not copy this way);
- the **type is lost** on `wasInformedBy` and `wasInfluencedBy`: `getAllAttributes` (`model/model/ProvFactory.java:982`) tests `HasRole` where it means `HasType`.

The merge copies relations this way, so the service's documents lose them, while the builder's own document has them. Filed as **T78**.
Recommendation (P4): **correct Java first**, and have Rust follow the corrected Java. Reproducing a defect to be removed later costs twice. No template of the library puts a label on a relation, so its documents do not change.

## 8. The server

### 8.1 Endpoints

With the Java service's paths, and its media types `application/ld+json` and `text/provenance-notation`:

| | |
|---|---|
| `GET /template/{template}/{id}.jsonld`, `.provn` | the document of a record; of a composite, the documents of its elements, merged |
| `POST /templates.jsonld`, `.provn` | a list of records (`{"key": [{"isA": …, "ID": …}]}`), merged |
| `GET /template/{template}/{id}/{variable}[.ext]` | only the entity, agent or activity that is the value of the variable |
| `GET /live/{relation}/{id}[.ext]` | the same node, from the records that mention it (30 at most, as in Java, which does not say which 30) |

The last one is not offered today (store design, §8.1). It is included because the identifiers in the documents **are** its addresses (`…/live/file/12`): without it, they lead nowhere (P8).
Without extension, the type is chosen from `Accept` as Java does, except that where Java would choose SVG the answer is 501.

**Access** is that of `.csv`: the document is made from the records that the principal may read, by the same function of the store. A record the principal may not read gives what it gives in Java, a document without statements.
The log names the template and the identifier, never a value.

### 8.2 How the server reaches the builders

The server is generic: one program, which reads the catalogue's descriptor at run time (D2 of the store). Builders are compiled code, so they cannot be loaded from a file. Three ways:

| | How | For | Against |
|---|---|---|---|
| **A. A program per catalogue** (recommended) | `provstore-server` is already a library with a small `main`. The compiler writes, in the catalogue's crate, a `main` of a few lines that gives the catalogue's builders to the server. | Compiled, checked, fast; what was asked for. | A deployment that wants documents builds its own program or image. |
| B. A plan in the descriptor | The compiler writes the template's statements as data; the server interprets them. | One program for every catalogue. | A second description of the expansion beside the PAST, and an interpreter to keep compatible. |
| C. Another program | As the explanations: the server asks a program named in the configuration. | Nothing to link. | Another service to run, for what a function does. |

With A, the generic program and image remain, unchanged: without builders they answer 501, as now. The trait is small:

```rust
pub trait Documents: Send + Sync {
    fn document(&self, template: &str, values: &Map<String, Json>, cx: &Context) -> Result<Document, DocumentError>;
}
```

### 8.3 Configuration

`prov_api` is what `${PROV_API}` stands for, with the default of the Java service (`http://localhost:8080/ems/provapi`). A deployment that replaces the Java service must give it the same value, or the identifiers in its documents change.

## 9. Where it goes

| | |
|---|---|
| `modules-rust/prov-documents` | new crate: model, merge, `jsonld`, `provn`, Java's orders |
| `compiler/expansion/` | the Rust class, beside the Java one |
| the generated catalogue crate | features `documents` (the builders) and `server` (the program), both off by default |
| `modules-rust/provstore-server` | the endpoints, the trait, `main` moved to a function |
| `modules-rust/prov-documents/java` | the Java program that writes the reference files; built only for these tests |

## 10. How it is tested

1. **Generated documents.** A Java program makes random sets of documents, of every supported statement and value, writes them in a neutral form, and as Java serialises them. Rust reads the
   neutral form and must write the same bytes. The seed is printed; the set covers absent arguments, prefix clashes, escapes, languages, bundles and merges.
2. **Builders.** For each template of the library: records with all values, with some absent, with special characters; from record to file in both languages; the same bytes.
3. **Reference files** in the repository, a small part of the above, so that `cargo test` checks them without Java.
4. **Over HTTP.** The same record asked of the Java service and of the Rust server, on one database: the same bytes, the same type.
5. **Read back by Java.** A sample of Rust's files is read by the Java readers and compared as documents. It protects from a mistake shared by a test and its reference.
6. **The other generated languages** are unchanged, byte for byte (§4.2).

## 11. What was tried, and what was not

A throwaway prototype, not in the repository. Java's files were written by the current classes of `prov-model`, `prov-jsonld` and `prov-n`.

| Tried | Result |
|---|---|
| Model, merge, JSON-LD and PROV-N, on random sets of documents and on those of the library's 15 builders | the same bytes: 12,060 files of 12,060 (JDK 23, UTC); 1,260 of 1,260 (JDK 21, UTC); 1,260 of 1,260 (JDK 25, London time) |
| From a record to files, the 15 builders put into Rust by a script from the generated Java | the same bytes: 60 files of 60 (4 records per builder; the first alone, and the four merged) |
| The text of doubles and floats | 300,000 values of each, no difference (JDK 21) |
| The present emitter on the builder's class, one template | runs; the result does not compile (§4.2) |
| Which texts Java takes as times | 18 texts, two zones (§3.5) |

**Not tried**: a Rust builder produced by the compiler itself; parsing times in Rust; the server's endpoints; a comparison through HTTP; statements that no template of the library has
from a builder (they are covered as documents only); long documents and speed.

**Risks**

| | | What limits it |
|---|---|---|
| The emitter needs deeper changes than annotations | medium | the way back of §4.2; decided at DR5, before any server work |
| A difference with Java that no test shows | low | random sets, and the comparison over HTTP |
| Order in a future JDK | low | references are made by the JDK of the build; §6 |
| A Java service that does not run in UTC | certain where it is so | documented; its times are the same instants, written otherwise |

## 12. Questions for Luc

| | Question | Recommendation | Otherwise |
|---|---|---|---|
| **P1** | What does compatible mean? | **The same bytes** as Java (§6, A). | The same statements, in any order; or make Java sort. |
| **P2** | The shape of the Rust model? | **One crate**, `prov-documents`, one implementation, only what the builders call. | Three crates as in Java (model, JSON-LD, PROV-N), or a `ProvFactory` trait: more structure, no user for it yet. |
| **P3** | How does the server reach the builders? | **A program per catalogue**, its `main` generated (§8.2, A). | A plan in the descriptor, interpreted. |
| **P4** | The attributes that Java loses (T78)? | **Correct Java first**; Rust follows. | Reproduce the loss in Rust. |
| **P5** | Times? | **UTC, always.** | A configurable zone: needs a table of time zones, a new dependency. |
| **P6** | How is the builder generated? | **From the same PAST**, with a dedicated writer as the way back (§4.2). | The dedicated writer at once. |
| **P7** | SVG? | **Stays 501.** | Ask a program of the deployment, as for explanations. |
| **P8** | `GET /live/{relation}/{id}`? | **Include it**: the identifiers in the documents are its addresses. | Leave it out, as today. |
| **P9** | The statements that the Java builder omits silently (§4.4)? | **Leave them**, the same in both. | Add them to Java, then to Rust: a ticket of its own. |

P1, P4 and P6 are needed before the first stages; P3 and P8 before the server's.
