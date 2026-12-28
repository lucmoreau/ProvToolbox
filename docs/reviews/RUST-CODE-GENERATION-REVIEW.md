# Review of the Rust code generation

**Date**: 2026-12-23 · **Status**: the review is §1–§11, written before any change; two rounds of changes to the emitter followed on the branch `claude/rust-generation-idiom`, reported in §12 and §13.

**Reviewed**: the Rust emitter ([Rust.java](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java), 4,914 lines, with its registry and its notes `RUST_*.md`), the PAST builders that feed it (the `Compiler*` classes), and the Rust it generates for three catalogues: `plead` (4,170 lines in 72 files), `datatypes` (2,400 lines) and the `t36` flow fixture (4,561 lines).

**Method**: reading the generated code, `cargo clippy` (1.92) on it, and a benchmark that counts time and heap allocations ([rust-code-generation-bench.rs](rust-code-generation-bench.rs); release build, Apple M4 Max).

---

## 1. Answers to the three questions

**How efficient is the generated Rust?**
The beans are efficient: plain structs with serde derives, and a bean of inputs is written to JSON in about 275 ns with 3 allocations.
The classes around the beans are not: they are Java written in Rust syntax, and they allocate 2 to 8 times more than the same logic written for Rust.
None of it matters to the speed of recording in a store, where one record costs about 0.5 ms; it matters for code that uses these classes in memory, and for anyone who reads them.

**Is the memory management suitable?**
It is safe: there is no `unsafe`, no `Rc`, no `RefCell`, no leak by construction.
It is not suitable in three respects:

- **Cloning stands in for ownership.** The emitter clones wherever Java would share a reference, including values it then drops (§4, M1–M3).
- **`Option` stands in for "not yet assigned".** Fields that a constructor always sets are `Option<T>`, and every use is `.as_ref().unwrap()` (M5).
- **`Box<dyn Any>` stands in for `Object`.** Values that Java holds as `Object` are boxed and downcast at run time (M6).

**Do we need to review the PAST code and add Rust annotations?**
Yes. About half of the findings are the emitter's and need no change to PAST (§7).
The other half come from PAST saying less than Rust needs to know: who owns a parameter, whether a field can be absent, whether a loop is over a collection, whether a value is one of a closed set of types.
§6 lists nine places in the builders to review and §8 proposes six annotations and two additions to PAST.

Four findings are faults of behaviour, not of style: C1–C4 in §5.

---

## 2. Measurements

Generated code for `plead`, unmodified. "Allocs" is heap allocations per call.

| Operation | Time | Allocs | Bytes |
|---|---:|---:|---:|
| `PleadFilteringInputs::new()` | 17 ns | 1 | 61 |
| `inputs.clone()` (11 fields set) | 111 ns | 6 | 151 |
| `inputs.to_json()` (pretty) | 301 ns | 3 | 896 |
| `serde_json::to_string(&inputs)` | 275 ns | 3 | 896 |
| `serde_json::from_str::<Inputs>` | 348 ns | 6 | 151 |
| `BeanLocalEnactor3`, one bean | 133 ns | 1 | 89 |
| `BeanHistory<BeanLocalEnactor3>`, one bean | 369 ns | 14 | 635 |
| `BeanLocalEnactor3`, composite of 100 | 35.4 µs | 918 | 51,317 |
| The same loop written by hand, no clone | 20.4 µs | 113 | 17,221 |
| `BeanHistory<BeanLocalEnactor3>`, composite of 100 | 61.5 µs | 2,330 | 165,822 |
| `BeanCompleter2` from a map of 3 values | 186 ns | 8 | 269 |
| `serde_json::from_str::<Outputs>`, same 3 values | 83 ns | 1 | 61 |

What the numbers say:

- **The one allocation of `new()` is the template's name.** `is_a` is a `String` copied from a literal into every bean (M4).
- **The composite loop allocates 9 times per element where 1 is needed.** Removing the clones, and reserving the vector, takes 42% off the time and 88% off the allocations.
- **`BeanHistory` allocates 14 times for one bean where 8 are needed.** The other 6 are a clone of a bean that is dropped on the next line (M2).
- **`BeanCompleter2` does in 8 allocations what serde does in 1.**

