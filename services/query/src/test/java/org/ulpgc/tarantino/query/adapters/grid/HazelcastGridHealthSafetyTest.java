package org.ulpgc.tarantino.query.adapters.grid;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.partition.PartitionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HazelcastGridHealthSafetyTest {

    private static final Duration SAFETY_CHECK_TIMEOUT = Duration.ofMillis(200);
    private static final Duration WELL_UNDER_HAZELCAST_RETRIES = Duration.ofSeconds(2);

    @Test
    void aSafeClusterIsSafe() {
        HazelcastGridHealth health = new HazelcastGridHealth(() -> memberWhoseSafetyCheck(() -> true), SAFETY_CHECK_TIMEOUT);

        assertTrue(health.clusterSafe());
    }

    @Test
    void aSafetyCheckThatFailsIsNotSafe() {
        HazelcastGridHealth health = new HazelcastGridHealth(() -> memberWhoseSafetyCheck(() -> {
            throw new IllegalStateException("Not Member!");
        }), SAFETY_CHECK_TIMEOUT);

        assertFalse(health.clusterSafe());
    }

    @Test
    void aSafetyCheckThatDoesNotAnswerIsNotSafeOnceTheTimeoutPasses() {
        CountDownLatch answer = new CountDownLatch(1);
        HazelcastGridHealth health = new HazelcastGridHealth(() -> memberWhoseSafetyCheck(() -> {
            answer.await();
            return true;
        }), SAFETY_CHECK_TIMEOUT);

        long started = System.nanoTime();
        boolean safe = health.clusterSafe();
        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        answer.countDown();
        health.close();

        assertFalse(safe);
        assertTrue(waited.compareTo(WELL_UNDER_HAZELCAST_RETRIES) < 0, "waited " + waited);
    }

    @Test
    void aSafetyCheckStillInFlightIsNotAskedAgainUntilItAnswers() {
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger checks = new AtomicInteger();
        HazelcastGridHealth health = new HazelcastGridHealth(() -> memberWhoseSafetyCheck(() -> {
            checks.incrementAndGet();
            answer.await();
            return true;
        }), SAFETY_CHECK_TIMEOUT);

        assertFalse(health.clusterSafe());
        assertFalse(health.clusterSafe());
        assertFalse(health.clusterSafe());
        int checksWhileUnanswered = checks.get();
        answer.countDown();

        assertEquals(1, checksWhileUnanswered);
        assertTrue(health.clusterSafe());
        health.close();
    }

    @Test
    void closingTheHealthInterruptsTheSafetyCheckInFlight() throws InterruptedException {
        CountDownLatch interrupted = new CountDownLatch(1);
        HazelcastGridHealth health = new HazelcastGridHealth(() -> memberWhoseSafetyCheck(() -> {
            try {
                new CountDownLatch(1).await();
                return true;
            } catch (InterruptedException expected) {
                interrupted.countDown();
                throw expected;
            }
        }), SAFETY_CHECK_TIMEOUT);

        assertFalse(health.clusterSafe());
        health.close();

        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
    }

    private static HazelcastInstance memberWhoseSafetyCheck(Callable<Boolean> safetyCheck) {
        PartitionService partitions = stub(PartitionService.class, "isClusterSafe", safetyCheck);
        return stub(HazelcastInstance.class, "getPartitionService", () -> partitions);
    }

    private static <T> T stub(Class<T> type, String methodName, Callable<?> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            if (method.getName().equals(methodName)) {
                return answer.call();
            }
            throw new UnsupportedOperationException(method.getName());
        }));
    }
}
