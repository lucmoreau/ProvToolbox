# Heterogeneous composite templates: implementation board

Status: **proposed 2027-01-01 (T95). No stage is started**: ruled on 2027-01-02: H1 to H10 and H12 (design §12.1);
open: H11 (the stores, HC7 and HC8; not final, to look at again there) and H13 (HC11). Implementation starts on Luc's word.
Markers are negative numbers (design §2), in every test below. H2 is ruled: a member is a list of two names.
Design: [HETEROGENEOUS-COMPOSITES-DESIGN.md](HETEROGENEOUS-COMPOSITES-DESIGN.md) (sections are cited as §, questions as H, checks as C).

## Rules

- **Branch.** The work is on `claude/heterogeneous-composites`, one commit or more per stage, each naming its stage (`HC1`, …).
  Merged into `development2_0` on Luc's word only.
- **A stage is complete** when its "Done when" is met, its tests pass, the ordinary Maven build passes for the modules it
  touches, and this board says so, with what was not verified.
- **Nothing generated today changes.** A catalogue without a composite of the new form generates what it generates today: the
  Java, Python, JavaScript, Rust, SQL, JSON schema and descriptor written for `prov-template-library` are compared before and
  after each stage that touches the compiler. A difference is a defect of the stage.
- **The new path is measured against today's.** The composite of one type written in the new form (§3) must store, answer and
  hash what the same composite in today's form does. This is the reference until a second type is added.
- **SQL is run, not read.** No client is written against a generated function that has not been loaded and called on PostgreSQL.
- **A question met on the way** is added to §12 of the design with a recommendation, and noted here. If it does not block, the
  work goes on with the recommendation.

## The test catalogue

`modules-template/prov-template-compiler/src/test/resources/hc/`, made in HC1 and used by every stage (H9). It holds copies of
the `plead` templates `plead_training`, `plead_validating`, `plead_transforming`, `plead_filtering` and `plead_splitting`, and:

| Composite | Form | For |
|---|---|---|
| `transforming_old` | today's | the reference |
| `transforming_new` | new, one type, the same sharing | equality with the reference |
| `fit_and_score` | new, two types, one shared variable | example 1 |
| `preparing` | new, two types, two shared variables | example 2: markers across types |
| `pipeline` | new, three types, with `feeding` | example 3 (HC11 only) |

and one catalogue file per refusal of §3.1, each failing one check.

## Stages

| | Stage | Needs | Size | Status |
|---|---|---|---|---|
| HC1 | The declaration, the model and its checks | H1, H2, H8 | M | ⬜ |
| HC2 | The template of a composite, and the warning | HC1, H7 | S | ⬜ |
| HC3 | SQL | HC1, H3, H4 | L | ⬜ |
| HC4 | The catalogue descriptor, version 2 | HC3 | S | ⬜ |
| HC5 | Java beans, builders and JSON schema | HC1 | L | ⬜ |
| HC6 | Java enactors, completers, SQL integration | HC3, HC5 | L | ⬜ |
| HC7 | The Java service | HC6 | L | ⬜ |
| HC8 | The Rust store and server | HC4 | M | ⬜ |
| HC9 | Rust beans: a sum of classes in PAST | HC5, HC8 | L | ⬜ |
| HC10 | Python and JavaScript | HC5, H10 | M | ⬜ |
| HC11 | Feeding an input | HC7, HC8, H5 | L | ⬜ |
| HC12 | Documentation, the library, final check | all, H9 | S | ⬜ |

Sizes compare the stages with each other (S, M, L); they are not durations.

```
HC1 ──► HC2 ─────────────────────────────────────────────┐
  ├───► HC3 ──► HC4 ──► HC8 ──────────┬──► HC9 ──┐        │
  │       └──────────┐                │          ├──► HC11 ──► HC12
  └───► HC5 ──► HC6 ─┴─► HC7 ─────────┼──────────┘        │
          └───► HC10 ─────────────────┴───────────────────┘
```

After HC3 a composite of several types can be stored by a call in SQL. After HC7 the Java service records and reads one, from
typed Java beans, JSON or CSV: the first aim. After HC8 the Rust store does, from JSON. HC9 and HC10 are the typed clients in
the other languages. HC11 is the extension.

---

### HC1. The declaration, the model and its checks (§3, §6.1)