Sizes: `PleadFilteringInputs` is 192 bytes, `PleadFilteringBean` 208, `PleadFilteringOutputs` 48. An `Option<i32>` takes 8 bytes and an `Option<String>` 24; that is as good as it gets without changing the types.

### Clippy

`cargo clippy` on `plead` as generated gives 246 warnings. Each generated file opens with `#![allow(dead_code, unused_variables, unused_imports, unused_mut)]`; 29 files have the line twice (116 of the warnings), and the line hides 46 more.

| Lint | plead | What it shows |
|---|---:|---|
| `clippy::duplicated_attributes` | 116 | The `#![allow]` line written twice |
| `clippy::clone_on_copy` | 50 | `.clone()` on `Option<i32>` |
| `clippy::new_without_default` | 23 | `new()` with no `Default` |
| `unused_imports` (hidden) | 17 | |
| `unused_variables` (hidden) | 16 | |
| `unused_mut` (hidden) | 12 | `let mut` on everything |
| `clippy::too_many_arguments` | 12 | `process` with one argument per variable |
| `clippy::needless_borrow` and `…_for_generic_args` | 14 | `&bean` where `bean` is already `&T` |
| `clippy::needless_question_mark` | 7 | `Ok(x?)` |
| `clippy::unnecessary_cast` | 6 | `[i as usize]` where `i` is `usize` |
| `clippy::assign_op_pattern` | 5 | `i = i + 1` |
| `clippy::bool_comparison` | 4 | `== false` |
| `clippy::ptr_arg` | 4 | `&Vec<T>` for `&[T]` |
| others | 6 | `collapsible_else_if`, `useless_vec`, `redundant_field_names`, `dead_code` |

---

## 3. Efficiency

**E1. The beans and their JSON are fine.** A bean is a struct of `Option` fields with `#[serde(skip_serializing_if)]`; this is what one would write by hand. The store records a bean through serde, so the path that matters for recording uses the good part.

**E2. `to_json()` pretty-prints.** Every bean's `to_json` calls `serde_json::to_string_pretty` ([Rust.java:1496](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java)). It costs 10% more time and longer text than the compact form. Compact should be the default, with `to_json_pretty` beside it.

**E3. Maps are searched three times where once is enough.** `IdentifierRegistry::new_identifier` does `contains_key`, `insert`, `get`, then `contains_key`, `insert`, `get_mut`, each hashing the key again; `BeanLocalEnactor2` does `get(..).is_none()`, `get(..).unwrap().contains_key(..)`, `get(..).unwrap().get(..)`. Rust's `entry` does each in one search. This is the larger part of the 20 µs that remain in the hand-written loop.

**E4. Maps are keyed by names known at compile time.** `HashMap<String, HashMap<i32, i32>>` holds one inner map per shared variable, found by its name as text (`"transformed_file"`) for every element. A struct with one field per shared variable needs no hashing and no `String`.

**E5. Dynamic dispatch where the type is known.** `BeanHistory` holds `merger: Option<Box<dyn BeanMergerInterface>>`, always a `BeanMerger`, which has no state. `process` methods take `impl Processor<T> + 'static` by value. A concrete field, or a type parameter, costs nothing at run time.

**E6. Atomic counters behind `&mut self`.** `IdentifierRegistry` counts with `AtomicI32` and `Ordering::SeqCst`, inside methods that take `&mut self`. Exclusive access is already guaranteed; a plain `i32` does the same. The atomics also keep the struct from deriving `Clone`.

**E7. `BeanCompleter2` is a fifth of the crate and duplicates serde.** It is 757 of `plead`'s 4,170 lines: for each field, an `if` on a getter, an `else if` on a map, a downcast. `#[derive(Deserialize)]` on the bean already does this, faster (§2). See P5.

