//! Documents in Graphviz's notation, as Java's `ProvToDot` writes them, in its three layouts ([`Layout`]). The program `dot` makes
//! the drawing; it is not run here.
//!
//! A document can ask for colours and the like: the attributes `dot:fillcolor`, `dot:color`, `dot:style`, `dot:url`, `dot:size` and
//! `dot:tooltip` of its statements are followed.

use crate::error::ModelError;
use crate::model::{Attribute, AttributeKind, Bundle, Document, Item, Kind, QualifiedName, Statement, Value};
use crate::java::Hashtable;
use crate::namespace::unescape_local_name;
use crate::{number, OPENPROV_NS, PROVEXT_NS};
use std::fmt::Write;

const DOT_NS: &str = "http://openprovenance.org/provtoolbox/dot/ns#";
const SUMMARY_NS: &str = "http://openprovenance.org/provtoolbox/summary/ns#";
const TOOLBOX: &str = "http://openprovenance.org/provtoolbox/";
const LEGACY_PROVEXT_NS: &str = "http://openprovenance.org/prov/extension#";
/// The colour of what belongs to a relation of more than two ends
const QUALIFIED: &str = "chocolate4";
const LONGEST_TOOLTIP: usize = 2000;

/// How the relations of a document are drawn
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Layout {
    /// An edge for a relation of two ends; a point where the edges of a relation of more ends meet. The attributes of relations are
    /// not shown. This is what the template service draws.
    Plain,
    /// Java's `qualified.*` formats: nearly every relation has a point, a box of its own with its identifier and its attributes, and
    /// dashed lines to the statements that it refers to: the generation and the usage of a derivation, and those that attributes
    /// of the namespaces `openprov` and `provext` name. Influences, alternates, and delegations without activity stay edges.
    Qualified,
    /// Java's `qualified-inv.*` formats: the same, but that an invalidation has its point between the entity and the activity, and
    /// that dashed lines do not move the nodes.
    QualifiedInvalidation,
}

impl Layout {
    /// The length at which the values in the boxes are cut: that of the template service for the plain layout, and that of
    /// Java's `QualifiedFormats` for the others
    pub fn longest_value(self) -> usize {
        if self == Layout::Plain { 100 } else { 20 }
    }
}

/// The document as the template service draws it: the plain layout, with values cut at 100 characters
pub fn write(document: &Document) -> Result<String, ModelError> {
    write_as(document, Layout::Plain, Some(Layout::Plain.longest_value()))
}

/// The document in the notation of Graphviz, the values in its boxes cut at a number of characters, or whole. An error if a statement
/// asks for a size that is not a number, if the name of an attribute has an escape that is none or, in the qualified layouts, if an
/// attribute that refers to a statement has a value that is no name
pub fn write_as(document: &Document, layout: Layout, longest: Option<usize>) -> Result<String, ModelError> {
    let mut drawing = Drawing { layout, longest, out: "digraph \"title\" { rankdir=\"BT\"; \n".into(), boxes: 0, points: 0 };
    drawing.statements(document.items.iter().filter_map(|item| if let Item::Statement(statement) = item { Some(statement) } else { None }))?;
    for item in &document.items {
        if let Item::Bundle(Bundle { id, statements, .. }) = item {
            let (key, label, url) = (quoted(&format!("cluster{}", id.iri())), quoted(&label(id)), quoted(&id.iri()));
            write!(drawing.out, "subgraph {key} {{ \n  label={label};\n  URL={url};\n").expect("a string takes any text");
            drawing.statements(statements.iter())?;
            drawing.out.push_str("}\n");
        }
    }
    Ok(drawing.out + "}\n")
}

struct Drawing {
    layout: Layout,
    longest: Option<usize>,
    out: String,
    /// the boxes of attributes, and the points of relations without identifier, drawn so far: they are named by their number
    boxes: usize,
    points: usize,
}

/// What a node or an edge looks like, in the order in which it is written
#[derive(Default)]
struct Style {
    fill: Option<String>,
    stroke: Option<String>,
    words: Vec<String>,
    font: Option<&'static str>,
    /// an edge that does not move the nodes
    loose: bool,
    pen: Option<f64>,
    width: Option<f64>,
    url: Option<String>,
    tooltip: Option<String>,
}

