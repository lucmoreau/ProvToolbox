// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's AtomicInteger, the
// counters of the generated IdentifierRegistry. JavaScript runs one function at a time, so that it is only its value.

class AtomicInteger {
  constructor(value = 0) {
    this._value = value;
  }

  get() {
    return this._value;
  }

  set(value) {
    this._value = value;
  }

  getAndAdd(delta) {
    const old = this._value;
    this._value = old + delta;
    return old;
  }

  getAndIncrement() {
    return this.getAndAdd(1);
  }

  getAndDecrement() {
    return this.getAndAdd(-1);
  }

  incrementAndGet() {
    return this.getAndAdd(1) + 1;
  }

  toString() {
    return String(this._value);
  }

  toJSON() {
    return this._value;
  }
}

module.exports = { AtomicInteger };
