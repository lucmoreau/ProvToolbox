// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's Map and HashMap. It
// is a JavaScript Map, with the methods of Java that the generated code calls. As in Java, get gives null for an
// absent key, and size() is a method.

class JMap extends Map {
  constructor(entries) {
    super();
    if (entries !== undefined && entries !== null) {
      const pairs = entries instanceof Map ? entries.entries() : Object.entries(entries);
      for (const [k, v] of pairs) super.set(k, v);
    }
  }

  get(k) {
    return super.has(k) ? super.get(k) : null;
  }

  put(k, v) {
    const old = this.get(k);
    super.set(k, v);
    return old;
  }

  size() {
    return super.size;
  }

  containsKey(k) {
    return super.has(k);
  }

  isEmpty() {
    return super.size === 0;
  }

  keySet() {
    return Array.from(super.keys());
  }

  values() {
    return Array.from(super.values());
  }

  entrySet() {
    return Array.from(super.entries(), ([k, v]) => ({ getKey: () => k, getValue: () => v }));
  }

  getOrDefault(k, d) {
    return super.has(k) ? super.get(k) : d;
  }

  /** As JSON.stringify writes an object. */
  toJSON() {
    return Object.fromEntries(super.entries());
  }
}

module.exports = { Map: JMap, HashMap: JMap };