**What**: `consistsOf` as a string or a list and `sharing` as a list or an object, in `CompositeTemplateCompilerConfig` and in
`template-project-schema.json`. `CompositeModel.resolve`, with checks C1 to C10. `ConfigProcessor` resolves every composite
before generating anything; a composite of the new form is refused after its checks with "not generated yet", until HC3 and HC5
take it. The inventory of §7.2 is confirmed against the code, class by class, and corrected in the design.

**Touches**: `compiler/configuration/`, `compiler/CompositeModel` (new), `compiler/ConfigProcessor`, the project schema,
`privacy/PrivacyPolicy.checkComposite` (C7 per member).

**Tests**: the test catalogue; one test per check, each asserting the message; today's form and its equivalent in the new form
resolve to equal models; an input in `sharing` of today's form is refused with a message (C3; §9, the defect noted in `TODO.md`).

**Done when**: the tests pass, and `prov-template-library` compiles to the same files as before.

### HC2. The template of a composite, and the warning (§4.1, §7.5)

**What**: from a model, the PROV document of the composite's template: one copy of each type's template, members replaced by
shared variables, other variables renamed `t.v`. Written as PROV-N beside the catalogue's templates. The warning of §3.1 for
attributes that PROV allows once.

**Touches**: a new class beside `CompositeModel`; the templates are read as `ConfigProcessor` already reads them.

**Tests**: the documents made for `fit_and_score` and `preparing` equal `e1-fit-and-score.provn` and `e2-preparing.provn` of the
design's figures, once those have their attributes back; the warning for `fit_and_score` names `tmpl:startTime` and its two members.

**Done when**: the tests pass. The drawing and the page are HC12.

### HC3. SQL (§6.2)

**What**: for a composite of the new form: `insert_<c>__<t>` per type, `insert_<c>_array`, the linker with `template`, the
composite table, `insert_<c>_and_linker`.

**Touches**: `compiler/sql/CompilerSqlComposer`, `compiler/CompilerSQL`, and `ConfigProcessor` where it calls them.

**Tests**, on PostgreSQL, through the harness the Rust store's tests already have (a database per test):

- the script of the test catalogue loads;
- `transforming_new` against `transforming_old`: same rows in `plead_transforming`, same identifiers allocated, same order, for 1,
  3 and 5,000 elements;
- `fit_and_score`: the two elements hold one activity; two pairs with two markers (−1, −2) hold two;
- `preparing`: the record of example 2, and the same elements with other markers;
- order: elements of two types interleaved are answered, and linked, in the order sent;
- an element without a marker: the answer has fewer rows than the submission (what the stores will check);
- two types whose tables hold the same identifiers: the linker tells them apart.

**Done when**: the tests pass; the SQL of `prov-template-library` is unchanged. The sketch of §6.2 is replaced in the design by
what was generated, with what differed.

### HC4. The catalogue descriptor, version 2 (§6.3)

**What**: `CatalogueDescriptor.composite` for the new form; `catalogue-descriptor-schema.json`; version 2 only for a catalogue that
has such a composite.

**Tests**: `CatalogueDescriptorTest` and `CatalogueSchemaTest` on the test catalogue; the signature of each generated function,
as PostgreSQL reports it, against the descriptor (as RS3 did); the descriptors of the library are unchanged.

**Done when**: the tests pass.

### HC5. Java beans, builders and JSON schema (§7.1, §7.2, §7.4)

**What**: the three element interfaces; variants that implement them, with `share<S>`; the composite's three beans, with
`shareAll<S>` and `distinct<S>`; the builder (`args2csv`, `args2Records`, `toBean`, `isCompositeOf`) choosing by template; the JSON
schema with `oneOf`.

**Touches**: `CompilerBeanGenerator` (`generateBean`, `newVariant`, `generateCompositeList`, the mutators),
`common/CompilerCommon`, `CompilerProcessor`, `CompilerIntegrator`, `CompilerJsonSchema`.

**Tests**: the generated Java of the test catalogue compiles; a bean of `preparing` built as in example 2 is written as CSV and as
JSON and read back equal; its JSON is valid against the generated schema, and is not when an element has a template that is not
an element type; the beans of `transforming_new` and `transforming_old` write the same CSV lines for their elements.

**Done when**: the tests pass; the generated Java of the library is unchanged.

### HC6. Java enactors, completers, SQL integration (§7.2)

**What**: the generated classes that call the database and complete the beans: `CompilerSqlIntegration` (the composite enactors and
completers), `CompilerBeanCompleter2Composite`, `CompilerBeanEnactor2Composite` and `…WithPrincipal`,
`CompilerCompositeConfigurations`, `CompilerTableConfigurator`, and the linkers of `CompilerCatalogueDispatcher`.

