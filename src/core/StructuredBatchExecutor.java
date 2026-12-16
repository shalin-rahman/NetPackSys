package core;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class StructuredBatchExecutor {
    private final ExecutorService executor;
    /** Submitted tasks not yet finished. A plain counter: a Phaser caps unarrived parties at 65535. */
    private final AtomicLong pending = new AtomicLong();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition allDone = lock.newCondition();
    private final AtomicLong failedTasks = new AtomicLong();

    public StructuredBatchExecutor(ExecutorService executor) {
        this.executor = executor;
    }

    /**
     * Runs {@code task} in the background. Nothing keeps its Future (a capture submits one task per packet), so a
     * task that throws is counted here instead of being lost; see {@link #failedTaskCount()}.
     */
    public void submitBatchTask(Runnable task) {
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    if (failedTasks.incrementAndGet() == 1) {
                        System.err.println(" A packet could not be decoded and was skipped; the report counts all skipped packets.");
                    }
                } finally {
                    taskFinished();
                }
            });
        } catch (RuntimeException rejected) {
            taskFinished();
            throw rejected;
        }
    }

    private void taskFinished() {
        if (pending.decrementAndGet() == 0) {
            lock.lock();
            try {
                allDone.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    /** Tasks that threw instead of finishing. */
    public long failedTaskCount() {
        return failedTasks.get();
    }

    public void shutdownAndAwait() {
        lock.lock();
        try {
            while (pending.get() > 0) {
                allDone.await();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(60, TimeUnit.SECONDS)) {
                System.err.println(" Batch executor did not terminate in time. Forcing shutdown.");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
