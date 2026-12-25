//! The store with the beans that the template compiler generates: a bean of inputs in, its bean of outputs out.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;

use datatypes_catalogue::org::openprovenance::prov::template::library::datatypes::client::integrator as dt;
use plead_catalogue::org::openprovenance::prov::template::library::plead::client::integrator as beans;
use plead_catalogue::org::openprovenance::prov::template::library::plead::integrator::input_output_processor::InputOutputProcessor;

use beans::plead_transforming_composite_inputs::PleadTransformingCompositeInputs;
use beans::plead_transforming_composite_outputs::PleadTransformingCompositeOutputs;
use beans::plead_transforming_inputs::PleadTransformingInputs;
use beans::plead_transforming_inputs_1::PleadTransformingInputs1;
use beans::plead_transforming_outputs::PleadTransformingOutputs;
use beans::plead_validating_inputs::PleadValidatingInputs;
use dt::dt_measuring_inputs::DtMeasuringInputs;

use provstore::descriptor::Catalogue;
use provstore::{Error, Recorded, Store, Submission};

fn transforming(n: i32) -> PleadTransformingInputs {
    let mut bean = PleadTransformingInputs::new();
    bean.filename = Some(format!("f{n}.csv"));
    bean.file = Some(1);
    bean.method = Some(2);
    bean.n_rows = Some(n);
    bean.time = Some("2024-03-01T10:20:30+01:00".into());
    bean
}

#[test]
fn the_embedded_descriptor_is_the_one_beside_the_sql() {
    let Some(generated) = common::library("plead") else { return };
    assert_eq!(plead_catalogue::catalogue::DESCRIPTOR, generated.descriptor);
    assert_eq!(plead_catalogue::catalogue::SQL, std::fs::read_to_string(generated.sql).unwrap());
    Catalogue::from_json(datatypes_catalogue::catalogue::DESCRIPTOR).unwrap();
}

