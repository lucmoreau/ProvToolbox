// T36, T71: org.openprovenance.prov.utils.JsonText (prov-model) for the JavaScript that the template compiler generates
// (its PAST layer): it writes and reads the JSON text of an @inJson carrier as Java does. Every port gives the same text
// for the same values: the vectors of the compiler's tests (t36/json-text-vectors.json) are run against each.
//
// An object is the runtime's Map, which keeps the order of its keys, and a list the runtime's List. JavaScript has one
// number type, written as the language writes it, which is the rule of RFC 8785. Decimals and dates are text (T49 H1).
//
// Experimental, as the in-JSON values, subtypes and flows that use it (T36, T41): it may change without notice.
const { IllegalArgumentException } = require('past/exception/IllegalArgumentException.js');
const { List } = require('past/util/List.js');
const { Map: ObjectMap } = require('past/util/Map.js');

const ESCAPES = { '"': '\\"', '\\': '\\\\', '\b': '\\b', '\f': '\\f', '\n': '\\n', '\r': '\\r', '\t': '\\t' };

function absent(v) {
  return v === null || v === undefined;
}

function isPlainObject(v) {
  return typeof v === 'object' && v !== null && [Object.prototype, null].includes(Object.getPrototypeOf(v));
}

function writeString(s) {
  return '"' + s.replace(/["\\\u0000-\u001f]/g, c => ESCAPES[c] || '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0')) + '"';
}

function writeEntries(entries) {
  return '{' + Array.from(entries, ([k, v]) => writeString(k) + ':' + writeValue(v)).join(',') + '}';
}

function writeValue(v) {
  if (absent(v)) return 'null';
  if (typeof v === 'string') return writeString(v);
  if (typeof v === 'boolean') return String(v);
  if (typeof v === 'number') {
    if (!Number.isFinite(v)) throw new IllegalArgumentException('T36: not a JSON number: ' + v);
    return String(v);
  }
  if (Array.isArray(v)) return '[' + Array.from(v, writeValue).join(',') + ']';
  if (v instanceof Map) return writeEntries(v.entries());
  if (isPlainObject(v)) return writeEntries(Object.entries(v));
  throw new IllegalArgumentException('T36: not a JSON value');
}

/** The text of a number without its exponent (T42): the decimal point of "1.2345e+25" or "-5e-324" moved by the exponent. */
function plain(text) {
  const m = /^(-?)(\d+)(?:\.(\d+))?e([+-]?\d+)$/.exec(text);
  if (!m) return text;
  const [, sign, whole, fraction = '', exponent] = m;
  const digits = whole + fraction;
  const point = whole.length + Number(exponent);      // where the decimal point falls in the digits
  if (point >= digits.length) return sign + digits.padEnd(point, '0');
  if (point > 0) return sign + digits.substring(0, point) + '.' + digits.substring(point);
  return sign + '0.' + '0'.repeat(-point) + digits;
}

class Parser {
  constructor(s) {
    this.s = s;
    this.i = 0;
  }

  error(why) {
    return new IllegalArgumentException('T36: JSON text, offset ' + this.i + ': ' + why);
  }

  /** What a sticky pattern matches here, which is then read; null when it does not match. */
  token(pattern) {
    pattern.lastIndex = this.i;
    const m = pattern.exec(this.s);
    if (m === null) return null;
    this.i += m[0].length;
    return m[0];
  }

  ws() {
    this.token(/[ \t\n\r]*/y);
  }

  /** Reads a character if it is the next one. */
  next(c) {
    if (this.s[this.i] !== c) return false;
    this.i++;
    return true;
  }

  value() {
    const c = this.s[this.i];
    if (c === undefined) throw this.error('unexpected end');
    if (c === '{') return this.object();
    if (c === '[') return this.array();
    if (c === '"') return this.string();
    if (c === '-' || (c >= '0' && c <= '9')) return this.number();
    switch (this.token(/true|false|null/y)) {
      case 'true': return true;
      case 'false': return false;
      case 'null': return null;
      default: throw this.error('unexpected character');
    }
  }

  object() {
    const m = new ObjectMap();
    this.i++;
    this.ws();
    if (this.next('}')) return m;
    while (true) {
      this.ws();
      if (this.s[this.i] !== '"') throw this.error('expected a key');
      const k = this.string();
      this.ws();
      if (!this.next(':')) throw this.error("expected ':'");
      this.ws();
      m.put(k, this.value());
      this.ws();
      if (this.next('}')) return m;
      if (!this.next(',')) throw this.error("expected ',' or '}'");
    }
  }

  array() {
    const l = new List();
    this.i++;
    this.ws();
    if (this.next(']')) return l;
    while (true) {
      this.ws();
      l.push(this.value());
      this.ws();
      if (this.next(']')) return l;
      if (!this.next(',')) throw this.error("expected ',' or ']'");
    }
  }

  string() {
    const text = this.token(/"(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"/y);
    if (text === null) throw this.error('a string that is not ended, or that has a bad escape or a control character');
    return JSON.parse(text);
  }

  number() {
    const text = this.token(/-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/y);
    if (text === null) throw this.error('bad number');
    return Number(text);
  }
}

function notA(key, what) {
  return new IllegalArgumentException('T36: the member ' + key + ' is not ' + what);
}

/** T49 (H6): a list of scalars, each element read as its scalar is, as the member key[i]. */
function elements(m, key, getter) {
  const list = JsonText.getList(m, key);
  if (list === null) return null;
  return List.from(Array.from(list, (e, i) => {
    const place = key + '[' + i + ']';
    const one = new ObjectMap();
    one.put(place, e);
    return getter(one, place);
  }));
}

class JsonText {
  static newObject() {
    return new ObjectMap();
  }

  static newList() {
    return new List();
  }

  static write(map) {
    if (absent(map)) throw new IllegalArgumentException('T36: JSON text of a null map');
    return writeValue(map);
  }

  static toText(value) {
    return writeValue(value);
  }

  /** The text of a number or a boolean as the carrier writes it, a string as itself, null as null (the conversion "as text" of a flow). */
  static text(value) {
    if (absent(value)) return null;
    if (typeof value === 'string') return value;
    if (typeof value === 'boolean') return String(value);
    if (typeof value === 'number') return plain(writeValue(value));
    throw new IllegalArgumentException('T36: a value of that kind has no text');
  }

  static read(text) {
    if (absent(text) || text.trim().length === 0) return new ObjectMap();
    const v = JsonText.parse(text);
    if (!(v instanceof Map)) throw new IllegalArgumentException('T36: JSON text is not an object');
    return v;
  }

  static parse(text) {
    const p = new Parser(text);
    p.ws();
    const v = p.value();
    p.ws();
    if (p.i !== text.length) throw p.error('trailing characters');
    return v;
  }

  // ---- what the typed beans use ------------------------------------------------------------------------------------

  static merge(declared, others, where) {
    const m = new ObjectMap(declared);
    if (absent(others)) return m;
    for (const [k, v] of new ObjectMap(others)) {
      if (m.containsKey(k)) {
        throw new IllegalArgumentException('T36: ' + where + ': the key ' + k + ' is declared, it cannot also be among the other keys');
      }
      m.put(k, v);
    }
    return m;
  }

  static others(object, declared) {
    const m = new ObjectMap();
    for (const [k, v] of object) if (!declared.includes(k)) m.put(k, v);
    return m;
  }

  static getString(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (typeof v !== 'string') throw notA(key, 'a string');
    return v;
  }

  static getJson(m, key) {
    const v = m.get(key);
    return absent(v) ? null : writeValue(v);
  }

  static getBoolean(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (typeof v !== 'boolean') throw notA(key, 'true or false');
    return v;
  }

  static getLong(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (!Number.isSafeInteger(v)) throw notA(key, 'an integer');
    return v;
  }

  static getInteger(m, key) {
    const v = JsonText.getLong(m, key);
    if (v !== null && (v < -2147483648 || v > 2147483647)) throw notA(key, 'an integer that fits an int');
    return v;
  }

  static getDouble(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (typeof v !== 'number') throw notA(key, 'a number');
    return v;
  }

  static getFloat(m, key) {
    const v = JsonText.getDouble(m, key);
    return v === null ? null : Math.fround(v);
  }

  static getDecimal(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (typeof v !== 'string' && typeof v !== 'number') throw notA(key, 'a decimal');
    return JsonText.text(v);
  }

  static decimal(value) {
    return value;
  }

  static getDate(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (typeof v !== 'string') throw notA(key, 'a date');
    return v;
  }

  static date(value) {
    return value;
  }

  /** T49 (H2, H3): a record is an object member, a list of records a list member. */
  static getObject(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (!(v instanceof Map)) throw notA(key, 'an object');
    return v;
  }

  static getList(m, key) {
    const v = m.get(key);
    if (absent(v)) return null;
    if (!Array.isArray(v)) throw notA(key, 'a list');
    return v;
  }

  static element(v, where) {
    if (!(v instanceof Map)) throw new IllegalArgumentException('T49: ' + where + ': an element is not an object');
    return v;
  }

  static getStrings(m, key) {
    return elements(m, key, JsonText.getString);
  }

  static getLongs(m, key) {
    return elements(m, key, JsonText.getLong);
  }

  static getIntegers(m, key) {
    return elements(m, key, JsonText.getInteger);
  }

  static getBooleans(m, key) {
    return elements(m, key, JsonText.getBoolean);
  }

  static getDoubles(m, key) {
    return elements(m, key, JsonText.getDouble);
  }

  static getFloats(m, key) {
    return elements(m, key, JsonText.getFloat);
  }

  static getDecimals(m, key) {
    return elements(m, key, JsonText.getDecimal);
  }

  static getDates(m, key) {
    return elements(m, key, JsonText.getDate);
  }

  static decimals(values) {
    return values;
  }

  static dates(values) {
    return values;
  }

  static same(actual, constant) {
    return absent(actual) ? absent(constant) : actual === constant;
  }
}

module.exports = { JsonText };
