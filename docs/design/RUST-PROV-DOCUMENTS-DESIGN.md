# PROV documents in Rust: design

Status: **approved by Luc on 2026-12-25**, with the rulings of §12; the other recommendations stand. Built the same day, to the board. A throwaway prototype was run against Java (§11).
Companion: [RUST-PROV-DOCUMENTS-BOARD.md](RUST-PROV-DOCUMENTS-BOARD.md), the stages and their tests.
It takes up question Q8 of [RUST-PROVENANCE-STORE-DESIGN.md](RUST-PROVENANCE-STORE-DESIGN.md), "a separate design if wanted".
Grounded in `development2_0` at d051464b4.

Abbreviated paths:
`compiler/` is `modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/`;
`model/` is `modules-core/prov-model/src/main/java/org/openprovenance/prov/`;
`service/` is `modules-services2/service-templates-core/src/main/java/org/openprovenance/prov/service/core/`.

## 1. Goal and scope

In Java, the compiler generates for each template a builder, such as `Plead_transformingBuilder`. It takes the values of a record and
makes a PROV document with a `ProvFactory`, which is then written as PROV-JSONLD or PROV-N, or drawn as SVG. This design gives the same to Rust:

1. **a generated builder** per template, from the values of a record to a PROV document;
2. **the PROV model** it needs: statements, attributes, qualified names, namespaces, and a factory;
3. **the serialisers**: PROV-JSONLD, PROV-N, and SVG through Graphviz;
4. **the document endpoints** of the Rust server, which today answer 501.

The result is **compatible with Java**: the same record gives the same document, byte for byte (§6).

**Out of scope**

- Reading PROV-JSONLD or PROV-N in Rust.
- The other drawings of Java: PNG, PDF, Mermaid, the "qualified" layouts, the visualisations of templates.
- The expansion of a template at run time from bindings; only compiled templates are expanded.
- The other members of the Java builder: the variants of `make` with a continuation, typed records, type propagation, `main`.
- PROV statements that the Java builder does not write today (§4.4), dictionaries, `mentionOf`.

## 2. The design in one page

```
   template + bindings
        │  prov-template-compiler
        ├──────► Java builder        (as today)
        └──────► Rust builder        (NEW, part of the catalogue's crate: §4)
                     │ calls
                     ▼
        ┌─────────────────────────── modules-rust/prov-model (NEW) ──────────────────────────┐
        │ model, factory, namespace (§3)   merge (§3.4)   jsonld (§5.1)   provn (§5.2)   dot (§5.3) │
        └────────────────────────────────────────────────────────────────────────────────────────┘
                     ▲
   the catalogue's crate + provstore-server, linked in one program (§8.2)
   record ──► GET /template/{template}/{id}.jsonld | .provn | .svg ──(svg: the program dot)──► document
```