---

## 4. Memory management

**M1. `add_elements` takes its argument by value and clones it.**

```rust
pub fn add_elements(&mut self, o: PleadTransformingBean) {
    self.elements.push(o.clone());
}
```

The parameter is owned; the clone is made and the original dropped. The callers clone as well (`bean.add_elements(PleadTransformingBean::new().clone())`), because the emitter clones the argument of any method whose name begins with `add_` ([Rust.java:3826](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java)). One element is allocated three times.

**M2. A value is cloned at its last use.** `self.history.as_mut().unwrap().push(Box::new(bean.clone()))` is the last statement to use `bean`. The registry's `BOX_CLONE` treatment cannot know that; a last-use test in the emitter can.

**M3. Elements are cloned to be read.** `let mut in1 = bean.elements[i as usize].clone();` copies an element of 13 fields, to pass `&in1` to a method that only reads it. The emitter turns every `list.get(i)` into `[i as usize].clone()` ([Rust.java:3525](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java)).

**M4. The template's name is a heap `String` in every bean.** `is_a` and `consists_of` are constants of the type, allocated at each `new()` and at each `clone()`. This is also behind C1.

**M5. Fields that are always set are `Option`.** The rule is "a field without an initialiser is `Option<T>`" ([RUST_OPTION_FIELDS.md](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/RUST_OPTION_FIELDS.md)). It is right for a bean's variables, which can be absent. It is wrong for fields the constructor always assigns:

```rust
pub struct IdentifierRegistry {
    counter_map: Option<HashMap<String, AtomicI32>>,
    recorded_values: Option<HashMap<String, Vec<i32>>>,
    counter_initial_value: Option<i32>,
    negative: Option<bool>,
}
```

Each use is then `self.counter_map.as_mut().unwrap()`. `plead` has 82 `.unwrap()`; most are of this kind. Each is a place where the program can stop, for a case that cannot occur.

**M6. `Box<dyn Any>` for Java's `Object`.** It appears in the history (`Vec<Box<dyn Any>>`), in the completer's map (`HashMap<String, Box<dyn Any>>`), in `Getter::get`, and in what `Subtypes::from_general_*` returns. Each value is a separate allocation, the type is recovered by a downcast that can fail, and none of it can be cloned, compared, printed or serialised. In each case the set of types is closed and known to the compiler: an `enum` holds them without a box.

**M7. Beans are taken by value to be looked at.** `Subtypes::which_inquiry(general: InquiryInputs) -> Option<String>` consumes a bean to read one field; the caller must clone to keep it. The emitter's rule gives `&T` in a trait and `T` in a struct's own method ([RUST_OWNERSHIP.md §3](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/RUST_OWNERSHIP.md), which notes the limitation itself).

**M8. The history and the recorded values grow without bound.** `BeanHistory.history` and `IdentifierRegistry.recorded_values` keep every bean and every identifier ever issued. Java does the same; in a long-running Rust service it should be a choice, not a default.

---

## 5. Faults of behaviour

These four change what the program does, and should be handled before the matters of style.

**C1. A bean accepts another template's name.** `is_a` is a public `String`: `serde_json::from_str::<PleadFilteringInputs>` succeeds on a text whose `isA` names another template, and the field can be assigned anything (checked by running it). A type that serialises as the constant and refuses any other text on reading fixes this and M4 together.

**C2. An absent text and an empty text are the same to a processor.** A bean's `process` passes `self.filename.as_deref().unwrap_or_default()` ([Rust.java:2782](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java)): `None` arrives as `""`. Integers are passed as `Option<i32>`, so only texts lose the distinction. In Java the processor receives `null`. The ownership note says a trait's text parameter is `Option<&str>`; the generated `Processor` traits have `&str`.

**C3. A composite whose element lacks a shared variable stops the program.** `map.get("transforming").unwrap().contains_key(&bean.transforming.unwrap())` panics when `transforming` is `None` (checked by running it). It should be an error the caller can handle.

