package core.capture;

/**
 * A live capture failed (adapter gone, driver error, …). It carries the number of packets written to the log before
 * the failure (those that passed the protocol filter); the log file is complete up to that point.
 */
public final class CaptureFailedException extends Exception {

    private final long packetsBeforeFailure;

    public CaptureFailedException(long packetsBeforeFailure, Throwable cause) {
        super("Capture failed after " + packetsBeforeFailure + " packets", cause);
        this.packetsBeforeFailure = packetsBeforeFailure;
    }

    public long packetsBeforeFailure() {
        return packetsBeforeFailure;
    }
}
