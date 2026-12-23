// The measurements of RUST-CODE-GENERATION-REVIEW.md: time and allocations of the Rust generated for the plead catalogue.
// Copy to examples/bench.rs of a copy of modules-template/prov-template-library/target/rust/plead, then:
//   cargo run --release --example bench

use std::alloc::{GlobalAlloc, Layout, System};
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};
use std::time::Instant;
use plead_catalogue::org::openprovenance::prov::template::library::plead as p;
use p::client::common::plead_filtering_bean::PleadFilteringBean;
use p::client::integrator::plead_filtering_inputs::PleadFilteringInputs;
use p::client::integrator::plead_filtering_outputs::PleadFilteringOutputs;
use p::client::integrator::plead_transforming_inputs_1::PleadTransformingInputs1;
use p::client::integrator::plead_transforming_composite_inputs::PleadTransformingCompositeInputs;
use p::integrator::bean_history::BeanHistory;
use p::integrator::bean_local_enactor3::BeanLocalEnactor3;
use p::integrator::bean_completer2::BeanCompleter2;
use p::integrator::input_output_processor::InputOutputProcessor;
use p::integrator::bean_local_enactor2::BeanLocalEnactor2;
use p::client::integrator::plead_transforming_composite_outputs::PleadTransformingCompositeOutputs;

struct Counting;
static N: AtomicU64 = AtomicU64::new(0);
static B: AtomicU64 = AtomicU64::new(0);
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 { N.fetch_add(1, Relaxed); B.fetch_add(l.size() as u64, Relaxed); System.alloc(l) }
    unsafe fn dealloc(&self, p: *mut u8, l: Layout) { System.dealloc(p, l) }
    unsafe fn realloc(&self, p: *mut u8, l: Layout, n: usize) -> *mut u8 { N.fetch_add(1, Relaxed); B.fetch_add(n as u64, Relaxed); System.realloc(p, l, n) }
}
#[global_allocator]
static A: Counting = Counting;

fn measure<R>(name: &str, reps: u64, mut f: impl FnMut() -> R) {
    for _ in 0..reps / 10 + 1 { std::hint::black_box(f()); }
    let (n0, b0) = (N.load(Relaxed), B.load(Relaxed));
    let t = Instant::now();
    for _ in 0..reps { std::hint::black_box(f()); }
    let ns = t.elapsed().as_nanos() as f64 / reps as f64;
    println!("{:<58} {:>9.0} ns {:>8.1} allocs {:>9.0} bytes", name, ns, (N.load(Relaxed) - n0) as f64 / reps as f64, (B.load(Relaxed) - b0) as f64 / reps as f64);
}

fn inputs() -> PleadFilteringInputs {
    let mut b = PleadFilteringInputs::new();
    b.filename = Some("filtered.csv".to_string()); b.file = Some(1); b.method = Some(2); b.organization = Some(3); b.engineer = Some(4);
    b.n_rows = Some(1000); b.n_cols = Some(12); b.path = Some("/data/filtered.csv".to_string());
    b.time = Some("2026-12-23T10:00:00Z".to_string()); b.start = Some("2026-12-23T09:59:00Z".to_string()); b.end = Some("2026-12-23T10:00:00Z".to_string());
    b
}
fn element(i: i32) -> PleadTransformingInputs1 {
    let mut b = PleadTransformingInputs1::new();
    b.transformed_file = Some(-i); b.transforming = Some(-1);
    b.filename = Some("t.csv".to_string()); b.file = Some(1); b.method = Some(2); b.organization = Some(3); b.engineer = Some(4);
    b.n_rows = Some(1000); b.n_cols = Some(12); b.path = Some("/data/t.csv".to_string());
    b.time = Some("2026-12-23T10:00:00Z".to_string()); b.start = Some("2026-12-23T09:59:00Z".to_string()); b.end = Some("2026-12-23T10:00:00Z".to_string());
    b
}
fn main() {
    println!("size_of PleadFilteringInputs {} bytes, PleadFilteringBean {} bytes, PleadFilteringOutputs {} bytes",
        std::mem::size_of::<PleadFilteringInputs>(), std::mem::size_of::<PleadFilteringBean>(), std::mem::size_of::<PleadFilteringOutputs>());
    let b = inputs();
    measure("PleadFilteringInputs::new()", 1_000_000, || PleadFilteringInputs::new());
    measure("PleadFilteringOutputs::new()", 1_000_000, || PleadFilteringOutputs::new());
    measure("inputs.clone()", 1_000_000, || b.clone());
    measure("inputs.to_json() (pretty)", 300_000, || b.to_json().unwrap());
    measure("serde_json::to_string(&inputs)", 300_000, || serde_json::to_string(&b).unwrap());
    let json = serde_json::to_string(&b).unwrap();
    measure("serde_json::from_str::<Inputs>", 300_000, || serde_json::from_str::<PleadFilteringInputs>(&json).unwrap());
    let mut e3 = BeanLocalEnactor3::new(HashMap::new(), HashMap::new(), true);
    // note: recorded_values grows without bound, so few repetitions
    measure("BeanLocalEnactor3.process_plead_filtering_inputs", 200_000, || e3.process_plead_filtering_inputs(&b).unwrap());
    let mut h = BeanHistory::new(BeanLocalEnactor3::new(HashMap::new(), HashMap::new(), true), Vec::new());
    measure("BeanHistory<Enactor3>.process_plead_filtering_inputs", 200_000, || h.process_plead_filtering_inputs(&b).unwrap());
    let mut c = PleadTransformingCompositeInputs::new();
    for i in 0..100 { c.add_elements(element(i)); }
    let mut e3 = BeanLocalEnactor3::new(HashMap::new(), HashMap::new(), true);
    measure("Enactor3 composite of 100 elements", 5_000, || e3.process_plead_transforming_composite_inputs(&c).unwrap());
    let mut e3 = BeanLocalEnactor3::new(HashMap::new(), HashMap::new(), true);
    measure("same loop written by hand, no clone", 5_000, || {
        let mut out = PleadTransformingCompositeOutputs::new();
        let mut map: HashMap<String, HashMap<i32, i32>> = HashMap::new();
        map.insert("transformed_file".to_string(), HashMap::new());
        map.insert("transforming".to_string(), HashMap::new());
        out.elements.reserve(c.elements.len());
        for in1 in &c.elements { let o = e3.process_plead_transforming_inputs_1_map(in1, &mut map); out.elements.push(o); }
        out.i_d = Some(e3.new_identifier("template/plead_transforming_composite", "template/plead_transforming_composite"));
        out
    });
    let mut h = BeanHistory::new(BeanLocalEnactor3::new(HashMap::new(), HashMap::new(), true), Vec::new());
    measure("BeanHistory<Enactor3> composite of 100 elements", 5_000, || h.process_plead_transforming_composite_inputs(&c).unwrap());
    measure("BeanCompleter2 from a map of 3 values (outputs)", 300_000, || {
        let mut m: HashMap<String, Box<dyn std::any::Any>> = HashMap::new();
        m.insert("ID".to_string(), Box::new(7i32)); m.insert("filtered_file".to_string(), Box::new(8i32)); m.insert("filtering".to_string(), Box::new(9i32));
        BeanCompleter2::new(m).process_plead_filtering_outputs(PleadFilteringOutputs::new())
    });
    measure("serde_json::from_str::<Outputs> of the same 3 values", 300_000, || serde_json::from_str::<PleadFilteringOutputs>(r#"{"isA":"org.openprovenance.prov.template.library.plead.PleadFiltering","ID":7,"filtered_file":8,"filtering":9}"#).unwrap());
}