**C4. Flows and subtypes refuse by `panic!`.** `RepriceFlow::record` and `Subtypes::from_general_inquiry` call `panic!` for a request that addresses the wrong document or fixes no subtype. These are refusals of input, expected in normal running; in a server a panic ends the task or the process. The emitter already makes the recording methods return `Result` (`isFallible`, [Rust.java:157](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java)), but recognises them by name: `process`, one `…Inputs` argument, an `…Outputs` result.

Two smaller ones:

- **`BeanHistory` answers identifiers it does not issue.** Its `BeanLocalEnactor2` implementation returns `0` and `"xyz"`; this is inheritance emulated, and a caller that reaches it gets wrong identifiers silently.
- **`BeanCompleter2::get_map` is `unimplemented!`.** A public method that always panics should not be emitted.

---

## 6. Where the PAST should be reviewed

Each entry names the builder, what it says today, and what Rust needs it to say.

**P1. Composite lists: [CompilerBeanGenerator](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanGenerator.java) `generateCompositeListExtender`.** The parameter is `Object o`, cast to the bean type in the body. PAST should give the parameter its type, and say that the method takes ownership (M1).

**P2. Loops by index: [CompilerBeanHistory](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanHistory.java), [CompilerBeanMerger](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanMerger.java), [CompilerIdentifierRegistry](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerIdentifierRegistry.java).** A `FOR_LOOP` with a counter becomes `let mut i = 0; while i < v.len() { … v[i as usize].clone() … i = i + 1; }`. PAST has an `Iterator` node; these loops should use it. The merger walks two lists together, which the node cannot say: see the proposed `ZIP` in §8.

**P3. The identifier registry.** Its fields should be declared as always present (M5), its counters as plain integers (E6), and its `containsKey` / `put` / `get` sequences as one "get or insert" (E3). `new_identifier` and `new_s_identifier` have the same body twice; the second should call the first.

**P4. Shared variables: [CompilerBeanLocalEnactor2](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanLocalEnactor2.java).** The map of maps keyed by variable name (E4) and the unwrap of an absent variable (C3) are both in the PAST it builds.

**P5. The completer: [CompilerBeanCompleter2](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanCompleter2.java).** It has two constructors (Rust gets `new` and a method `make_bean_completer2`, whose comment speaks of Python), a method generic in a type that appears nowhere in its parameters (emitted as `unimplemented!`), and the `Getter` that returns `Object`. The question for Luc is in §10: whether Rust needs this class at all.

**P6. The invoker: [CompilerTemplateInvoker](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerTemplateInvoker.java).** It passes an empty bean of outputs to be filled, and a closure over the completer; the result is `Ok(self.generic_post_and_return(&PleadFilteringOutputs::new(), &bean, &|m, o| …)?)`. In Rust the result type alone says what to build.

**P7. The merger: [CompilerBeanMerger](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerBeanMerger.java).** `BeanMerger` is emitted as a bean: it derives `Serialize`, has `to_json`, and one field `bean_plead_transforming_composite_bean` that nothing reads. It is a set of functions with no state.

**P8. Flows and subtypes: [CompilerFlow](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerFlow.java), [CompilerSubtype](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/CompilerSubtype.java).** Besides C4 and M7: `if true { … }` blocks, `JsonText::same(&general.atype, &"Reprice")`, `&vec![]`, and an empty struct with `new()`, `to_json()` and serde derives whose only purpose is to hold static methods.

**P9. Counters captured by closures: `distinct_*` in the composite beans.** `let mut count = vec![v]; … count[0] -= 1;` is Java's one-element array for a variable captured by a lambda. Rust closures can change a captured variable directly.

---

## 7. What the emitter can fix alone

No change to PAST or to the builders is needed for these.