type Properties = Vec<(&'static str, String)>;

impl Style {
    fn new(fill: Option<&str>, stroke: Option<&str>, word: Option<&str>) -> Self {
        Style { fill: fill.map(Into::into), stroke: stroke.map(Into::into), words: word.map(Into::into).into_iter().collect(), ..Style::default() }
    }

    fn word(&mut self, word: &str) {
        if !self.words.iter().any(|known| known == word) {
            self.words.push(word.into());
        }
    }

    /// Follows the `dot:…` attributes of a statement, the first of each
    fn follow(mut self, statement: &Statement) -> Result<Self, ModelError> {
        let hint = |name: &str| statement.attributes.of(AttributeKind::Other).iter().find(|a| a.element.is(DOT_NS, name)).map(|a| &a.value);
        if let Some(fill) = hint("fillcolor") {
            self.fill = Some(plain(fill));
            self.word("filled");
        }
        if let Some(stroke) = hint("color") {
            self.stroke = Some(plain(stroke));
        }
        if let Some(words) = hint("style") {
            self.words.clear();
            plain(words).split(',').filter(|word| !word.chars().all(is_blank_in_java)).for_each(|word| self.word(word.trim_matches(|c| c <= ' ')));
        }
        self.url = hint("url").map(plain).or(self.url);
        if let Some(size) = hint("size") {
            match (statement.kind.is_element(), size) {
                (true, size) => self.width = Some(java_double(&plain(size))? * 0.75),
                // (for a relation, Java does not take the text out of a value of type xsd:string)
                (false, Value::Text(size)) => self.pen = Some(java_double(size)?),
                (false, _) => return Err(ModelError::NotASize),
            }
        }
        self.tooltip = hint("tooltip").map(|text| cut(&plain(text), LONGEST_TOOLTIP, " ...")).or(self.tooltip);
        Ok(self)
    }

    fn properties(self, mut properties: Properties) -> Properties {
        properties.extend(self.fill.map(|v| ("fillcolor", v)));
        properties.extend(self.stroke.map(|v| ("color", v)));
        properties.extend((!self.words.is_empty()).then(|| ("style", self.words.join(","))));
        if let Some(colour) = self.font {
            properties.extend([("fontcolor", colour.to_string()), ("fontsize", "10".to_string())]);
        }
        properties.extend(self.pen.map(|v| ("penwidth", number::double(v))));
        properties.extend(self.width.map(|v| ("width", number::double(v))));
        properties.extend(self.url.map(|v| ("URL", in_html(&v))));
        properties.extend(self.tooltip.map(|v| ("tooltip", v)));
        properties.extend(self.loose.then(|| ("constraint", "false".to_string())));
        properties
    }
}

impl Drawing {
    fn statements<'a>(&mut self, statements: impl Iterator<Item = &'a Statement> + Clone) -> Result<(), ModelError> {
        for kind in [Kind::Activity, Kind::Entity, Kind::Agent] {
            statements.clone().filter(|s| s.kind == kind).try_for_each(|statement| self.element(statement))?;
        }
        statements.filter(|s| !s.kind.is_element()).try_for_each(|statement| self.relation(statement))
    }

    fn element(&mut self, element: &Statement) -> Result<(), ModelError> {
        let Some(id) = &element.id else { return Ok(()) };
        let (name, shape, style) = match element.kind {
            Kind::Activity => ("PROV_ACTIVITY", "polygon", Style::new(Some("#9FB1FC"), Some("#0000FF"), Some("filled"))),
            Kind::Entity => ("PROV_ENTITY", if is_dictionary(element) { "folder" } else { "ellipse" }, Style::new(Some("#FFFC87"), Some("#808080"), Some("filled"))),
            _ => ("PROV_AGENT", "house", Style::new(Some("#FDB266"), None, Some("filled"))),
        };
        // (the size of a summary: Java means to show it, and writes "null"; ticket T80)
        let size = if element.attributes.of(AttributeKind::Other).iter().any(|a| a.element.is(SUMMARY_NS, "size")) { " (null)" } else { "" };
        let mut properties = vec![("label", label(id) + size), ("shape", shape.to_string())];
        if shape == "polygon" {
            properties.push(("sides", "4".into()));
        }
        let key = id.iri();
        let style = Style { url: Some(key.clone()), ..style }.follow(element)?;
        write!(self.out, "\n{} [comment=\"{name} {}:{}\"]", quoted(&key), prefix(id), id.local).expect("a string takes any text");
        self.properties(style.properties(properties));
        self.attributes(element, &key)
    }

    /// The box of a statement's attributes, tied to its node; nothing if there are none to show. That of a relation has its identifier
    fn attributes(&mut self, statement: &Statement, key: &str) -> Result<(), ModelError> {
        let of = |kind| statement.attributes.of(kind);
        let relation = !statement.kind.is_element();
        let mut rows: Vec<(String, String)> = Vec::new();
        rows.extend(statement.id.as_ref().filter(|_| relation).map(|id| ("id".to_string(), id.local.to_string())));
        for (name, kind) in [("type", AttributeKind::Type), ("label", AttributeKind::Label), ("value", AttributeKind::Value), ("role", AttributeKind::Role), ("location", AttributeKind::Location)] {
            // (an entity has one value at most in Java; and the language of a label is not shown)
            let shown = if kind == AttributeKind::Value { &of(kind)[..of(kind).len().min(1)] } else { of(kind) };
            rows.extend(shown.iter().map(|a| (name.to_string(), if kind == AttributeKind::Label { plain(&a.value) } else { shown_value(&a.value) })));
        }
        for attribute in of(AttributeKind::Other).iter().filter(|a| is_shown(a)) {
            let iri = format!("{}{}", attribute.element.namespace, unescape_local_name(&attribute.element.local)?);
            rows.push((last_part(&iri).to_string(), shown_value(&attribute.value)));
        }
        if rows.is_empty() {
            return Ok(());
        }
        let mut table = String::from("<<TABLE cellpadding=\"0\" border=\"0\">\n");
        for (name, value) in rows {
            let (name, value) = (in_html(&name), in_html(&self.longest.map_or(value.clone(), |longest| cut(&value, longest, "..."))));
            write!(table, "\t<TR>\n\t    <TD align=\"left\">{name}:</TD>\n\t    <TD align=\"left\">{value}</TD>\n\t</TR>\n").expect("a string takes any text");
        }
        let place = format!("-attrs{}{}", if relation { key } else { "" }, self.boxes);
        let (colour, font) = if relation { (QUALIFIED, QUALIFIED) } else { ("gray", "black") };
        self.boxes += 1;
        write!(self.out, "\n{}", quoted(&place)).expect("a string takes any text");
        let style = Style { font: Some(font), ..Style::new(None, Some(colour), None) };
        self.properties(style.properties(vec![("label", table + "    </TABLE>>"), ("shape", "note".into())]));
        self.edge((&place, ""), (key, ""), None, vec![("arrowhead", "none".into())], Style::new(None, Some(colour), Some("dashed")));
        Ok(())
    }

    fn relation(&mut self, relation: &Statement) -> Result<(), ModelError> {
        let (name, short) = names(relation.kind);
        let tail = match relation.kind {
            Kind::WasStartedBy => Some("oinv"),
            Kind::WasEndedBy | Kind::WasInvalidatedBy => Some("odiamond"),
            _ => None,
        };
        let ends = &relation.arguments;
        let end = |i: usize| ends.get(i).and_then(Option::as_ref).map(QualifiedName::iri);
        let others: Option<Vec<String>> = match relation.kind {
            _ if self.layout != Layout::Plain && has_a_point(relation.kind) => Some(match relation.kind {
                Kind::WasGeneratedBy | Kind::WasInvalidatedBy | Kind::SpecializationOf => Vec::new(),
                Kind::WasDerivedFrom => [3, 4, 2].into_iter().filter_map(end).collect(),
                Kind::WasAssociatedWith | Kind::WasStartedBy | Kind::WasEndedBy => references(relation)?.into_iter().chain(end(2)).collect(),
                _ => references(relation)?,
            }),
            Kind::WasAssociatedWith | Kind::WasStartedBy | Kind::WasEndedBy | Kind::ActedOnBehalfOf => end(2).map(|other| vec![other]),
            Kind::HadMember | Kind::QualifiedHadMember => Some(ends.iter().skip(2).flatten().map(QualifiedName::iri).collect()).filter(|others: &Vec<_>| !others.is_empty()),
            _ => None,
        };
        let style = || Style::default().follow(relation);
        let labelled = || vec![("label", short.to_string()), ("labelfontsize", "8".to_string())];
        let with_tail = |mut properties: Properties, direction: &str| {
            if let Some(tail) = tail {
                properties.extend([("arrowtail", tail.to_string()), ("dir", direction.to_string())]);
            }
            properties
        };
        let Some(others) = others else {
            if let (Some(effect), Some(cause)) = (end(0), end(1)) {
                self.edge((&effect, ""), (&cause, ""), Some(name), with_tail(labelled(), "both"), style()?);
            }
            return Ok(());
        };
        // the ends meet at a point
        let point = relation.id.as_ref().map(QualifiedName::iri).unwrap_or_else(|| {
            self.points += 1;
            format!("bn{}", self.points - 1)
        });
        write!(self.out, "\n{}", quoted(&point)).expect("a string takes any text");
        self.properties(vec![("label", String::new()), ("shape", "point".into())]);
        let invalidation = relation.kind == Kind::WasInvalidatedBy;
        // (from the activity up to the entity, with the same arrows at the same ends: Graphviz takes the ranks from the edges)
        let reversed = invalidation && self.layout == Layout::QualifiedInvalidation;
        let port = if invalidation { ":s" } else { "" };
        if let Some(effect) = end(0) {
            if reversed {
                self.edge((&point, ""), (&effect, port), Some(name), vec![("arrowhead", "odiamond".into())], style()?);
            } else {
                self.edge((&effect, port), (&point, ""), Some(name), with_tail(vec![("arrowhead", "none".into())], "back"), style()?);
            }
        }
        if let Some(cause) = end(1) {
            if reversed {
                let mut properties = labelled();
                properties.extend([("arrowhead", "none".to_string()), ("arrowtail", "normal".to_string()), ("dir", "back".to_string())]);
                self.edge((&cause, port), (&point, ""), Some(name), properties, style()?);
            } else {
                self.edge((&point, ""), (&cause, port), Some(name), labelled(), style()?);
            }
        }
        for other in others {
            let mut style = style()?;
            style.word("dashed");
            style.stroke = Some(QUALIFIED.into());
            style.loose = self.layout == Layout::QualifiedInvalidation;
            self.edge((&point, ""), (&other, ""), Some(name), vec![("arrowhead", "none".into())], style);
        }
        if self.layout != Layout::Plain && relation.kind != Kind::HadMember && relation.kind != Kind::SpecializationOf {
            self.attributes(relation, &point)?;
        }
        Ok(())
    }

    /// An edge between two nodes, each with the side at which it is reached, if one is asked for
    fn edge(&mut self, from: (&str, &str), to: (&str, &str), name: Option<&str>, properties: Properties, style: Style) {
        write!(self.out, "\n{}{} -> {}{}", quoted(from.0), from.1, quoted(to.0), to.1).expect("a string takes any text");
        if let Some(name) = name {
            write!(self.out, " [comment=\"{name} _:_\"]").expect("a string takes any text");
        }
        self.properties(style.properties(properties));
    }

    fn properties(&mut self, properties: Properties) {
        // (a value that begins with < is written as it is: for Graphviz it is HTML. Java does so for any value, not only for the boxes)
        let written: Vec<String> = properties.iter().map(|(name, value)| if value.starts_with('<') { format!("{name}={value}") } else { format!("{name}={}", quoted(value)) }).collect();
        writeln!(self.out, " [{}]", written.join(",")).expect("a string takes any text");
    }
}