| | Decision | Section |
|---|---|---|
| E1 | One new crate, `prov-model`, independent of the store. It holds only what builders and serialisers use. | §3 |
| E2 | The builder is **generated code**, from the same PAST statements as the Java one. The compiler's logic for templates is not written twice. | §4 |
| E3 | Jackson is **not ported**. Each serialiser is a short hand-written writer of one fixed layout. | §5 |
| E4 | Compatible means **the same bytes** as Java, tested so. This includes Java's order of hashed collections, which is emulated. | §6 |
| E5 | Times are written in the **time zone of the machine**, as in Java. Random identifiers and `PROV_API` are given by the caller. | §3.5 |
| E6 | The builders are an ordinary part of the catalogue's generated crate, **linked with the service**: the service is built again for each catalogue. | §8.2 |
| E7 | SVG is drawn by the program `dot`, from the same Graphviz text as Java's. | §5.3 |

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
pub struct Statement    { pub kind: Kind, pub id: Option<QualifiedName>, pub arguments: Vec<Option<QualifiedName>>, pub times: Vec<Option<String>>, pub attributes: Attributes }
pub struct Bundle       { pub id: QualifiedName, pub statements: Vec<Statement>, pub namespace: Namespace }
pub struct Document     { pub items: Vec<StatementOrBundle>, pub namespace: Namespace }
```

(Sketch. Built with `Arc`, since documents cross threads in the server, and with one structure for all statements: a table by `Kind` says what its arguments and times are, so that the serialisers and the merge need no code per kind.) There is no `ProvFactory` trait: with one implementation it would add nothing (P2).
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
  `2026-07-01T10:00:00.000Z` by a server in UTC and `2026-07-01T11:00:00.000+01:00` by one in London. Rust does the same (P5, ruled): the **zone of the machine**, as the environment
  variable `TZ` or the system gives it. It is read with the C library's `localtime_r` (crate `libc`, already among the server's dependencies), so no table of time zones is added.
  Compared with Java in seven zones, 40,000 times in each, many of them close to a change of the clocks, with and without a zone in the text: no difference at all in UTC, none from 1970 on
  in London, New York, Kolkata, Lord Howe and Dublin, and none in the decades of the 1900s, 1920s, 1940s and 1960s in the three of them where these were looked at (London, New York, Kolkata). One difference is stated:
  - where the two machines have other editions of the time-zone tables: Casablanca differed (2,236 of 20,000 between 1970 and 2037, and all later ones). Java carries its own tables, Rust uses the system's.

  Two servers give the same document only if they run in the same zone. In a container, the image must have the system's tables (`tzdata`), or every zone is taken as UTC without a word:
  the server writes its zone in the log when it starts.
- **Which texts are times.** Java accepts more than date-times: `2026-07-01`, `2026`, `10:00:00`, `T24:00:00`, and refuses `2026-07-01 10:00:00` and
  `2026-07-01T10:00Z`. A text without zone is taken in the machine's zone; when the clocks go back and it names two instants, the later one, as Java does. A refused text is an exception in Java, a typed error in Rust.
  Java writes a date before 15 October 1582 in the Julian calendar (`0001-01-01` becomes `0001-01-03`), and takes the zone's present offset, without summer time, before 1900: Rust does both (DR2).
- **Random identifiers.** A bundle without a value gets a random `uuid`. The caller passes the source of identifiers, so that tests can fix it.
- **`PROV_API`** and the other variables substituted in prefixes (`${PROV_API}/live/file/`) are passed by the caller; one that is undefined is left as written, as in Java.

## 4. The generated builder

### 4.1 What is generated

For `plead_transforming`, in the catalogue's crate, beside its beans (P3, ruled: an ordinary part of the crate, not an option of cargo). The configuration of the catalogue names where `prov-model` is,
as `rust_store_api` does for the store; a catalogue that does not name it gets the crate of today.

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

### 5.3 SVG, through Graphviz

Java makes an SVG in two steps: `prov-dot` writes the document in Graphviz's notation, then runs `dot -Tsvg`. Rust does the same (P7, ruled: the service may count on `dot`).

**The text.** `ProvViz` and `ProvToDot` turn a document into nodes, edges and attribute boxes, then into text. What the service uses, the plain layout with values cut at 100 characters, is
ported to a module `dot`; since 2026-12-28 the layouts `qualified` and `qualified-inv` are too (T90), and Mermaid is not. The attributes by which a document asks for a colour or a style (`dot:fillcolor`, …) are ported too. The prototype wrote the same bytes as Java for 1,030 documents, without those attributes.
The text being the same, so is the SVG, **for the same version of Graphviz and the same fonts**.

**The program.** `dot` is run by the server, not by `prov-model`, which only writes text. The text goes to its standard input (no temporary file: the output was the same); its messages are read and logged without the values of the record.
Limits that Java does not have: a time (30 s by default; then the program is stopped, and the answer is 504), and a number at once (as many as processors), so that a few large documents cannot stop the service.
Its path is a setting, `dot`, by default the one found in `PATH`; the server looks for it when it starts and says so in the log. Without it, SVG alone is answered 501.

**A case that fails in both.** A control character in a value (U+0001) makes `dot` refuse the text. Java's service fails. Rust answers 500 and says that Graphviz refused the document.

**Time.** The drawing of 50 records takes 0.1 s, of 500 records 1.9 s, and of 5,000 records five and a half minutes, nearly all of it Graphviz's: a large document is to be read in another format, and the limit protects the service.

**A client that leaves** does not stop its drawing, which ends by itself or at the limit. To notice it, the server would have to read the connection while it answers, and could not tell a client that has gone from one that has only finished sending.

**Links.** A drawing has the addresses of its nodes as links, and those that a template asks for with `dot:url`. As in Java, they are not checked: a template that makes one from a value of a record lets that value choose the address.

### 5.4 Size

The model, merging, PROV-JSONLD, PROV-N and the emulation of §6 take about 150 dense lines in the prototype. A readable and documented version will be several times longer, but remains a small crate. Graphviz's text adds some 35. The only dependency is `libc`, for the time zone.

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

The merge copies relations this way, so the service's documents lose them, while the builder's own document has them. Filed as **T78**; corrected on 2026-12-25 (DR1).
Recommendation (P4): **correct Java first**, and have Rust follow the corrected Java. Reproducing a defect to be removed later costs twice. No template of the library puts a label on a relation, so its documents do not change.

## 8. The server

### 8.1 Endpoints

With the Java service's paths, and its media types `application/ld+json`, `text/provenance-notation` and `image/svg+xml`:

| | |
|---|---|
| `GET /template/{template}/{id}.jsonld`, `.provn`, `.svg` | the document of a record; of a composite, the documents of its elements, merged |
| `POST /templates.jsonld`, `.provn`, `.svg` | a list of records (`{"key": [{"isA": …, "ID": …}]}`), merged |
| `GET /template/{template}/{id}/{variable}[.ext]` | only the entity, agent or activity that is the value of the variable |
| `GET /live/{relation}/{id}[.ext]` | the same node, from the records that mention it (30 at most, as in Java, which does not say which 30) |

The last one is not offered today (store design, §8.1). It is included because the identifiers in the documents **are** its addresses (`…/live/file/12`): without it, they lead nowhere (P8).
Without extension, the type is chosen from `Accept` as Java does: the format named with the greatest weight, and among equals PROV-N, PROV-JSONLD, SVG. With only a wildcard that takes one of them: SVG if HTML is named too, as by a browser, else PROV-JSONLD.
A request that takes none of them is answered 406; one without `Accept` gets PROV-JSONLD.

**Where the answers differ from Java's** (found by DR10; no document differs):

| Request | Java | Rust |
|---|---|---|
| a template or a relation that the catalogue does not have; a list that is not of the form asked | 500, with the exception | 400, in words |
| a variable that the template does not have, or that names no entity, activity or agent | 500, with the exception | 400, in words |
| a variable that has no value in the record | 500 | 200, a document without statements |
| a key of a list without `ID` | 200, the key is dropped | 400 |
| an address with an extension, from a client whose `Accept` does not take that format | 406 | 200, the format of the extension |
| an unknown extension; an identifier that is not a number; nothing acceptable | 400, 404, 406 | the same status, another text |

**Access** is that of `.csv`: the document is made from the records that the principal may read, by the same function of the store. A record the principal may not read gives what it gives in Java, a document without statements.
The log names the template and the identifier, never a value.

### 8.2 The service is linked with the catalogue's crate (P3, ruled)

Until now the server is generic: one program, which reads the catalogue's descriptor at run time (D2 of the store). Builders are compiled code, so the service is now **built for a catalogue**:

- `provstore-server` is already a library with a small `main`. That `main` becomes a function, `run(catalogue)`.
- The compiler writes in the catalogue's crate, beside the beans and the builders, a program of a few lines that calls it. Under the feature `server`, so that a client that only wants the beans does not
  compile a server: `cargo build --release --features server` gives `plead_catalogue_server`.
- The crate holds its descriptor and its SQL already (`catalogue.json`, `catalogue.sql`). The program takes them from there: the setting `descriptor` is no longer needed, and `install` no longer needs a file. If `descriptor` is set and
  names another catalogue, the program refuses to start: builders and descriptor cannot disagree.
- **When templates change**, the compiler writes the crate again, and the service is built and deployed again, as the Java service is.

```rust
pub trait Documents: Send + Sync {                       // implemented by the generated CatalogueDocuments
    fn document(&self, template: &str, values: &Map<String, Json>, cx: &Context) -> Result<Document, DocumentError>;
}
```

Recording and questions keep reading the descriptor, now the linked one: nothing in them changes. The generic program remains, for a catalogue without builders and for the tests of the store, and answers 501 to documents, as now.

**The image.** Today's holds one static program and nothing else. The service's image is now built for a catalogue, from the crate named at the build, and has Graphviz, fonts and `tzdata`: Alpine rather than an empty image.
It is larger: 63 MB, where the generic one has 8 MB (`modules-rust/Dockerfile.catalogue`).

*Considered and left*: the template's statements as data in the descriptor, interpreted by one generic program (a second description of the expansion, and an interpreter to keep compatible); and another program asked over HTTP, as for the explanations.

### 8.3 Configuration

`prov_api` is what `${PROV_API}` stands for, with the default of the Java service (`http://localhost:8080/ems/provapi`). A deployment that replaces the Java service must give it the same value, or the identifiers in its documents change.
`dot`, `dot_timeout` and `dot_at_once` are described in §5.3. The zone is the machine's, with no setting: `TZ` sets it.