| # | Change | Removes |
|---|---|---|
| R1 | Write the `#![allow]` line once; narrow it to what generated code cannot avoid | 116 warnings, and stops hiding 46 |
| R2 | No `.clone()` on a `Copy` type (`i32`, `bool`, `f64` and their `Option`) | 50 warnings |
| R3 | No clone at the last use of a local variable | M2 |
| R4 | `&v[i]` for an element that is only read | M3 |
| R5 | A field assigned by every constructor with a value that is not null is `T`, not `Option<T>` | M5, most `.unwrap()` |
| R6 | `impl Default` beside every `new()` with no parameter; derive `PartialEq` on beans | 23 warnings; beans can be compared in tests |
| R7 | `let` without `mut` unless assigned; `i += 1`; `!x` for `x == false`; no `as usize` on a `usize`; `Ok(x?)` as `x` | about 35 warnings |
| R8 | Compact `to_json`, and `to_json_pretty` | E2 |
| R9 | Doc comments in Rust's form: no `@param`, no `&lt;$T&gt;`, no `TODO doc.` | |
| R10 | `id` for the field of `ID`, not `i_d`; getters without `get_` | |
| R11 | No method emitted as `unimplemented!` | |
| R12 | `Option<&str>` for a text passed to a processor | C2 |

R12 changes the signature of the generated `Processor` traits, so it breaks code written against them.

On layout: the crate mirrors the Java packages (`crate::org::openprovenance::prov::template::library::plead::client::integrator::plead_filtering_inputs::PleadFilteringInputs`), one type per file, and `plead` has 197 `use crate::…` lines. A Rust crate would be `plead_catalogue::beans::PleadFilteringInputs`, with re-exports. This is a larger change, also breaking, and is left as a question (§10).

---

## 8. Proposed annotations and additions to PAST

The emitter has eight Rust annotations today: `MutableReceiver`, `MutableFirstParam`, `StatefulProcessor`, `NotInRust`, `RustFieldType`, `RustReturnType`, `OverloadedMethodRust`, `HeterogeneousArray`. Three of its decisions are made by name instead: `add_` for ownership, `process` / `Inputs` / `Outputs` for fallibility, `__elements` for indexing. The proposals replace guesses by statements.

| Proposal | On | Says | Replaces |
|---|---|---|---|
| `rust:@Owned`, `rust:@Borrowed`, `rust:@BorrowedMut` | a parameter | How the argument is passed. The default stays as today. | The `add_` rule; the trait-or-struct rule; `MutableFirstParam` becomes `@BorrowedMut` on the first parameter |
| `rust:@Required` | a field | Never absent: `T`, not `Option<T>` | The cases R5 cannot infer |
| `rust:@Constant` | a field | A constant of the type: no storage, written on serialising, checked on reading | `is_a`, `consists_of` as `String` (M4, C1) |
| `rust:@Fallible(error)` | a method | Returns `Result`; a `throw` in its body is `return Err(…)` | The rule by name in `isFallible`; `panic!` in flows (C4) |
| `rust:@OneOf(types…)` | a field, parameter or return of type `Object` | A generated `enum` of the named types | `Box<dyn Any>` (M6) |
| `rust:@Functions` | a class | No state: functions in a module, no struct | Empty structs with serde derives (P7, P8) |

Two additions to PAST itself, useful to every target language:

- **`ZIP` on the `Iterator` node**: one loop over two lists of the same length. Rust gets `for (a, b) in xs.iter_mut().zip(ys)`; Java, Python and JavaScript get the loop by index they have today.
- **A "get or insert" call on maps**: Rust gets `entry(k).or_insert_with(…)`, Java `computeIfAbsent`, Python `setdefault`.

`RustFieldType` and `RustReturnType` already let a builder name a Rust type by hand. `@OneOf` is preferred to them here because the emitter then generates the `enum` and its conversions, where the two existing annotations only name a type that must exist elsewhere.

---

## 9. A suggested order

1. **The faults C1–C4.** C2 and C4 change signatures; better done before more code is written against the generated traits.
2. **The emitter-only changes R1–R11.** They are mechanical, each is checked by `cargo clippy` on the generated crates, and they make what remains visible: with the blanket `#![allow]` gone, a new warning is a signal.
3. **Ownership: `@Owned` / `@Borrowed`, last-use, `Iterator` and `ZIP`.** This is where the allocations go (M1–M3, P1, P2).
4. **`@Required`, `@Constant`, `@OneOf`, `@Functions`.**
5. **Layout of the crate**, if wanted.