**Tests**, with a database: the composites of the test catalogue enacted from typed beans, and their beans of outputs completed:
each element has the outputs of its own type, in the order sent; `transforming_new` as `transforming_old`.

**Done when**: the tests pass; the generated Java of the library is unchanged.

### HC7. The Java service (§8.1)

**What**: submission in JSON and in CSV; an element of a template that is not an element type refused before anything is
stored; reading a composite and replaying a submission key; the search with composites (`AND link.template`); hash and
verification; the document of a record.

**Touches**: `service/TemplateLogic`, `service/dispatch/EnactCsvRecords`, `service/TemplateQuery`, `service/TemplateService`
(`Linker`).

**Tests**: integration tests of the service on the test catalogue: each of the above; a CSV composite without a count is refused;
a member given zero or a positive number is refused, nothing stored (H11);
traversals (design §8.5), with no change to their functions: backward from a record that uses the shared file of example 2
reaches the elements of both types and their two files; forward from one of those files reaches the shared file and not the
other file; a traversal that starts from the composite is refused;
a resend with another number of elements is refused and one with the same is answered with the first record; the document of the
record of example 2 has one activity and two resulting files (compared with `e2-preparing-record.provn`); the search with composites
with two types of equal identifiers.

**Done when**: the tests pass, and those of `service-templates-core` as before. **The first aim is reached here.**

### HC8. The Rust store and server (§8.2)

**What**: the descriptor of version 2 in `provstore-api`; recording with one parameter and the positions per type; reading,
hashing, verifying, access control, documents, for a composite whose linker names the template of each element.

**Tests**: the store's tests on the test catalogue; **the comparison with the Java service** on the same database, as the store's
conformance tests do for today's composites: same rows, same answers, same hashes, same edges of the traversals of HC7, for each composite of the test catalogue.

**Done when**: the tests pass, and the store's tests on the library's catalogues as before.

### HC9. Rust beans: a sum of classes in PAST (§7.1)

**What**: PAST can say that an interface has a closed list of implementations. The Rust emitter writes it as an `enum`, read and
written by `isA`; the other emitters as an interface. The generated trait of inputs for a composite of the new form.

**Touches**: `compiler/past/` (the model, the checker's registries, the Rust emitter and its notes `RUST_*.md`).

**Tests**: the generated crate of the test catalogue compiles; a composite of `preparing` built in typed Rust is recorded in the
store and read back; `RustEmitterTest`; the generated Rust of the library is unchanged.

**Done when**: the tests pass. If the notion costs more than a stage, the stage stops at a report and a proposal, and the Rust
client keeps the JSON call of HC8.

### HC10. Python and JavaScript (§7, H10)

**What**: what HC5 and HC6 write, through the Python and JavaScript emitters.

**Tests**: as T50 and T53 test today's composite: every generated module loads; a composite of `preparing` is built, written as
CSV and JSON, and equals what Java writes. `forms.html` is looked at with the test catalogue: what it does with a composite of the
new form is reported here, and corrected if it is small, or filed as a task.

**Done when**: the tests pass; the generated Python and JavaScript of the library are unchanged.

### HC11. Feeding an input (§9, H5)

**What**: `feeding` in the declaration and the model, with its checks; the array function, where a fed input
takes the identifier allocated for its marker (H13: the declaration says it holds one); both stores refusing a fed marker that
no member holds.

**Tests**: `pipeline`, in SQL, in the Java service and in the Rust store: three elements, two fed inputs, one record; a fed input
given the identifier of a file that exists: refused, as a marker that no member holds, nothing stored; backward from the pipeline reaches the file that was split; the document
of the record compared with `e3-pipeline.provn`.

**Done when**: the tests pass. H5 is ruled: built, and last.

### HC12. Documentation, the library, final check (§7.5)

**What**: the page of a composite of the new form (`CompilerDocumentation`): types, shared variables, warnings, and the drawing of
its template. The guide of the template compiler and `modules-rust/README.md`. If H9 says so, `plead_fit_and_score` and
`plead_preparing` in `tp_plead.json`. The design's "as built" notes, and T95 to `DONE.md` with what is left.
**A ticket is filed here for H6** (how many elements of each type a declaration may require), as Luc ruled.

**Tests**: the full build; the comparisons of the "nothing generated today changes" rule, one last time, over the whole library
(with the two new composites as the only differences, if H9).

**Done when**: the build passes and this board says what was verified and what was not.
