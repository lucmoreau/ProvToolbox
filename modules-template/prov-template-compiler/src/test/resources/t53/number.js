// T53: NumberMain.java in JavaScript: a record's number is read whatever its kind; the test defines load.
const { MeasuringIntegratorBuilder } = load('org/example/t53/measuring/client/integrator/MeasuringIntegratorBuilder.js');
const builder = new MeasuringIntegratorBuilder();
const records = [
  ['t53.Measuring', 'm1', 16, 3],
  ['t53.Measuring', 'm2', 16.5, 3.0],
  ['t53.Measuring', 'm3', '16', '3'],
  ['t53.Measuring', 'm4', 16, 3],
  ['t53.Measuring', 'm5', null, null],
];
for (const record of records) {
  const inputs = builder.toInputs(record);
  console.log(inputs.measuring
      + ' score ' + (inputs.score == null ? 'null' : (inputs.score === 16.0) + ' ' + (inputs.score === 16.5))
      + ' count ' + (inputs.count == null ? 'null' : (inputs.count === 3)));
}
