// T53: the runtime of the JavaScript that the template compiler generates (its PAST layer): Java's NullPointerException.

class NullPointerException extends Error {
  constructor(message) {
    super(message);
    this.name = "NullPointerException";
  }
}

module.exports = { NullPointerException };
