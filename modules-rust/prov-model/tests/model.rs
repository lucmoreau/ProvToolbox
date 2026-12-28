//! The model and the factory, on their own

use prov_model::{Attribute, AttributeKind, Context, Datum, Factory, Item, Kind, ModelError, Namespace, QualifiedName, Statement, Value, PROV_NS};

const PF: Factory = Factory;

fn name(namespace: &str, local: &str, prefix: &str) -> QualifiedName {
    PF.new_qualified_name(namespace, local, Some(prefix))
}

fn prov(local: &str) -> QualifiedName {
    name(PROV_NS, local, "prov")
}

#[test]
fn a_name_is_its_namespace_and_its_local_part() {
    assert_eq!(name("http://a.org/", "x", "a"), name("http://a.org/", "x", "b"));
    assert_ne!(name("http://a.org/", "x", "a"), name("http://a.org/", "y", "a"));
    assert_eq!(name("http://a.org/", "x", "a").iri(), "http://a.org/x");
}

#[test]
fn names_are_read_with_the_declared_prefixes() {
    let mut ns = Namespace::new();
    assert_eq!(ns.parse("file:12"), Err(ModelError::UnknownPrefix));
    assert_eq!(ns.parse("12"), Err(ModelError::NoDefaultNamespace));
    ns.register(Some("file"), "http://a.org/live/file/");
    ns.register(None, "http://a.org/");
    assert_eq!(ns.parse("file:12").unwrap().iri(), "http://a.org/live/file/12");
    assert_eq!(ns.parse("file:12:34").unwrap().iri(), "http://a.org/live/file/12:34", "only the first colon counts");
    assert_eq!(ns.parse_unescaped("file:a:b").unwrap().iri(), "http://a.org/live/file/a\\:b");
    assert_eq!(ns.parse("12").unwrap().iri(), "http://a.org/12");
}

#[test]
fn a_prefix_that_is_taken_gives_a_new_one() {
    let mut ns = Namespace::new();
    ns.register(Some("a"), "http://a.org/");
    ns.register(Some("a"), "http://a.org/"); // again: nothing new
    ns.register(Some("a"), "http://b.org/");
    ns.register(Some("a"), "http://c.org/");
    ns.register(Some("a"), "http://b.org/");
    ns.register(None, "http://d.org/");
    ns.register(Some(""), "http://e.org/");
    let written = |namespace: &str| ns.write(&QualifiedName::new(namespace, "x", None)).unwrap();
    assert_eq!(["http://a.org/", "http://b.org/", "http://c.org/", "http://d.org/", "http://e.org/"].map(written), ["a:x", "pre_0:x", "pre_1:x", "x", "pre_2:x"]);
    assert_eq!(ns.write(&name("http://z.org/", "x", "a")), Err(ModelError::UndeclaredNamespace));
}

#[test]
fn the_namespaces_of_a_document_are_those_of_its_names() {
    let mut document = PF.new_document();
    let mut bundle = PF.new_named_bundle(name("urn:uuid:", "1", "uuid"), PF.new_namespace(), vec![]);
    let kind = PF.new_attribute(prov("type"), name("http://t.org/", "T", "a"), None);
    bundle.statements.push(PF.new_entity(Some(&name("http://a.org/", "e", "a")), vec![kind]).unwrap());
    document.add(bundle);
    document.update_namespaces();
    assert!(["uuid", "a", "prov", "xsd", "pre_0"].iter().all(|prefix| document.namespace.declares(prefix)));
    let Item::Bundle(bundle) = &document.items[0] else { panic!("a bundle") };
    assert_eq!(bundle.namespace.write(&name("http://t.org/", "T", "a")).unwrap(), "pre_0:T", "a bundle has the declarations of its document");
}