## 9. Where it goes

| | |
|---|---|
| `modules-rust/prov-model` | new crate: model, merge, `jsonld`, `provn`, `dot`, Java's orders |
| `compiler/expansion/` | the Rust class, beside the Java one |
| the generated catalogue crate | the builders, always; the feature `server`, which adds the program |
| `modules-rust/provstore-server` | the endpoints, the trait, running `dot`, `main` moved to a function; the image, with Graphviz, fonts and `tzdata` |
| `modules-rust/prov-model/java` | the Java program that writes the reference files; built only for these tests |

## 10. How it is tested

1. **Generated documents.** A Java program makes random sets of documents, of every supported statement and value, writes them in a neutral form, and as Java serialises them. Rust reads the
   neutral form and must write the same bytes. The seed is printed; the set covers absent arguments, prefix clashes, escapes, languages, bundles and merges.
2. **Builders.** For each template of the library: records with all values, with some absent, with special characters; from record to file in both languages; the same bytes.
3. **Reference files** in the repository, a small part of the above, so that `cargo test` checks them without Java.
4. **Over HTTP.** The same record asked of the Java service and of the Rust server, on one database: the same bytes, the same type.
5. **Time zones.** The comparisons are run in UTC and in London, and times alone in five more zones.
6. **SVG.** The Graphviz text is compared as the other formats are; the SVG once, over HTTP, with one Graphviz for both servers.
7. **Read back by Java.** A sample of Rust's files is read by the Java readers and compared as documents. It protects from a mistake shared by a test and its reference.
8. **The other generated languages** are unchanged, byte for byte (§4.2).

