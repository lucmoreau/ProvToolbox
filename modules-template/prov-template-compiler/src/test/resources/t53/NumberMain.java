import org.example.t53.measuring.client.integrator.MeasuringInputs;
import org.example.t53.measuring.client.integrator.MeasuringIntegratorBuilder;

// T53: a record's number is read whatever its kind, as JSON gives it: 16 (an Integer) or 16.5 (a Double) for a double,
// a text from a CSV, a Long; t53/number.js does the same in JavaScript.
public class NumberMain {
    public static void main(String[] args) {
        MeasuringIntegratorBuilder builder = new MeasuringIntegratorBuilder();
        Object[][] records = {
                {"t53.Measuring", "m1", 16, 3},
                {"t53.Measuring", "m2", 16.5, 3.0},
                {"t53.Measuring", "m3", "16", "3"},
                {"t53.Measuring", "m4", 16L, 3L},
                {"t53.Measuring", "m5", null, null},
        };
        for (Object[] record : records) {
            MeasuringInputs inputs = builder.toInputs(record);
            System.out.println(inputs.measuring
                    + " score " + (inputs.score == null ? "null" : (inputs.score == 16.0) + " " + (inputs.score == 16.5))
                    + " count " + (inputs.count == null ? "null" : (inputs.count == 3)));
        }
    }
}
