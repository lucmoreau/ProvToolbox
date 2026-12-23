package org.openprovenance.prov.service.core;

import org.apache.commons.codec.digest.DigestUtils;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;

/** Records hashed at the same moment by several request threads each get their own hash. */
public class RecordHashConcurrencyTest {

    static final int THREADS = 16, ROUNDS = 2000;

    static String line(int thread, int round) {
        return round + ",org.example.Template," + thread + ",a text of thread " + thread + " at round " + round + ",".repeat(thread + 1);
    }

    interface Hash { String of(String line); }

    /** How many of the hashes computed by THREADS threads at once are not their line's; a failure inside the digest counts. */
    static int wrong(Hash hash) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CyclicBarrier start = new CyclicBarrier(THREADS);
            List<Future<Integer>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                final int thread = t;
                Callable<Integer> work = () -> {
                    int wrong = 0;
                    start.await();
                    for (int round = 0; round < ROUNDS; round++) {
                        String line = line(thread, round), found;
                        try {
                            found = hash.of(line);
                        } catch (RuntimeException e) {
                            found = null;
                        }
                        // the expected hash from a digest that only this call uses
                        if (!DigestUtils.sha3_512Hex(line).equals(found)) wrong++;
                    }
                    return wrong;
                };
                results.add(pool.submit(work));
            }
            int wrong = 0;
            for (Future<Integer> r : results) wrong += r.get();
            return wrong;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void everyRecordHashedAtOnceGetsItsOwnHash() throws Exception {
        assertEquals("hashes that are not their record's", 0, wrong(TemplateQuery::sha3_512Hex));
    }

    @Test
    public void oneRecordAloneKeepsTheHashItHad() {
        String line = "7,org.example.Template,1,2,a text,\"with, a comma\",";
        assertEquals(new DigestUtils(DigestUtils.getSha3_512Digest()).digestAsHex(line), TemplateQuery.sha3_512Hex(line));
    }
}