## 11. What was tried, and what was not

A throwaway prototype, not in the repository. Java's files were written by the current classes of the Java modules `prov-model`, `prov-jsonld`, `prov-n` and `prov-dot`.

| Tried | Result |
|---|---|
| Model, merge, JSON-LD and PROV-N, on random sets of documents and on those of the library's 15 builders | the same bytes: 12,060 files of 12,060 (JDK 23, UTC); 1,260 of 1,260 (JDK 21, UTC); 1,260 of 1,260 (JDK 25, London time) |
| From a record to files, the 15 builders put into Rust by a script from the generated Java | the same bytes: 60 files of 60 (4 records per builder; the first alone, and the four merged) |
| The Graphviz text, on 500 random sets and the 15 builders, direct and merged | the same bytes: 1,030 of 1,030 (JDK 21, UTC) |
| The machine's time zone in Rust, seven zones, 40,000 times each | the same from 1970 on, but for Casablanca; before, see §3.5; the crate itself, DR2, is the same from the year 1 to 2500 in UTC and five zones, 100,000 times each, but for three in Dublin in 1925 |
| The text of doubles and floats | 300,000 values of each, no difference (JDK 21) |
| The present emitter on the builder's class, one template | runs; the result does not compile (§4.2) |
| Which texts Java takes as times | 18 texts, two zones (§3.5) |

**Not tried by the prototype** (what the stages have tested since is on the board): a Rust builder produced by the compiler itself; the less usual forms of times in Rust (a date alone, a year alone); the catalogue's crate linked with the server; the server's endpoints, and `dot` run by it; a comparison through HTTP; statements that no template of the library has
from a builder (they are covered as documents only); long documents and speed.

**Risks**

| | | What limits it |
|---|---|---|
| The emitter needs deeper changes than annotations | medium | the way back of §4.2; decided at DR5, before any server work |
| A difference with Java that no test shows | low | random sets, and the comparison over HTTP |
| Order in a future JDK | low | references are made by the JDK of the build; §6 |
| Two servers in other zones, or with other tables of time zones, or another Graphviz | certain where it is so | documented, and said in the log at the start: the same instants, written otherwise |
| `dot` run on what users recorded | low | the text is quoted as in Java; a limit of time and of number; no shell |

## 12. Questions for Luc

**Accepted 2026-12-25**: every recommendation that is not marked as ruled otherwise.

| | Question | Recommendation | Otherwise |
|---|---|---|---|
| **P1** | What does compatible mean? | **The same bytes** as Java (§6, A). | The same statements, in any order; or make Java sort. |
| **P2** | The shape of the Rust model? | **Ruled (2026-12-25)**: one new crate, named `prov-model`. It holds the serialisers too, which Java has in modules of their own. | |
| **P3** | How does the server reach the builders? | **Ruled (2026-12-25)**: the builders are compiled as part of the crates that the template compiler generates, and linked with the service, which is updated and built again accordingly (§8.2). | |
| **P4** | The attributes that Java loses (T78)? | **Correct Java first**; Rust follows. | Reproduce the loss in Rust. |
| **P5** | Times? | **Ruled (2026-12-25)**: the time zone of the machine (§3.5). | |
| **P6** | How is the builder generated? | **From the same PAST**, with a dedicated writer as the way back (§4.2). *Settled at DR5: the dedicated writer.* | The dedicated writer at once. |
| **P7** | SVG? | **Ruled (2026-12-25)**: the Rust service may count on Graphviz's `dot`, as Java's does (§5.3). | |
| **P8** | `GET /live/{relation}/{id}`? | **Include it**: the identifiers in the documents are its addresses. | Leave it out, as today. |
| **P9** | The statements that the Java builder omits silently (§4.4)? | **Leave them**, the same in both. | Add them to Java, then to Rust: a ticket of its own. |

