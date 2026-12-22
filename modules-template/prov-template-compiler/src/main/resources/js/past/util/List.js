// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's List, ArrayList and
// LinkedList. It is an Array, so that length, [], for ... of and JSON.stringify work, with the methods of Java that the
// generated code calls.

class List extends Array {
  /** A list of the elements of an iterable (an array, a set), or an empty list; never one of n empty slots. */
  static of(...elements) {
    const list = new List();
    list.push(...elements);
    return list;
  }

  static from(iterable) {
    const list = new List();
    if (iterable !== undefined && iterable !== null) {
      for (const e of iterable) list.push(e);
    }
    return list;
  }

  size() {
    return this.length;
  }

  get(i) {
    return this[i];
  }

  set(i, e) {
    const old = this[i];
    this[i] = e;
    return old;
  }

  add(e) {
    this.push(e);
    return true;
  }

  addAll(es) {
    for (const e of es) this.push(e);
    return true;
  }

  isEmpty() {
    return this.length === 0;
  }

  contains(e) {
    return this.includes(e);
  }

  clear() {
    this.length = 0;
  }

  toString() {
    return "[" + this.join(", ") + "]";
  }
}

module.exports = { List, ArrayList: List, LinkedList: List };