A check worth adding with step 2: the Maven build runs `cargo clippy -- -D warnings` on a generated catalogue, so that the emitter cannot regress.

---

## 10. Questions for Luc

**Q1. Does Rust need `BeanCompleter2`, `BeanCompleter2Composite`, `Getter` and `TemplateInvoker`?**
They fill a bean from a map or a row. A Rust store answers beans through serde and does not use them. Recommended: not emitted for Rust (a class-level `NotInRust`), which removes about a fifth of the `plead` crate and most of the `Box<dyn Any>`.

**Q2. May the generated signatures change?**
C2 (`Option<&str>`), C4 (`Result` from flows) and M7 (`&T` where a bean is only read) each break code written against the current output. Recommended: yes, now, while the Rust output has few users.

**Q3. Should the crate keep the Java package layout?**
Recommended: flatten it, in a later step, keeping the old paths as re-exports for one release.

**Q4. Are the in-memory classes (`BeanLocalEnactor3`, `BeanHistory`, `IdentifierRegistry`) meant for production use in Rust, or for tests?**
If for tests only, M8 and E3–E6 can wait and the work reduces to the faults and the emitter-only changes.

---

## 11. Not examined

- **The JavaScript and Python emitters.** The PAST changes of §8 would reach them; their output was not read.
- **The hand-written runtime** copied into generated crates (`json_text.rs`, 804 lines, and `main.rs`, `web_template_invoker.rs`): not reviewed.
- **Compile time** of the generated crates, and the size of the binaries.
- **Catalogues other than the three named**: `ptm` and `pg` were generated but not read.
- **Whether each proposed annotation can be implemented in the emitter as it stands.** `Rust.java` is one class of 4,914 lines with some 210 tests on types and names; the proposals were not prototyped.
- **`cargo clippy` at the `pedantic` level.**

---

## 12. First round of changes (2026-12-23, branch `claude/rust-generation-idiom`)

Luc's rulings on §10: the classes of Q1 stay if a Rust client needs them; signatures may change, with great care where another serialisation would be affected; the layout is flattened later, as recommended; the in-memory classes are for tests. He asked for the low-hanging fruit, without changing how PAST is built beyond annotations for Rust alone.

**On Q1**: the store uses none of `BeanCompleter2`, `Getter`, `TemplateInvoker`. The Rust client that the compiler ships (`web_template_invoker.rs`, `main.rs`) uses `TemplateInvoker` and the completers. They are kept.

### What changed

Everything is in [Rust.java](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java), except one new annotation and the two lines that attach it.

| Item | Change |
|---|---|
| R1 | The `#![allow]` line is written once. `clippy::too_many_arguments` is added to it: a processor takes one argument for each variable. |
| R2 | No `.clone()` on a `Copy` value read through a reference (`Option<i32>`). |
| R3, M1, M2 | No clone of a value just made by a constructor or returned by a `process` method, nor of a variable the method owns at its last use. `add_elements` pushes its argument; `BeanHistory` boxes its bean without copying it. |
| R6 | `impl Default` beside each `new()` without parameters; beans derive `PartialEq`. |
| R7 (part) | `i += 1`; `!x` for `x == false`; a fallible call returned as it is, not `Ok(x?)`; `&x` not written when `x` is already a reference; `outer` for `outer: outer`. |
| R8 | `to_json()` is compact; `to_json_pretty()` is beside it. |
| R9 | Doc comments: `@param x: text` is a list item, the placeholder `@return` and `TODO doc.` are left out, HTML entities are the characters. |
| R11 | A struct's own method that could only be `unimplemented!` (`get_map`) is not emitted. |
| C2, R12 | A processor's text is `Option<&str>`: new annotation [`rust:@AbsentText`](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/annotations/AbsentText.java), attached to the processor's `process` in `CompilerProcessor` and to the bean's method that calls it in `CompilerBeanGenerator`. |