/// How Java names a kind of relation, and the label of its edges
fn names(kind: Kind) -> (&'static str, &'static str) {
    match kind {
        Kind::Used => ("PROV_USAGE", "use"),
        Kind::WasGeneratedBy => ("PROV_GENERATION", "gen"),
        Kind::WasInvalidatedBy => ("PROV_INVALIDATION", "inv"),
        Kind::WasStartedBy => ("PROV_START", "start"),
        Kind::WasEndedBy => ("PROV_END", "end"),
        Kind::WasInformedBy => ("PROV_COMMUNICATION", "inf"),
        Kind::WasDerivedFrom => ("PROV_DERIVATION", "der"),
        Kind::WasAssociatedWith => ("PROV_ASSOCIATION", "assoc"),
        Kind::WasAttributedTo => ("PROV_ATTRIBUTION", "att"),
        Kind::ActedOnBehalfOf => ("PROV_DELEGATION", "del"),
        Kind::WasInfluencedBy => ("PROV_INFLUENCE", "infl"),
        Kind::AlternateOf | Kind::QualifiedAlternateOf => ("PROV_ALTERNATE", "alt"),
        Kind::SpecializationOf | Kind::QualifiedSpecializationOf => ("PROV_SPECIALIZATION", "spe"),
        Kind::HadMember | Kind::QualifiedHadMember => ("PROV_MEMBERSHIP", "mem"),
        Kind::Entity | Kind::Activity | Kind::Agent => unreachable!("not a relation"),
    }
}

