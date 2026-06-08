package io.causal.core.clock;

/**
 * Thrown when a VectorClock cannot be serialized to or deserialized from JSON.
 */
public class VectorClockSerializationException extends RuntimeException {

    public VectorClockSerializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