### Effect

| | Before | After |
|---|---:|---:|
| clippy warnings, `plead` | 246 | 21 |
| clippy warnings, `datatypes` | 155 | 16 |
| `.clone()` in `plead` | 103 | 40 |
| `BeanHistory`, one bean: allocations | 14 | 8 |
| `BeanHistory`, one bean: time | 369 ns | 229 ns |
| Enactor, composite of 100: allocations | 918 | 718 |
| Enactor, composite of 100: time | 35.4 µs | 30.6 µs |
| `BeanHistory`, composite of 100: allocations | 2,330 | 1,327 |
| `BeanHistory`, composite of 100: time | 61.5 µs | 41.7 µs |

The 21 warnings left in `plead` are `&bean` passed to a generic parameter (7), `as usize` (6), `&Vec<T>` parameters (4), an `else { if }` (2) and `vec![v]` for a captured counter (2).

### What it breaks for code written against the generated Rust

- **Processor traits**: each text parameter of `XProcessor::process` is `Option<&str>`, where it was `&str`. No generated code and no test implements these traits.
- **`to_json()`** returns one line. The JSON is the same; code that wants the indented text calls `to_json_pretty()`.
- **`BeanCompleter2::get_map`** is gone. It always panicked.

`PartialEq` and `Default` are additions. The JSON written and read is unchanged, and so is the SQL.

### The other emitters

No change was made to how PAST is built, apart from the two `.ANNOTATION(new AbsentText())` lines. The Java, Python and JavaScript emitters read a method's annotations by their own types and pass over any other; their output was not compared file by file before and after.

### Checks

- `mvn -o test` of `prov-template-compiler`: 328 tests, 0 failures (3 assertions on the derive line were updated for `PartialEq`); 3 tests of the new behaviour were then added to `RustEmitterTest` and pass. This compiles and runs the `t36` crates with cargo.
- `cargo check` and `cargo clippy` on the four crates of `prov-template-library` (`plead`, `datatypes`, `ptm`, `pg`), with the feature `store`: no error.
- `modules-rust`: `cargo test --workspace --locked` and the typed tests of `catalogue-tests` (4) pass against the regenerated crates.

### Not done, and why

- **C1, a bean accepts another template's name.** Refusing it in Rust alone would make Rust read differently from the other languages. It needs one decision for all of them.
- **C3 and C4, panics for refusals.** They need `Result` in signatures built by PAST, hence the proposed `rust:@Fallible`; not low-hanging.
- **R4, an element cloned to be read** (`let mut in1 = bean.elements[i].clone()`). It needs to know that every later use only reads. One clone of this kind remains in each enactor, and is most of what separates 718 allocations from 113.
- **R5, plain fields where never absent.** 57 places in the emitter assume "no initialiser means `Option`"; it is a piece of work of its own.
- **R10, `id` for `i_d`.** A template may have a variable named `id`; the rename needs a rule for the clash first.
- **`&[T]` for `&Vec<T>`**, `let` without `mut`, `as usize`: left.
- **Everything of §6 and §8 that changes how PAST is built** (`Iterator`, `ZIP`, "get or insert", `@Owned`, `@Required`, `@Constant`, `@OneOf`, `@Functions`), and the layout of the crate.

---

## 13. Second round of changes (2026-12-23, same branch)

Luc asked for the next round, with one condition: the other PAST targets are not affected. This round deals with C3 and C4, the refusals that were panics.

### What changed

All of it is in [Rust.java](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/emitter/Rust.java), except one new annotation and the line that attaches it. No PAST construction changed.

