package org.openprovenance.prov.service.core.dispatch;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVRecord;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class EnactCsvRecords<T> {
    static Logger logger = LogManager.getLogger(EnactCsvRecords.class);





    @SuppressWarnings("unchecked")
    public List<T> process(Collection<CSVRecord> records, Map<String, Function<Object[],T>> enactors, Map<String,  Function<List<Object[]>,T>> enactors_N) {
        return (List<T>) processInternal(records, enactors, enactors_N, null, null);
    }

    public List<Object> process(Collection<CSVRecord> records, Map<String, Function<Object[],T>> enactors, Map<String,  Function<List<Object[]>,T>> enactors_N, Map<String, Function<Object,String>> csvConverter4Outputs, Map<String, Function<Object, String>> csvConverter4OutputsComposite) {
        return processInternal(records, enactors, enactors_N, csvConverter4Outputs,csvConverter4OutputsComposite);
    }

    /**
     * Stores each record under its own template, the first column (T65). A composite is a header record, followed by the
     * records of its elements: as many as its header says, or, if it does not say, those that follow with one template.
     * @throws EnactorException before anything is stored, for an unknown template, or a composite without all its elements
     */
    private List<Object> processInternal(Collection<CSVRecord> records, Map<String, Function<Object[],T>> enactors, Map<String, Function<List<Object[]>,T>> enactors_N, Map<String, Function<Object,String>> csvConverter4Outputs,Map<String, Function<Object, String>> csvConverter4OutputsComposite) {
        List<Object[]> all = records.stream().map(EnactCsvRecords::arguments).collect(Collectors.toList());
        List<Supplier<Object[]>> submission = new LinkedList<>();
        for (int next = 0; next < all.size(); ) {
            Object[] args = all.get(next);
            String method = (String) args[0];
            Function<List<Object[]>,T> processor_N = enactors_N.get(method);
            Function<Object[],T> processor_1 = enactors.get(method);
            if (processor_N != null) {
                int end = endOfComposite(all, next, enactors_N.keySet());
                List<Object[]> composite = new LinkedList<>(all.subList(next, end));
                submission.add(() -> {
                    Object result = processor_N.apply(composite);
                    return csvConverter4OutputsComposite != null ? csvLines(csvConverter4OutputsComposite.get(method).apply(result)) : new Object[] { result };
                });
                next = end;
            } else if (processor_1 != null) {
                submission.add(() -> {
                    Object result = processor_1.apply(args);
                    return new Object[] { csvConverter4Outputs != null ? csvConverter4Outputs.get(method).apply(result) : result };
                });
                next++;
            } else {
                throw new EnactorException("no template " + method + " in this catalogue (the first column of a record)", method);
            }
        }
        List<Object> results = new LinkedList<>();
        for (Supplier<Object[]> one : submission) Collections.addAll(results, one.get());
        return results;
    }

    /** The position of the count of elements in the header of a composite: template, bean, count, type. */
    private static final int COUNT = 2;

    private static int endOfComposite(List<Object[]> all, int header, Set<String> composites) {
        Object[] args = all.get(header);
        int first = header + 1, end = first;
        Integer count = null;
        try {
            if (args.length > COUNT && args[COUNT] != null) count = Integer.valueOf((String) args[COUNT]);
        } catch (NumberFormatException e) {
            throw new EnactorException("the count of elements of a " + args[0] + " is not a number: " + args[COUNT], (String) args[0]);
        }
        while (end < all.size() && (count == null || end < first + count)
                && !composites.contains((String) all.get(end)[0]) && Objects.equals(all.get(end)[0], all.get(first)[0])) end++;
        if (count != null && end != first + count) {
            throw new EnactorException("a " + args[0] + " has " + (end - first) + " element(s), and its header says " + count, (String) args[0]);
        }
        return end;
    }

    /**
     * The records of a composite, each without its line break; one inside quotes belongs to a text. The libraries generated
     * before 2.6.1 separate the records by a backslash and an n (T26).
     */
    public static String[] csvLines(String csv) {
        List<String> lines = new LinkedList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == '\n' && !quoted) {
                lines.add(csv.substring(start, i));
                start = i + 1;
            }
        }
        if (lines.isEmpty()) return csv.split("\\\\n");
        lines.add(csv.substring(start));
        return lines.toArray(new String[0]);
    }

    /** The values of a record, as the parser gives them, which has taken the quotes off (T60); an empty one is a missing one. */
    private static Object[] arguments(CSVRecord record) {
        Object[] args = new Object[record.size()];
        for (int i = 0; i < args.length; i++) {
            String s = record.get(i);
            args[i] = (s == null || s.isEmpty()) ? null : s;
        }
        return args;
    }
}
