package core;

import org.junit.jupiter.api.Test;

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
}
