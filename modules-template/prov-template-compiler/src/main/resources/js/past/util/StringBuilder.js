// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's StringBuilder.

class StringBuilder {
  constructor(s) {
    this._strings = [];
    if (s !== undefined && s !== null) this.append(s);
  }

  /** As Java writes them: null for null and undefined; true and false; numbers as JavaScript writes them. */
  append(s) {
    this._strings.push(s === null || s === undefined ? "null" : String(s));
    return this;
  }

  toString() {
    return this._strings.join("");
  }

  length() {
    return this.toString().length;
  }

  clear() {
    this._strings = [];
  }
}

module.exports = { StringBuilder };
