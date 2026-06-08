package io.causal.core.clock;

/**
 * Represents the causal relationship between two events as determined
 * by comparing their vector clocks.
 *
 * <p>Given events A and B with vector clocks VC(A) and VC(B):
 * <ul>
 *   <li>{@link #HAPPENED_BEFORE}: VC(A) < VC(B) — A causally precedes B (A → B)</li>
 *   <li>{@link #HAPPENED_AFTER}: VC(A) > VC(B) — B causally precedes A (B → A)</li>
 *   <li>{@link #CONCURRENT}: neither VC(A) < VC(B) nor VC(B) < VC(A) — no causal link</li>
 *   <li>{@link #EQUAL}: VC(A) == VC(B) — identical clocks (same event or duplicate)</li>
 * </ul>
 */
public enum CausalRelation {

    /**
     * This event happened before the other (this → other).
     * Comparing clocks: all components of this ≤ other, and at least one is strictly less.
     */
    HAPPENED_BEFORE,

    /**
     * This event happened after the other (other → this).
     * Comparing clocks: all components of other ≤ this, and at least one is strictly less.
     */
    HAPPENED_AFTER,

    /**
     * The two events are causally concurrent.
     * Neither event's clock dominates the other — they happened independently.
     * This is NOT necessarily a violation; concurrent events are expected in distributed systems.
     */
    CONCURRENT,

    /**
     * The two vector clocks are identical.
     * May indicate the same event seen twice (duplicate delivery).
     */
    EQUAL;

    /**
     * Returns true if this relation indicates a strict causal order
     * (either before or after, but not concurrent or equal).
     */
    public boolean isCausallyOrdered() {
        return this == HAPPENED_BEFORE || this == HAPPENED_AFTER;
    }
}