| Item | Change |
|---|---|
| C4 | A method that refuses returns `Result<T, Box<dyn std::error::Error + Send + Sync>>`, the error type the recording methods already had. `throw new X(message)` in it is `return Err(message.into())`; its returns are `Ok(...)`. |
| C4 | What the Rust runtime refuses (`JsonText::read`, `get_string`…: a text that is no JSON, a value of another kind) is passed on with `?` in such a method, where it was `.unwrap()`. |
| C3 | New annotation [`rust:@Fallible`](../../modules-template/prov-template-compiler/src/main/java/org/openprovenance/prov/template/compiler/past/annotations/Fallible.java), attached in `CompilerBeanLocalEnactor2` to the method that gives a composite's element its identifiers. An element that lacks a shared value is `Err("PleadTransformingInputs1 has no transforming")`; the composite's `process`, already a `Result`, passes it on. |
| R7 | `else { if c { } }` is written `else if c { }`. |

**Which methods refuse.** The emitter finds them; nothing is declared in the PAST beyond the one annotation. A method refuses when it gives a value (not `void`), belongs to no trait (not an interface's or an abstract class's method, not an `@Override`), and its body, outside closures, throws, or calls a function of the runtime that returns a `Result`, or calls a method that refuses. The last is followed to a fixed point over the classes of the catalogue. A call is resolved by the class of its receiver, the name and the number of arguments, and by the classes of the arguments when two methods share those.

**What still panics.** A `void` method that throws; a throw inside a closure; a method of a trait. A trait's declaration and all its implementations must agree on the return type, and the emitter does not yet decide that for a whole trait. Where a method that cannot refuse calls one that does, the call ends in `.unwrap_or_else(|e| panic!("{}", e))`: the message is the one the panic had. No such call is generated in the four catalogues of the library or in the `t36` tests.

### One difference from Java (C3)

In Java, an element without the shared value does not stop anything: `map.get(field).containsKey(null)` is false, a new identifier is issued and stored under the key `null`, and every later element without the value gets that same identifier. Rust refuses the composite instead. Before this round Rust panicked there, so no working Rust program changes; but the two languages now answer differently to such a composite. Whether Java should refuse too is a question for all languages, as C1 is.

### What it breaks for code written against the generated Rust

- **Subtypes**: `to_general()` and `from_general(general)` of a typed bean return a `Result`, and so do the dispatcher's `Subtypes::from_general_<template>`.
- **Flows**: `record…` returns a `Result`; so does any other step that calls the runtime (in the tests, `answer` of the composite flow).
- **`BeanLocalEnactor2::process_<element>_map`** returns a `Result`.

The JSON and the SQL are unchanged. The Rust test programs of the compiler (`src/test/resources/t36/rust-bean/*.rs`) were changed to read a refusal from the `Err` instead of catching a panic; the messages they check are the same.

### The other targets

Before the change, every generated file that is not Rust was copied from `prov-template-library/target` and `prov-template-compiler/target` (the output of the compiler's tests); after it, the 18,426 of them that are not JSON were compared, ignoring lines that hold a source line number or a time. No Java, Python, JavaScript, TypeScript or SQL file differs. Six `.provn` documents written by a test run differ by a random bundle identifier. Of the JSON files, 124 differ in the order of keys or elements only, as they do between two runs of the same code.

### Checks

- `mvn -o test` of `prov-template-compiler`: 333 tests, 0 failures. Two tests were added to `RustEmitterTest` (a method that refuses, `rust:@Fallible`); two assertions on signatures were updated (`T36SubtypeTest`, `T36FlowTest`).
- `cargo clippy` on `plead`, `datatypes`, `ptm`, `pg` with the feature `store`: no error; warnings 19, 15, 4, 3.
- `modules-rust`: `cargo test --workspace --locked` (with the conformance tests against the Java store) and the 4 typed tests of `catalogue-tests` pass against the regenerated crates.

### Still not done

- **C1**, one decision for all languages.
- **Refusals in traits and `void` methods**, as above.
- **R4** (an element cloned to be read), **R5** (plain fields where a value is never absent), **R10** (`id` for `i_d`).
- The warnings left: `&bean` to a generic parameter, `as usize` on a `usize`, `&Vec<T>` parameters, `vec![v]` for a captured counter.
