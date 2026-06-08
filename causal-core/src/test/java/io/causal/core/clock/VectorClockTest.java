package io.causal.core.clock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("VectorClock")
class VectorClockTest {

    @Nested
    @DisplayName("increment")
    class IncrementTests {

        @Test
        @DisplayName("increments own component from zero")
        void incrementFromZero() {
            VectorClock vc = new VectorClock();
            vc.increment("svc-a");
            assertEquals(1L, vc.getTimestamp("svc-a"));
        }

        @Test
        @DisplayName("increments own component multiple times")
        void incrementMultipleTimes() {
            VectorClock vc = new VectorClock();
            vc.increment("svc-a").increment("svc-a").increment("svc-a");
            assertEquals(3L, vc.getTimestamp("svc-a"));
        }

        @Test
        @DisplayName("other components remain zero after single service increment")
        void otherComponentsUnchanged() {
            VectorClock vc = new VectorClock();
            vc.increment("svc-a");
            assertEquals(0L, vc.getTimestamp("svc-b"));
        }
    }

    @Nested
    @DisplayName("merge")
    class MergeTests {

        @Test
        @DisplayName("merge takes max of each component")
        void mergeMax() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 3L, "svc-b", 1L));
            VectorClock b = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 4L));
            a.merge(b);
            assertEquals(3L, a.getTimestamp("svc-a"));
            assertEquals(4L, a.getTimestamp("svc-b"));
        }

        @Test
        @DisplayName("merge adds components not present in receiver")
        void mergeNewComponents() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 2L));
            VectorClock b = VectorClock.of(Map.of("svc-b", 5L));
            a.merge(b);
            assertEquals(2L, a.getTimestamp("svc-a"));
            assertEquals(5L, a.getTimestamp("svc-b"));
        }
    }

    @Nested
    @DisplayName("happenedBefore / relationTo")
    class RelationTests {

        @Test
        @DisplayName("A happened before B when all A components ≤ B and at least one strictly less")
        void happenedBefore() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 0L));
            VectorClock b = VectorClock.of(Map.of("svc-a", 2L, "svc-b", 1L));
            assertTrue(a.happenedBefore(b));
            assertEquals(CausalRelation.HAPPENED_BEFORE, a.relationTo(b));
        }

        @Test
        @DisplayName("A happened after B")
        void happenedAfter() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 3L, "svc-b", 2L));
            VectorClock b = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 1L));
            assertEquals(CausalRelation.HAPPENED_AFTER, a.relationTo(b));
        }

        @Test
        @DisplayName("concurrent clocks have no causal relationship")
        void concurrent() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 2L, "svc-b", 1L));
            VectorClock b = VectorClock.of(Map.of("svc-a", 1L, "svc-b", 3L));
            assertTrue(a.isConcurrentWith(b));
            assertEquals(CausalRelation.CONCURRENT, a.relationTo(b));
        }

        @Test
        @DisplayName("equal clocks are equal")
        void equal() {
            VectorClock a = VectorClock.of(Map.of("svc-a", 2L, "svc-b", 1L));
            VectorClock b = VectorClock.of(Map.of("svc-a", 2L, "svc-b", 1L));
            assertEquals(CausalRelation.EQUAL, a.relationTo(b));
        }

        @Test
        @DisplayName("empty clock happened before any non-empty clock")
        void emptyBeforeNonEmpty() {
            VectorClock empty = new VectorClock();
            VectorClock nonEmpty = VectorClock.of(Map.of("svc-a", 1L));
            assertEquals(CausalRelation.HAPPENED_BEFORE, empty.relationTo(nonEmpty));
        }
    }

    @Nested
    @DisplayName("JSON serialization")
    class SerializationTests {

        @Test
        @DisplayName("round-trips through JSON correctly")
        void roundTrip() {
            VectorClock original = VectorClock.of(Map.of("order-svc", 2L, "payment-svc", 1L));
            String json = original.toJson();
            VectorClock restored = VectorClock.fromJson(json);
            assertEquals(CausalRelation.EQUAL, original.relationTo(restored));
        }

        @Test
        @DisplayName("empty clock serializes to empty JSON object")
        void emptyClockJson() {
            VectorClock empty = new VectorClock();
            assertEquals("{}", empty.toJson());
        }

        @Test
        @DisplayName("fromJson throws on malformed input")
        void invalidJson() {
            assertThrows(VectorClockSerializationException.class,
                () -> VectorClock.fromJson("not-json"));
        }
    }

    @Nested
    @DisplayName("copy")
    class CopyTests {

        @Test
        @DisplayName("copy is independent of original")
        void copyIsIndependent() {
            VectorClock original = VectorClock.of(Map.of("svc-a", 2L));
            VectorClock copy = original.copy();
            original.increment("svc-a");
            assertEquals(2L, copy.getTimestamp("svc-a")); // copy unchanged
        }
    }
}
