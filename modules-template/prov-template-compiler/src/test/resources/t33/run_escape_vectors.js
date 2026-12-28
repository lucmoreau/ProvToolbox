// T33, T71: runs escape-csv-vectors.json against the escape of the JavaScript CsvText (src/main/resources/client).
// usage: node run_escape_vectors.js <CsvText.js> <vectors file>
// Prints one line per failure and, last, 'escape vectors: <n> run, <m> failed'. Exit status 0 when none failed.
const fs = require('fs'), path = require('path');
const { CsvText } = require(path.resolve(process.argv[2]));
const vectors = JSON.parse(fs.readFileSync(process.argv[3], 'utf8')).vectors;
let failed = 0;
for (const v of vectors) {
  const got = CsvText.escape(v.input);
  if (got !== v.output) { failed++; console.log('FAIL ' + v.title + ': gave ' + JSON.stringify(got) + ', expected ' + JSON.stringify(v.output)); }
}
console.log('escape vectors: ' + vectors.length + ' run, ' + failed + ' failed');
process.exit(failed ? 1 : 0);