/// Whether the qualified layouts draw a point for every relation of a kind; for the others, as in the plain one, only if it has more than two ends
fn has_a_point(kind: Kind) -> bool {
    !matches!(kind, Kind::ActedOnBehalfOf | Kind::WasInfluencedBy | Kind::AlternateOf | Kind::QualifiedAlternateOf | Kind::HadMember)
}

/// The statements that a relation refers to by its attributes, in the order of Java's tables
fn references(relation: &Statement) -> Result<Vec<String>, ModelError> {
    let mut references = Vec::new();
    for namespace in [OPENPROV_NS, PROVEXT_NS, LEGACY_PROVEXT_NS] {
        let attributes = || relation.attributes.of(AttributeKind::Other).iter().filter(|a| *a.element.namespace == *namespace);
        let mut names = Hashtable::default();
        attributes().for_each(|a| names.insert(&a.element.local, ""));
        for (name, _) in names.iter() {
            for attribute in attributes().filter(|a| *a.element.local == **name) {
                let Value::Name(reference) = &attribute.value else { return Err(ModelError::NotAReference) };
                references.push(reference.iri());
            }
        }
    }
    Ok(references)
}

fn is_dictionary(entity: &Statement) -> bool {
    entity.attributes.of(AttributeKind::Type).iter().any(|a| matches!(&a.value, Value::Name(name) if matches!(&*name.local, "Dictionary" | "EmptyDictionary")))
}

