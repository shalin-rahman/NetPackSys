package core;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class StructuredBatchExecutor {
    private final ExecutorService executor;
    private final Phaser phaser = new Phaser(1);
    private final AtomicLong failedTasks = new AtomicLong();

    public StructuredBatchExecutor(ExecutorService executor) {
        this.executor = executor;
    }

    /**
     * Runs {@code task} in the background. Nothing keeps its Future (a capture submits one task per packet), so a
     * task that throws is counted here instead of being lost; see {@link #failedTaskCount()}.
     */
    public void submitBatchTask(Runnable task) {
        phaser.register();
        executor.execute(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                if (failedTasks.incrementAndGet() == 1) {
                    System.err.println(" A packet could not be decoded and was skipped; the report counts all skipped packets.");
                }
            } finally {
                phaser.arriveAndDeregister();
            }
        });
    }

    /** Tasks that threw instead of finishing. */
    public long failedTaskCount() {
        return failedTasks.get();
    }

    public void shutdownAndAwait() {
        phaser.arriveAndAwaitAdvance();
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


