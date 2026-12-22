// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's UnsupportedOperationException.

class UnsupportedOperationException extends Error {
  constructor(message) {
    super(message);
    this.name = "UnsupportedOperationException";
  }
}

module.exports = { UnsupportedOperationException };