/// Whether an attribute has a row in the box: not what ProvToolbox adds for its own use
fn is_shown(attribute: &Attribute) -> bool {
    let namespace = &*attribute.element.namespace;
    !namespace.starts_with(TOOLBOX) && ![PROVEXT_NS, LEGACY_PROVEXT_NS, OPENPROV_NS].contains(&namespace)
}

/// The text of a value; for a name, what `toString()` gives in Java
fn plain(value: &Value) -> String {
    match value {
        Value::Name(name) => format!("'{}:{{{{{}}}}}{}'", prefix(name), name.namespace, name.local),
        Value::Lang { value, .. } | Value::Text(value) => value.clone(),
    }
}

/// The text of a value in a box
fn shown_value(value: &Value) -> String {
    match value {
        Value::Name(name) => format!("{}:{}", prefix(name), name.local),
        Value::Lang { value, lang: Some(lang) } => format!("{value}@{lang}"),
        Value::Lang { value, lang: None } | Value::Text(value) => value.clone(),
    }
}

fn prefix(name: &QualifiedName) -> &str {
    name.prefix.as_deref().unwrap_or("null")
}

/// The local part of a name; if it has none, the last part of its namespace
fn label(name: &QualifiedName) -> String {
    if !name.local.is_empty() {
        return name.local.to_string();
    }
    let mut start = name.namespace.chars();
    start.next_back();
    name.namespace[start.as_str().len() - last_part(start.as_str()).len()..].to_string()
}

