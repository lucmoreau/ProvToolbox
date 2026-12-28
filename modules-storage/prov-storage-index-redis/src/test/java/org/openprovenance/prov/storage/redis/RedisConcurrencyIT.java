package org.openprovenance.prov.storage.redis;

import org.junit.Assume;
import org.junit.Test;
import org.openprovenance.prov.storage.api.DocumentResource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.*;

/**
 * T8: the threads of the requests and the deletion job use one index at the same time. They shared a connection, on which
 * one thread read the reply to another. Needs a Redis server, for this test only: {@code -Dtest.redis.port=...}.
 */
public class RedisConcurrencyIT {

    @Test
    public void oneIndexManyThreads() throws Exception {
        Integer port = Integer.getInteger("test.redis.port");
        Assume.assumeNotNull(port);
        RedisDocumentResourceIndex index = new RedisDocumentResourceIndex("localhost", port);
        ExecutorService threads = Executors.newFixedThreadPool(16);
        List<Future<?>> all = new ArrayList<>();
        for (int t = 0; t < 16; t++) {
            all.add(threads.submit(() -> {
                for (int i = 0; i < 200; i++) {
                    DocumentResource resource = index.newResource();
                    String id = resource.getVisibleId();
                    resource.setStorageId("s-" + id);
                    index.put(id, resource);
                    assertEquals("s-" + id, index.get(id).getStorageId());
                    index.remove(id);
                    assertNull(index.get(id));
                }
                return null;
            }));
        }
        try {
            for (Future<?> f : all) f.get();
        } finally {
            threads.shutdownNow();
            index.close();
        }
    }
}