#[tokio::test(flavor = "multi_thread")]
async fn a_bean_of_inputs_is_recorded_and_its_bean_of_outputs_answered() {
    // the catalogue and its SQL are those that the crate embeds: a program needs the crate and a database, nothing else
    let Some(cluster) = common::cluster() else { return };
    cluster.create("typed");
    let config = provstore::StoreConfig::new(&cluster.connection("typed")).unwrap();
    let catalogue = Catalogue::from_json(plead_catalogue::catalogue::DESCRIPTOR).unwrap();
    Store::install(&config, &catalogue, plead_catalogue::catalogue::SQL).await.unwrap();
    let store = Store::connect(config, catalogue).await.unwrap();
    let client = common::client("typed").await;

    let made: Recorded<PleadTransformingOutputs> = store.record(&transforming(12), &Submission::by("joe").key("order-17")).await.unwrap();
    assert_eq!(made.outputs.i_d, Some(made.id));
    assert!(made.outputs.transformed_file.unwrap() > 0 && made.outputs.transforming.unwrap() > 0);
    assert!(!made.replayed && made.hash.as_ref().unwrap().len() == 128);
    let row = client.query_one("SELECT filename, n_rows, transformed_file, to_char(time AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS') FROM plead_transforming WHERE id = $1", &[&made.id]).await.unwrap();
    assert_eq!((row.get::<_, String>(0).as_str(), row.get::<_, i32>(1), row.get::<_, i32>(2), row.get::<_, String>(3).as_str()), ("f12.csv", 12, made.outputs.transformed_file.unwrap(), "2024-03-01 09:20:30"));

    // the key again: the first answer, typed
    let again = store.record(&transforming(13), &Submission::by("joe").key("order-17")).await.unwrap();
    assert!(again.replayed);
    assert_eq!((again.outputs.i_d, again.outputs.transformed_file, again.outputs.transforming, again.hash), (made.outputs.i_d, made.outputs.transformed_file, made.outputs.transforming, made.hash));

    // a bean with a double
    let mut validating = PleadValidatingInputs::new();
    validating.testing_dataset = Some(5);
    validating.score_value = Some(0.1 + 0.2);
    let validated = store.record(&validating, &Submission::by("joe")).await.unwrap();
    let stored: f64 = client.query_one("SELECT score_value FROM plead_validating WHERE id = $1", &[&validated.id]).await.unwrap().get(0);
    assert_eq!(stored.to_bits(), (0.1f64 + 0.2).to_bits(), "a double is stored as it is, to the bit");

    // a composite: the elements' answers are in the order of the elements
    let mut composite = PleadTransformingCompositeInputs::new();
    for (k, token) in [-7, -9, -8, -7].into_iter().enumerate() {
        let mut element = PleadTransformingInputs1::new();
        element.filename = Some(format!("e{k}.csv"));
        element.file = Some(1);
        element.transformed_file = Some(token);
        element.transforming = Some(-1);
        element.n_rows = Some(k as i32);
        composite.elements.push(element);
    }
    let made: Recorded<PleadTransformingCompositeOutputs> = store.record(&composite, &Submission::by("joe")).await.unwrap();
    assert_eq!(made.outputs.elements.len(), 4);
    assert_eq!(made.outputs.consists_of, PleadTransformingCompositeOutputs::new().consists_of, "as the bean of outputs itself says");
    for (k, element) in made.outputs.elements.iter().enumerate() {
        let n_rows: i32 = client.query_one("SELECT n_rows FROM plead_transforming WHERE id = $1", &[&element.i_d.unwrap()]).await.unwrap().get(0);
        assert_eq!(n_rows as usize, k);
    }
    assert_eq!(made.outputs.elements[0].transformed_file, made.outputs.elements[3].transformed_file);
    assert_ne!(made.outputs.elements[0].transformed_file, made.outputs.elements[1].transformed_file);

    // a bean that says it is of another template
    let mut liar = transforming(1);
    liar.is_a = "org.openprovenance.prov.template.library.plead.PleadTraining".into();
    assert!(matches!(store.record(&liar, &Submission::by("joe")).await, Err(Error::Invalid(_))));
}

#[tokio::test(flavor = "multi_thread")]
async fn every_type_of_the_datatypes_catalogue() {
    let Some((config, catalogue)) = common::installed("typed_datatypes", common::library("datatypes")) else { return };
    let store = Store::connect(config, catalogue).await.unwrap();
    let client = common::client("typed_datatypes").await;
    let mut bean = DtMeasuringInputs::new();
    bean.sample = Some(3);
    bean.operator = Some(4);
    bean.note = Some("a note, with a comma".into());
    bean.quantity = Some(-12);
    bean.reading = Some(1.0e-7);
    bean.valid = Some(true);
    bean.taken_at = Some("2024-03-01T10:20:30.123456Z".into());
    let made = store.record(&bean, &Submission::by("joe")).await.unwrap();
    let row = client.query_one("SELECT note, quantity, reading, valid, taken_at = '2024-03-01T10:20:30.123456Z'::timestamptz, _start IS NULL FROM dt_measuring WHERE id = $1", &[&made.id]).await.unwrap();
    assert_eq!((row.get::<_, String>(0).as_str(), row.get::<_, i32>(1), row.get::<_, f64>(2), row.get::<_, bool>(3), row.get::<_, bool>(4), row.get::<_, bool>(5)), ("a note, with a comma", -12, 1.0e-7, true, true, true));
    // its hash is that of the line the Java store writes for it: the double as Java writes it, the time as an instant
    let line = format!(
        "org.openprovenance.prov.template.library.datatypes.DtMeasuring,{},3,4,{},\"a note, with a comma\",-12,1.0E-7,true,2024-03-01T10:20:30.123456Z,,",
        made.outputs.measurement.unwrap(),
        made.outputs.measuring.unwrap()
    );
    assert_eq!(made.hash.unwrap(), provstore::line::hash_simple(made.id, &line).hash);
}