/// What follows the last `#` or `/`
fn last_part(text: &str) -> &str {
    text.rfind(['#', '/']).map_or(text, |at| &text[at + 1..])
}

fn quoted(text: &str) -> String {
    format!("\"{}\"", text.replace('"', "\\\""))
}

fn in_html(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;")
}

/// At most so many of Java's characters, which are UTF-16 units: a pair that is cut in two is written `?`
fn cut(text: &str, longest: usize, end: &str) -> String {
    let units: Vec<u16> = text.encode_utf16().collect();
    if units.len() <= longest {
        return text.to_string();
    }
    char::decode_utf16(units[..longest].iter().copied()).map(|c| c.unwrap_or('?')).collect::<String>() + end
}

/// `Character.isWhitespace`
fn is_blank_in_java(c: char) -> bool {
    matches!(c, '\u{1c}'..='\u{1f}') || c.is_whitespace() && !matches!(c, '\u{85}' | '\u{a0}' | '\u{2007}' | '\u{202f}')
}

/// `Double.parseDouble`, but for its hexadecimal notation, which is refused
fn java_double(text: &str) -> Result<f64, ModelError> {
    let text = text.trim_matches(|c| c <= ' ');
    let (sign, digits) = match text.strip_prefix(['-', '+']) {
        Some(digits) => (if text.starts_with('-') { -1.0 } else { 1.0 }, digits),
        None => (1.0, text),
    };
    match digits {
        "NaN" => return Ok(f64::NAN),
        "Infinity" => return Ok(sign * f64::INFINITY),
        _ => {}
    }
    let number = digits.strip_suffix(['d', 'D', 'f', 'F']).unwrap_or(digits);
    if !number.starts_with(|c: char| c.is_ascii_digit() || c == '.') {
        return Err(ModelError::NotASize);
    }
    number.parse::<f64>().map(|number| sign * number).map_err(|_| ModelError::NotASize)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_size_is_read_as_java_reads_it() {
        for (text, expected) in [("1", 1.0), (" 2.5\n", 2.5), ("1d", 1.0), ("-.5e1F", -5.0), ("+3.", 3.0), ("Infinity", f64::INFINITY)] {
            assert_eq!(java_double(text), Ok(expected), "{text}");
        }
        for text in ["", "one", "inf", "infinity", "nan", "1 2", "--1", "d", "."] {
            assert_eq!(java_double(text), Err(ModelError::NotASize), "{text}");
        }
    }

    #[test]
    fn a_local_name_loses_its_escapes() {
        for (local, expected) in [("a\\=b\\.", "a=b."), ("%3c%3E%5Cq%20", "<>\\q%20"), ("a\\qb\\", "a\\qb\\"), ("\\u0041b\\uu+0042", "AbB"), ("\\uD83D\\uDE00é", "😀é"), ("\\uD83Dx", "?x"), ("\\u1F600", "\u{1f60}0")] {
            assert_eq!(unescape_local_name(local).as_deref(), Ok(expected), "{local}");
        }
        for local in ["\\u12", "\\u12gh", "\\u"] {
            assert_eq!(unescape_local_name(local), Err(ModelError::NotAnEscape), "{local}");
        }
    }

    #[test]
    fn a_text_is_cut_by_the_characters_of_java() {
        assert_eq!(cut("abc", 3, "..."), "abc");
        assert_eq!(cut("abcd", 3, "..."), "abc...");
        assert_eq!(cut("ab😀", 3, "..."), "ab?...");
        assert_eq!((label(&QualifiedName::new("http://a.org/b/", "", None)), label(&QualifiedName::new("", "", None))), ("b/".into(), "".into()));
    }
}
