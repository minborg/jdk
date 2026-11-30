/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

/*
 * @test
 * @summary Output-first wiring of int and long shuffles
 * @run junit BitWiringBuilderTest
 */

import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BitWiringBuilderTest {
    @Test
    void intShuffle() {
        var builder = IntBits.Shuffle.builder();
        var high = builder.output(31);
        var empty = builder.build();
        assertSame(builder, builder.output(0).from(31));
        var lowOnly = builder.build();
        high.from(31).output(30).constant(1).output(7).constant(0);
        var wired = builder.build();

        int[] bits = zeroSources(32);
        bits[0] = bits[31] = 31;
        bits[30] = IntBits.Shuffle.ONE;
        var expected = IntBits.Shuffle.ofBits(bits);
        assertSameRendering(expected, wired);
        var parsed = IntBits.Shuffle.fromVerilogExpression(wired.toVerilogExpression("rearrange"));
        for (int word : new int[]{0, 1, -1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            int result = expected.rearrange(word);
            assertEquals(0, empty.rearrange(word));
            assertEquals(word >>> 31, lowOnly.rearrange(word));
            assertEquals(result, wired.rearrange(word));
            assertEquals(result, parsed.rearrange(word));
        }
        assertThrows(IllegalStateException.class, wired::inverse);
        assertThrows(IllegalStateException.class, () -> high.constant(0));
        assertThrows(IllegalStateException.class, () -> builder.output(7).from(0));
    }

    @Test
    void longShuffle() {
        var builder = LongBits.Shuffle.builder();
        var high = builder.output(63);
        var empty = builder.build();
        builder.output(0).from(63).output(32).constant(1).output(31).constant(0);
        var partial = builder.build();
        assertSame(builder, high.from(63));
        var wired = builder.build();

        int[] bits = zeroSources(64);
        bits[63] = bits[0] = 63;
        bits[32] = LongBits.Shuffle.ONE;
        var expected = LongBits.Shuffle.ofBits(bits);
        assertSameRendering(expected, wired);
        var parsed = LongBits.Shuffle.fromVerilogExpression(wired.toVerilogExpression("rearrange"));
        for (long word : new long[]{0, 1, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            long result = expected.rearrange(word);
            assertEquals(0L, empty.rearrange(word));
            assertEquals((1L << 32) | (word >>> 63), partial.rearrange(word));
            assertEquals(result, wired.rearrange(word));
            assertEquals(result, parsed.rearrange(word));
        }
        assertThrows(IllegalStateException.class, wired::inverse);
        assertThrows(IllegalStateException.class, () -> high.from(0));
        assertThrows(IllegalStateException.class, () -> builder.output(31).constant(1));
    }

    @Test
    void intBiShuffle() {
        var builder = IntBits.BiShuffle.builder();
        var high = builder.output(31);
        var empty = builder.build();
        builder.output(0).fromFirst(31).output(1, 2).fromSecond(31);
        var partial = builder.build();
        assertSame(builder, high.fromSecond(0));
        var wired = builder.output(7).constant(0).output(30).constant(1).build();

        int[] bits = zeroSources(32);
        bits[0] = 31;
        bits[1] = bits[2] = 63;
        bits[30] = IntBits.BiShuffle.ONE;
        bits[31] = 32;
        var expected = IntBits.BiShuffle.ofBits(bits);
        assertSameRendering(expected, wired);
        var parsed = IntBits.Shuffle.fromVerilogExpression(wired.toVerilogExpression("rearrange"), "first", "second");
        var reversed = wired.andThen(IntBits.Shuffle.reverseBytes());
        int[] words = {0, 1, -1, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int first : words) {
            for (int second : words) {
                int result = expected.rearrange(first, second);
                assertEquals(0, empty.rearrange(first, second));
                assertEquals(result & 7, partial.rearrange(first, second));
                assertEquals(result, wired.rearrange(first, second));
                assertEquals(result, parsed.rearrange(first, second));
                assertEquals(Integer.reverseBytes(result), reversed.rearrange(first, second));
            }
        }
        assertThrows(IllegalStateException.class, () -> high.fromFirst(0));
        assertThrows(IllegalStateException.class, () -> builder.output(7).fromSecond(0));
    }

    @Test
    void longBiShuffle() {
        var builder = LongBits.BiShuffle.builder();
        var high = builder.output(63);
        var empty = builder.build();
        builder.output(0).fromSecond(63).output(1, 2).fromFirst(63);
        var partial = builder.build();
        assertSame(builder, high.fromFirst(0));
        var wired = builder.output(31).constant(0).output(32).constant(1).build();

        int[] bits = zeroSources(64);
        bits[0] = 127;
        bits[1] = bits[2] = 63;
        bits[32] = LongBits.BiShuffle.ONE;
        bits[63] = 0;
        var expected = LongBits.BiShuffle.ofBits(bits);
        assertSameRendering(expected, wired);
        var parsed = LongBits.Shuffle.fromVerilogExpression(wired.toVerilogExpression("rearrange"), "first", "second");
        var reversed = wired.andThen(LongBits.Shuffle.reverseBytes());
        long[] words = {0, 1, -1, Long.MIN_VALUE, Long.MAX_VALUE};
        for (long first : words) {
            for (long second : words) {
                long result = expected.rearrange(first, second);
                assertEquals(0L, empty.rearrange(first, second));
                assertEquals(result & 7, partial.rearrange(first, second));
                assertEquals(result, wired.rearrange(first, second));
                assertEquals(result, parsed.rearrange(first, second));
                assertEquals(Long.reverseBytes(result), reversed.rearrange(first, second));
            }
        }
        assertThrows(IllegalStateException.class, () -> high.fromSecond(0));
        assertThrows(IllegalStateException.class, () -> builder.output(31).fromFirst(0));
    }

    @Test
    void bulkOutputSnapshots() {
        var ints = IntBits.Shuffle.builder();
        int[] outputs = {31, 0, 7};
        var pending = ints.output(outputs);
        Arrays.fill(outputs, 9);
        var empty = ints.build();
        assertSame(ints, pending.from(30));
        var wired = ints.build();
        assertEquals(0, empty.rearrange(-1));
        assertEquals(0, wired.rearrange(0));
        assertEquals(0x8000_0081, wired.rearrange(1 << 30));
        assertThrows(IllegalStateException.class, () -> pending.constant(0));

        var longs = LongBits.Shuffle.builder();
        assertSame(longs, longs.output().from(63));
        var broadcast = longs.output(IntStream.range(0, Long.SIZE).toArray()).from(63).build();
        assertEquals(-1L, broadcast.rearrange(Long.MIN_VALUE));
        assertEquals(0L, broadcast.rearrange(Long.MAX_VALUE));
    }

    @Test
    void bulkBiShuffleSources() {
        var ints = IntBits.BiShuffle.builder()
                .output(31, 0).fromFirst(30)
                .output(30, 1).fromSecond(31)
                .output(3, 2).constant(1).build();
        assertEquals(0x8000_000D, ints.rearrange(1 << 30, 0));
        assertEquals(0x4000_000E, ints.rearrange(0, Integer.MIN_VALUE));

        var longs = LongBits.BiShuffle.builder()
                .output(63, 0).fromFirst(62)
                .output(33, 1).fromSecond(63)
                .output(32, 2).constant(1).build();
        assertEquals(0x8000_0001_0000_0005L, longs.rearrange(1L << 62, 0));
        assertEquals(0x0000_0003_0000_0006L, longs.rearrange(0, Long.MIN_VALUE));
    }

    @Test
    void invalidBulkOutputs() {
        var ints = IntBits.Shuffle.builder();
        var intPair = IntBits.BiShuffle.builder();
        var longs = LongBits.Shuffle.builder();
        var longPair = LongBits.BiShuffle.builder();
        checkOutputIndices(32, ints::output);
        checkOutputIndices(32, intPair::output);
        checkOutputIndices(64, longs::output);
        checkOutputIndices(64, longPair::output);

        var pending = longs.output(1, 63, 2);
        longs.output(62, 63).constant(0);
        assertThrows(IllegalStateException.class, () -> pending.from(0));
        assertThrows(IllegalArgumentException.class, () -> longs.output(1, 2).from(64));
        assertThrows(IllegalArgumentException.class, () -> longs.output(1, 2).constant(2));
        assertThrows(IllegalArgumentException.class, () -> intPair.output().fromSecond(-1));
        // Every unassigned output remains available after a failed bulk assignment.
        assertEquals(6L, longs.output(1, 2).constant(1).build().rearrange(0));
    }

    private static void checkOutputIndices(int size, Consumer<int[]> select) {
        assertThrows(NullPointerException.class, () -> select.accept(null));
        assertThrows(IllegalArgumentException.class, () -> select.accept(new int[]{0, -1}));
        assertThrows(IllegalArgumentException.class, () -> select.accept(new int[]{0, size}));
        assertThrows(IllegalArgumentException.class, () -> select.accept(new int[]{size - 1, 0, size - 1}));
    }

    @Test
    void invalidAssignments() {
        var ints = IntBits.Shuffle.builder();
        var intPair = IntBits.BiShuffle.builder();
        var longs = LongBits.Shuffle.builder();
        var longPair = LongBits.BiShuffle.builder();
        checkInvalid(32, ints::output, intPair::output, ints.output(31)::from,
                intPair.output(31)::fromFirst, intPair.output(31)::fromSecond);
        checkInvalid(64, longs::output, longPair::output, longs.output(63)::from,
                longPair.output(63)::fromFirst, longPair.output(63)::fromSecond);
        checkInvalid(2, ints.output(31)::constant, intPair.output(31)::constant,
                longs.output(63)::constant, longPair.output(63)::constant);

        assertEquals(Integer.MIN_VALUE, ints.output(31).from(0).build().rearrange(1));
        assertEquals(Integer.MIN_VALUE, intPair.output(31).fromSecond(0).build().rearrange(0, 1));
        assertEquals(Long.MIN_VALUE, longs.output(63).from(0).build().rearrange(1));
        assertEquals(Long.MIN_VALUE, longPair.output(63).fromFirst(0).build().rearrange(1, 0));
    }

    @Test
    void fullPermutations() {
        var ints = IntBits.Shuffle.builder();
        var longs = LongBits.Shuffle.builder();
        for (int out = 0; out < Integer.SIZE; out++) {
            ints.output(out).from((out + 1) % Integer.SIZE);
        }
        for (int out = 0; out < Long.SIZE; out++) {
            longs.output(out).from((out + 1) % Long.SIZE);
        }
        var rotateInt = ints.build();
        var rotateLong = longs.build();
        var identityInt = rotateInt.andThen(rotateInt.inverse());
        var identityLong = rotateLong.andThen(rotateLong.inverse());
        for (int bit = 0; bit < Integer.SIZE; bit++) {
            int word = 1 << bit;
            assertEquals(Integer.rotateRight(word, 1), rotateInt.rearrange(word));
            assertEquals(word, identityInt.rearrange(word));
        }
        for (int bit = 0; bit < Long.SIZE; bit++) {
            long word = 1L << bit;
            assertEquals(Long.rotateRight(word, 1), rotateLong.rearrange(word));
            assertEquals(word, identityLong.rearrange(word));
        }
    }

    private static void checkInvalid(int limit, IntConsumer... actions) {
        for (int invalid : new int[]{Integer.MIN_VALUE, -2, -1, limit, limit + 1, Integer.MAX_VALUE}) {
            for (IntConsumer action : actions) {
                assertThrows(IllegalArgumentException.class, () -> action.accept(invalid));
            }
        }
    }

    private static int[] zeroSources(int size) {
        int[] sources = new int[size];
        Arrays.fill(sources, IntBits.ShuffleMapping.ZERO);
        return sources;
    }

    private static void assertSameRendering(BitRecipe expected, BitRecipe actual) {
        assertEquals(expected.toVerilogExpression("rearrange"), actual.toVerilogExpression("rearrange"));
    }
}
