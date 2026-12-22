// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's IllegalArgumentException.

class IllegalArgumentException extends Error {
  constructor(message) {
    super(message);
    this.name = "IllegalArgumentException";
  }
}

module.exports = { IllegalArgumentException };
