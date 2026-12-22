// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's IllegalStateException.

class IllegalStateException extends Error {
  constructor(message) {
    super(message);
    this.name = "IllegalStateException";
  }
}

module.exports = { IllegalStateException };
