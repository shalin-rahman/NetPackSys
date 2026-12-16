package core;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class StructuredBatchExecutorTest {

    @Test
    void failingTasksAreCountedAndOthersStillRun() {
        StructuredBatchExecutor executor = new StructuredBatchExecutor(Executors.newVirtualThreadPerTaskExecutor());
        AtomicInteger done = new AtomicInteger();

        for (int i = 0; i < 10; i++) {
            int n = i;
            executor.submitBatchTask(() -> {
                if (n % 5 == 0) {
                    throw new ArrayIndexOutOfBoundsException("bad packet");
                }
                done.incrementAndGet();
            });
        }
        executor.shutdownAndAwait();

        assertEquals(8, done.get());
        assertEquals(2, executor.failedTaskCount());
    }

    @Test
    void moreThan65535OutstandingTasksAreAccepted() {
        StructuredBatchExecutor executor = new StructuredBatchExecutor(Executors.newVirtualThreadPerTaskExecutor());
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger done = new AtomicInteger();
        int tasks = 70_000;

        for (int i = 0; i < tasks; i++) {
            executor.submitBatchTask(() -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                done.incrementAndGet();
            });
        }
        release.countDown();
        executor.shutdownAndAwait();

        assertEquals(tasks, done.get());
        assertEquals(0, executor.failedTaskCount());
    }
}
