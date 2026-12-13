package dev.superchunk.com.ishland.flowsched.scheduler;

/**
 * Signals from an {@link ItemStatus#upgradeToThis} implementation that
 * the item being advanced is gone (for the chunk system: the chunk was
 * unloaded while its advancement was queued or running). The scheduler
 * reacts by downgrading the holder to its first status, clearing the
 * item and completing every outstanding ticket exceptionally with this
 * cause, instead of recording a retryable failure.
 */
public class StatusAbortException extends RuntimeException {

    public StatusAbortException(String message) {
        super(message);
    }
}