/// The code written against a catalogue's own trait, `InputOutputProcessor`, records through a store.
#[test]
fn the_catalogue_s_own_trait_records_through_a_store() {
    let Some((config, catalogue)) = common::installed("processor", common::library("plead")) else { return };
    let store = provstore::blocking::Store::connect(config, catalogue).unwrap();
    let mut processor = plead_catalogue::catalogue::store::StoreProcessor(store.recorder("ann"));

    fn uses_the_trait(processor: &mut impl InputOutputProcessor, bean: &PleadTransformingInputs) -> Result<PleadTransformingOutputs, provstore_api::BoxError> {
        processor.process_plead_transforming_inputs(bean)
    }
    let first = uses_the_trait(&mut processor, &transforming(1)).unwrap();
    let second = uses_the_trait(&mut processor, &transforming(2)).unwrap();
    assert!(second.i_d.unwrap() > first.i_d.unwrap());

    let mut composite = PleadTransformingCompositeInputs::new();
    let mut element = PleadTransformingInputs1::new();
    element.filename = Some("e.csv".into());
    element.file = Some(1);
    element.transformed_file = Some(-1);
    element.transforming = Some(-1);
    composite.elements.push(element);
    assert_eq!(processor.process_plead_transforming_composite_inputs(&composite).unwrap().elements.len(), 1);

    // a failure of the store is the method's error, not a panic: here a required text is missing
    let mut missing = transforming(3);
    missing.filename = None;
    let error = uses_the_trait(&mut processor, &missing).unwrap_err();
    assert!(error.to_string().contains("The variable filename has no value, in a record of template plead_transforming"), "{error}");
    assert!(matches!(error.downcast_ref::<Error>(), Some(Error::Invalid(_))));
}

/// The interfaces that the configuration of a catalogue declares are traits, which its beans implement: the same code reads and changes
/// the beans of several templates. `None` removes a value, as null does in Java.
#[test]
fn beans_share_the_interfaces_of_their_catalogue() {
    use forms_catalogue::org::openprovenance::prov::template::forms::client::common::{fm_qualifying_bean::FmQualifyingBean, fm_relating_bean::FmRelatingBean, fm_typing_bean::FmTypingBean};
    use forms_catalogue::org::openprovenance::prov::template::forms::{acting::Acting, dated::Dated, two_ended::TwoEnded};

    fn turn(bean: &mut dyn TwoEnded) -> String {
        let (cause, effect) = (bean.get_cause(), bean.get_effect());
        bean.set_cause(effect);
        bean.set_effect(cause);
        bean.is_a()
    }
    let (mut relating, mut qualifying) = (FmRelatingBean::new(), FmQualifyingBean::new());
    relating.source = Some(1);
    relating.made = Some(2);
    qualifying.general = Some(3);
    assert_eq!(turn(&mut relating), "org.openprovenance.prov.template.forms.FmRelating");
    assert_eq!(turn(&mut qualifying), "org.openprovenance.prov.template.forms.FmQualifying");
    assert_eq!((relating.source, relating.made), (Some(2), Some(1)));
    assert_eq!((qualifying.general, qualifying.specific), (None, Some(3)));

    fn date(bean: &mut dyn Dated, date: Option<&str>) -> Option<String> {
        let before = bean.get_order_date();
        bean.set_order_date(date);
        before
    }
    let mut typing = FmTypingBean::new();
    assert_eq!(date(&mut typing, Some("2026-12-25T10:00:00Z")), None);
    assert_eq!(typing.order_date.as_deref(), Some("2026-12-25T10:00:00Z"));
    assert_eq!(date(&mut typing, None).as_deref(), Some("2026-12-25T10:00:00Z"));
    assert_eq!(typing.order_date, None);

    // a bean's own accessors need no trait: a setter takes a value
    typing.set_type("kind");
    assert_eq!(typing.get_type().as_deref(), Some("kind"));
    Acting::set_cause(&mut typing, Some(7));
    assert_eq!(typing.secret_agent, Some(7));
}
