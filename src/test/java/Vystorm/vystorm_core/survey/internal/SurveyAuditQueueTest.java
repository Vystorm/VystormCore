package Vystorm.vystorm_core.survey.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The audit sets of a world are shared by region threads on Folia (0.88.1): taken in arrival order, never twice. */
class SurveyAuditQueueTest {
    @Test
    void givenKeysInOrder_whenPolled_thenOldestFirstAndNullWhenEmpty() {
        Set<Long> set = Collections.synchronizedSet(new LinkedHashSet<>());
        set.add(7L);
        set.add(3L);
        set.add(9L);
        assertEquals(7L, SurveyRuntime.WorldState.poll(set));
        assertEquals(3L, SurveyRuntime.WorldState.poll(set));
        assertEquals(9L, SurveyRuntime.WorldState.poll(set));
        assertNull(SurveyRuntime.WorldState.poll(set));
    }

    @Test
    void givenThreadsAddingAndPolling_whenRunTogether_thenEveryKeyIsTakenOnce() throws Exception {
        Set<Long> set = Collections.synchronizedSet(new LinkedHashSet<>());
        Set<Long> taken = ConcurrentHashMap.newKeySet();
        int perThread = 5000, threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads * 2);
        CountDownLatch adders = new CountDownLatch(threads);
        java.util.concurrent.atomic.AtomicInteger twice = new java.util.concurrent.atomic.AtomicInteger();
        for (int t = 0; t < threads; t++) {
            long base = (long) t * perThread;
            pool.execute(() -> { for (long k = 0; k < perThread; k++) set.add(base + k); adders.countDown(); });
            pool.execute(() -> {
                while (adders.getCount() > 0 || !set.isEmpty()) {
                    Long k = SurveyRuntime.WorldState.poll(set);
                    if (k != null && !taken.add(k)) twice.incrementAndGet();
                }
            });
        }
        pool.shutdown();
        assertEquals(true, pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(0, twice.get());
        assertEquals(threads * perThread, taken.size());
    }
}