#[test]
fn a_value_has_the_type_of_its_datum() {
    let of = |datum: Datum| {
        let Attribute { value, datatype, .. } = PF.new_attribute(name("http://a.org/", "x", "a"), datum, None);
        (value, datatype.local.to_string())
    };
    let text = |s: &str| Value::Text(s.to_string());
    assert_eq!(of(Datum::Int(-3)), (text("-3"), "int".into()));
    assert_eq!(of(Datum::Long(1 << 40)), (text("1099511627776"), "long".into()));
    assert_eq!(of(Datum::Double(1e10)), (text("1.0E10"), "double".into()));
    assert_eq!(of(Datum::Float(0.1)), (text("0.1"), "float".into()));
    assert_eq!(of(Datum::Bool(true)), (text("true"), "boolean".into()));
    assert_eq!(of("a".into()), (Value::Lang { value: "a".into(), lang: None }, "string".into()));
    assert_eq!(of(prov("Plan").into()), (Value::Name(prov("Plan")), "QUALIFIED_NAME".into()));
    let time = PF.new_attribute(name("http://a.org/", "at", "a"), "2026-07-01", Some(name(prov_model::XSD_NS, "dateTime", "xsd")));
    assert_eq!(time.value, text("2026-07-01"), "a declared type changes the type, not the text");
}

#[test]
fn a_statement_keeps_drops_or_refuses_an_attribute_as_in_java() {
    let id = name("http://a.org/", "x", "a");
    let one = |local: &str| vec![PF.new_attribute(prov(local), "v", None)];
    let kept = |statement: Statement, kind| statement.attributes.of(kind).len();
    assert_eq!(kept(PF.new_entity(Some(&id), one("value")).unwrap(), AttributeKind::Value), 1);
    assert_eq!(kept(PF.new_entity(Some(&id), [one("value"), one("value")].concat()).unwrap(), AttributeKind::Value), 1, "an entity has one value");
    assert_eq!(kept(PF.new_entity(Some(&id), one("role")).unwrap(), AttributeKind::Role), 0);
    assert_eq!(kept(PF.new_was_associated_with(None, Some(&id), None, None, one("role")).unwrap(), AttributeKind::Role), 1);
    assert_eq!(PF.new_agent(Some(&id), one("value")), Err(ModelError::AttributeRefused(Kind::Agent, AttributeKind::Value)));
    assert_eq!(PF.new_was_attributed_to(None, Some(&id), Some(&id), one("location")), Err(ModelError::AttributeRefused(Kind::WasAttributedTo, AttributeKind::Location)));
}

#[test]
fn the_attributes_of_equal_statements_are_the_same_sets() {
    let id = name("http://a.org/", "x", "a");
    let attribute = |value: &str| PF.new_attribute(prov("type"), value, None);
    let entity = |values: &[&str]| PF.new_entity(Some(&id), values.iter().map(|v| attribute(v)).collect()).unwrap();
    assert_eq!(entity(&["a", "b", "a"]), entity(&["b", "a"]));
    assert_ne!(entity(&["a", "b"]), entity(&["a"]));
    assert_ne!(entity(&[]), PF.new_agent(Some(&id), vec![]).unwrap());
}

#[test]
fn variables_are_replaced_in_prefixes() {
    let cx = Context::new("https://prov.example.org/api").with_variable("ns", "http://a.org/");
    assert_eq!(cx.substitute("${PROV_API}/live/file/"), "https://prov.example.org/api/live/file/");
    assert_eq!(cx.substitute("${ns}${ns}#"), "http://a.org/http://a.org/#");
    assert_eq!(cx.substitute("${unknown}/${other:-default}/${"), "${unknown}/default/${");
}

#[test]
fn new_identifiers_are_random_uuids_unless_given() {
    let cx = Context::new("");
    let (a, b) = (cx.new_uuid(), cx.new_uuid());
    assert_ne!(a, b);
    assert_eq!((&*a.namespace, a.local.len(), a.local.as_bytes()[14]), ("urn:uuid:", 36, b'4'));
    assert_eq!(&*cx.with_identifiers(|| "1".to_string()).new_uuid().local, "1");
}

#[test]
fn a_message_never_holds_a_value() {
    assert_eq!(PF.new_iso_time("secret"), Err(ModelError::NotATime));
    assert!(!ModelError::NotATime.to_string().contains("secret"));
}
