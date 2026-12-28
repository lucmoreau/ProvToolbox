// T31 (R16), T71: org.openprovenance.prov.utils.Pseudonyms (prov-model) for the JavaScript that the template compiler
// generates (its PAST layer), so that a client checks a pseudonymised variable as it does in Java. Patterns are anchored
// (^...$), so that RegExp.test matches the whole value, as Java's matches() does; the u flag reads code points.
const { IllegalArgumentException } = require('past/exception/IllegalArgumentException.js');

class Pseudonyms {
  static matches(value, pattern) {
    return value === null || value === undefined || new RegExp(pattern, 'u').test(value);
  }

  static check(value, pattern, template, variable, method) {
    if (!Pseudonyms.matches(value, pattern)) {
      throw new IllegalArgumentException('T31: template ' + template + ', variable ' + variable
        + ': value refused, not in the form of @pseudonym(' + method + ')');
    }
  }
}

module.exports = { Pseudonyms };
