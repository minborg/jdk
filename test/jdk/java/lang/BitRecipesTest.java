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
 * @summary Test fields, indexed fields, selections, and shuffles on int and long values
 * @run junit BitRecipesTest
 */

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BitRecipesTest {
    private static final int[] INT_VALUES = {
            0, -1, Integer.MIN_VALUE, Integer.MAX_VALUE, 0x5544_AABB
    };
    private static final long[] LONG_VALUES = {
            0, -1, Long.MIN_VALUE, Long.MAX_VALUE, 0x5544_AABB_6677_8899L
    };

    @Test
    void intFields() {
        for (int width = 0; width <= Integer.SIZE; width++) {
            for (int offset = 0; offset <= Integer.SIZE - width; offset++) {
                int mask = (int) fieldMask(offset, width);
                int end = offset + width;
                var field = IntBits.Field.of(offset, width);
                var fromMask = IntBits.Field.fromMask(mask);
                var fromRange = IntBits.Field.ofRange(offset, end);
                var fromEnd = IntBits.Field.endingAt(end, width);
                assertEquals(offset, field.offset());
                assertEquals(width, field.width());
                assertEquals(end, field.endExclusive());
                assertEquals(mask, field.mask());
                assertEquals(mask == 0 ? 0 : offset, fromMask.offset());
                assertEquals(width, fromMask.width());
                assertEquals(mask == 0 ? 0 : end, fromMask.endExclusive());
                assertEquals(mask, fromMask.mask());
                assertEquals(offset, fromRange.offset());
                assertEquals(width, fromRange.width());
                assertEquals(end, fromRange.endExclusive());
                assertEquals(mask, fromRange.mask());
                assertEquals(offset, fromEnd.offset());
                assertEquals(width, fromEnd.width());
                assertEquals(end, fromEnd.endExclusive());
                assertEquals(mask, fromEnd.mask());
                for (int i = 0; i < INT_VALUES.length; i++) {
                    int word = INT_VALUES[i];
                    int value = INT_VALUES[INT_VALUES.length - 1 - i];
                    int extracted = Integer.compress(word, mask);
                    int signed = (int) signExtend(Integer.toUnsignedLong(extracted), width);
                    int replaced = (word & ~mask) | Integer.expand(value, mask);
                    assertEquals(extracted, field.extract(word));
                    assertEquals(signed, field.extractSigned(word));
                    assertEquals(replaced, field.replace(word, value));
                    assertEquals(extracted, fromMask.extract(word));
                    assertEquals(signed, fromMask.extractSigned(word));
                    assertEquals(replaced, fromMask.replace(word, value));
                    assertEquals(extracted, fromRange.extract(word));
                    assertEquals(signed, fromRange.extractSigned(word));
                    assertEquals(replaced, fromRange.replace(word, value));
                }
            }
        }
    }

    @Test
    void longFields() {
        for (int width = 0; width <= Long.SIZE; width++) {
            for (int offset = 0; offset <= Long.SIZE - width; offset++) {
                long mask = fieldMask(offset, width);
                int end = offset + width;
                var field = LongBits.Field.of(offset, width);
                var fromMask = LongBits.Field.fromMask(mask);
                var fromRange = LongBits.Field.ofRange(offset, end);
                var fromEnd = LongBits.Field.endingAt(end, width);
                assertEquals(offset, field.offset());
                assertEquals(width, field.width());
                assertEquals(end, field.endExclusive());
                assertEquals(mask, field.mask());
                assertEquals(mask == 0 ? 0 : offset, fromMask.offset());
                assertEquals(width, fromMask.width());
                assertEquals(mask == 0 ? 0 : end, fromMask.endExclusive());
                assertEquals(mask, fromMask.mask());
                assertEquals(offset, fromRange.offset());
                assertEquals(width, fromRange.width());
                assertEquals(end, fromRange.endExclusive());
                assertEquals(mask, fromRange.mask());
                assertEquals(offset, fromEnd.offset());
                assertEquals(width, fromEnd.width());
                assertEquals(end, fromEnd.endExclusive());
                assertEquals(mask, fromEnd.mask());
                for (int i = 0; i < LONG_VALUES.length; i++) {
                    long word = LONG_VALUES[i];
                    long value = LONG_VALUES[LONG_VALUES.length - 1 - i];
                    long extracted = Long.compress(word, mask);
                    long signed = signExtend(extracted, width);
                    long replaced = (word & ~mask) | Long.expand(value, mask);
                    assertEquals(extracted, field.extract(word));
                    assertEquals(signed, field.extractSigned(word));
                    assertEquals(replaced, field.replace(word, value));
                    assertEquals(extracted, fromMask.extract(word));
                    assertEquals(signed, fromMask.extractSigned(word));
                    assertEquals(replaced, fromMask.replace(word, value));
                    assertEquals(extracted, fromRange.extract(word));
                    assertEquals(signed, fromRange.extractSigned(word));
                    assertEquals(replaced, fromRange.replace(word, value));
                }
            }
        }
    }

    @Test
    void invalidFields() {
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(0, -1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(0, 33));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(31, 2));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(33, 0));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.of(Integer.MAX_VALUE, 2));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.fromMask(0x8000_0001));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(0, -1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(0, 65));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(63, 2));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(65, 0));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.of(Integer.MAX_VALUE, 2));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.fromMask(0x8000_0000_0000_0001L));
    }

    @Test
    void invalidEndingFields() {
        int[][] invalidEndsAndWidths = {
                {-1, 0}, {0, -1}, {0, 1}, {5, 6},
                {Integer.MIN_VALUE, 1}, {0, Integer.MIN_VALUE},
                {Integer.MAX_VALUE, Integer.MAX_VALUE}, {1, Integer.MAX_VALUE}
        };
        for (int[] pair : invalidEndsAndWidths) {
            int end = pair[0];
            int width = pair[1];
            assertThrows(IllegalArgumentException.class, () -> IntBits.Field.endingAt(end, width));
            assertThrows(IllegalArgumentException.class, () -> LongBits.Field.endingAt(end, width));
        }
        assertThrows(IllegalArgumentException.class, () -> IntBits.Field.endingAt(Integer.SIZE + 1, 0));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Field.endingAt(Long.SIZE + 1, 0));
    }

    @Test
    void closedRanges() {
        for (int first = 0; first < Integer.SIZE; first++) {
            for (int last = first; last < Integer.SIZE; last++) {
                int width = last - first + 1;
                var field = IntBits.Field.ofClosedRange(first, last);
                assertEquals(first, field.offset());
                assertEquals(width, field.width());
                assertEquals(last + 1, field.endExclusive());
                assertEquals((int) fieldMask(first, width), field.mask());
            }
        }
        for (int first = 0; first < Long.SIZE; first++) {
            for (int last = first; last < Long.SIZE; last++) {
                int width = last - first + 1;
                var field = LongBits.Field.ofClosedRange(first, last);
                assertEquals(first, field.offset());
                assertEquals(width, field.width());
                assertEquals(last + 1, field.endExclusive());
                assertEquals(fieldMask(first, width), field.mask());
            }
        }
        for (int[] ends : invalidClosedRanges(Integer.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> IntBits.Field.ofClosedRange(ends[0], ends[1]));
        }
        for (int[] ends : invalidClosedRanges(Long.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> LongBits.Field.ofClosedRange(ends[0], ends[1]));
        }
    }

    private static int[][] invalidClosedRanges(int size) {
        return new int[][] {
                {-1, 0}, {0, -1}, {2, 1}, {0, size}, {size, size},
                {Integer.MIN_VALUE, Integer.MAX_VALUE}, {Integer.MAX_VALUE, Integer.MIN_VALUE}
        };
    }

    @Test
    void invalidHalfOpenRanges() {
        for (int[] ends : invalidHalfOpenRangeEndpoints(Integer.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> IntBits.Field.ofRange(ends[0], ends[1]));
        }
        for (int[] ends : invalidHalfOpenRangeEndpoints(Long.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> LongBits.Field.ofRange(ends[0], ends[1]));
        }
    }

    private static int[][] invalidHalfOpenRangeEndpoints(int size) {
        return new int[][] {
                {-1, 0}, {-1, -1}, {0, -1}, {2, 1}, {0, size + 1}, {size + 1, size + 1},
                {0, Integer.MAX_VALUE}, {1, Integer.MIN_VALUE},
                {Integer.MIN_VALUE, Integer.MAX_VALUE}, {Integer.MAX_VALUE, Integer.MIN_VALUE}
        };
    }

    @Test
    void intIndexedFields() {
        for (IndexLayout layout : indexedLayouts(Integer.SIZE)) {
            var field = IntBits.IndexedField.of(layout.first(), layout.width(), layout.stride(), layout.count());
            int unionMask = 0;
            for (int index = 0; index < layout.count(); index++) {
                int mask = (int) fieldMask(layout.offset(index), layout.width());
                unionMask |= mask;
                for (int i = 0; i < INT_VALUES.length; i++) {
                    int word = INT_VALUES[i];
                    int value = INT_VALUES[INT_VALUES.length - 1 - i];
                    int extracted = Integer.compress(word, mask);
                    int signed = (int) signExtend(Integer.toUnsignedLong(extracted), layout.width());
                    assertEquals(extracted, field.extract(word, index));
                    assertEquals(signed, field.extractSigned(word, index));
                    assertEquals((word & ~mask) | Integer.expand(value, mask), field.replace(word, index, value));
                }
            }
            checkIntSelection(field.asSelection(), unionMask, 0x5544_AABB, 0xAABB_5544);
            assertThrows(IndexOutOfBoundsException.class, () -> field.extract(-1, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> field.extractSigned(-1, layout.count()));
            assertThrows(IndexOutOfBoundsException.class, () -> field.replace(-1, Integer.MAX_VALUE, 0));
        }
        var repeated = IntBits.IndexedField.of(31, 1, 0, Integer.MAX_VALUE);
        assertEquals(1, repeated.extract(Integer.MIN_VALUE, Integer.MAX_VALUE - 1));
        assertEquals(Integer.MIN_VALUE, repeated.asSelection().expand(-1));
        assertEquals(0, IntBits.IndexedField.of(Integer.SIZE, 0, 0, Integer.MAX_VALUE).asSelection().expand(-1));
    }

    @Test
    void longIndexedFields() {
        for (IndexLayout layout : indexedLayouts(Long.SIZE)) {
            var field = LongBits.IndexedField.of(layout.first(), layout.width(), layout.stride(), layout.count());
            long unionMask = 0;
            for (int index = 0; index < layout.count(); index++) {
                long mask = fieldMask(layout.offset(index), layout.width());
                unionMask |= mask;
                for (int i = 0; i < LONG_VALUES.length; i++) {
                    long word = LONG_VALUES[i];
                    long value = LONG_VALUES[LONG_VALUES.length - 1 - i];
                    long extracted = Long.compress(word, mask);
                    assertEquals(extracted, field.extract(word, index));
                    assertEquals(signExtend(extracted, layout.width()), field.extractSigned(word, index));
                    assertEquals((word & ~mask) | Long.expand(value, mask), field.replace(word, index, value));
                }
            }
            checkLongSelection(field.asSelection(), unionMask, 0x5544_AABB_6677_8899L, 0x9988_7766_BBAA_4455L);
            assertThrows(IndexOutOfBoundsException.class, () -> field.extract(-1L, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> field.extractSigned(-1L, layout.count()));
            assertThrows(IndexOutOfBoundsException.class, () -> field.replace(-1L, Integer.MAX_VALUE, 0));
        }
        var repeated = LongBits.IndexedField.of(63, 1, 0, Integer.MAX_VALUE);
        assertEquals(1L, repeated.extract(Long.MIN_VALUE, Integer.MAX_VALUE - 1));
        assertEquals(Long.MIN_VALUE, repeated.asSelection().expand(-1L));
        assertEquals(0L, LongBits.IndexedField.of(Long.SIZE, 0, 0, Integer.MAX_VALUE).asSelection().expand(-1L));

        var lowNibbles = LongBits.IndexedField.of(0, 4, 8, 8).asSelection();
        checkLongSelection(lowNibbles, 0x0F0F_0F0F_0F0F_0F0FL, 0x1122_3344_5566_7788L, 0xABCD_EF01L);
    }

    @Test
    void invalidIndexedFields() {
        for (IndexLayout layout : invalidIndexedLayouts(Integer.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> IntBits.IndexedField.of(layout.first(), layout.width(), layout.stride(), layout.count()),
                    layout.toString());
        }
        for (IndexLayout layout : invalidIndexedLayouts(Long.SIZE)) {
            assertThrows(IllegalArgumentException.class,
                    () -> LongBits.IndexedField.of(layout.first(), layout.width(), layout.stride(), layout.count()),
                    layout.toString());
        }
    }

    @Test
    void sparseSelections() {
        int[] intMasks = {0, -1, Integer.MIN_VALUE, 1, 0x00F8_FCF8, 0x8000_0001};
        long[] longMasks = {0, -1, Long.MIN_VALUE, 1, 0x0F0F_0F0F_0F0F_0F0FL, 0x8000_0000_0000_0001L};
        for (int mask : intMasks) {
            for (int word : INT_VALUES) {
                checkIntSelection(mask, word, ~word);
            }
        }
        for (long mask : longMasks) {
            for (long word : LONG_VALUES) {
                checkLongSelection(mask, word, ~word);
            }
        }
        var random = new SplittableRandom(0xB17);
        for (int i = 0; i < 1_000; i++) {
            checkIntSelection(random.nextInt(), random.nextInt(), random.nextInt());
            checkLongSelection(random.nextLong(), random.nextLong(), random.nextLong());
        }
    }

    @Test
    void intSelectionShuffles() {
        int[] masks = {0, -1, 1, Integer.MIN_VALUE, Integer.MAX_VALUE, 0x8000_0001, 0xAAAA_AAAA, 0x00F8_FCF8};
        for (int mask : masks) {
            var selection = IntBits.Selection.ofMask(mask);
            var compressor = selection.compressor();
            var expander = selection.expander();
            var selectedBits = compressor.andThen(expander);
            var packedBits = expander.andThen(compressor);
            int packedMask = Integer.compress(-1, mask);

            assertEquals(packedMask, compressor.rearrange(-1));
            assertEquals(mask, expander.rearrange(-1));
            for (int bit = 0; bit < Integer.SIZE; bit++) {
                int word = 1 << bit;
                assertEquals(Integer.compress(word, mask), compressor.rearrange(word));
                assertEquals(Integer.expand(word, mask), expander.rearrange(word));
                assertEquals(word & mask, selectedBits.rearrange(word));
                assertEquals(word & packedMask, packedBits.rearrange(word));
            }
        }
    }

    @Test
    void longSelectionShuffles() {
        long[] masks = {0, -1L, 1, Long.MIN_VALUE, Long.MAX_VALUE, 0x8000_0000_0000_0001L,
                0xAAAA_AAAA_AAAA_AAAAL, 0x0000_0001_8000_0000L};
        for (long mask : masks) {
            var selection = LongBits.Selection.ofMask(mask);
            var compressor = selection.compressor();
            var expander = selection.expander();
            var selectedBits = compressor.andThen(expander);
            var packedBits = expander.andThen(compressor);
            long packedMask = Long.compress(-1L, mask);

            assertEquals(packedMask, compressor.rearrange(-1L));
            assertEquals(mask, expander.rearrange(-1L));
            for (int bit = 0; bit < Long.SIZE; bit++) {
                long word = 1L << bit;
                assertEquals(Long.compress(word, mask), compressor.rearrange(word));
                assertEquals(Long.expand(word, mask), expander.rearrange(word));
                assertEquals(word & mask, selectedBits.rearrange(word));
                assertEquals(word & packedMask, packedBits.rearrange(word));
            }
        }
    }

    @Test
    void highToLowSelections() {
        assertEquals(0, IntBits.Selection.highToLow().build().expand(-1));
        assertEquals(0L, LongBits.Selection.highToLow().build().expand(-1L));

        // Place a group at every cursor position. Taking the rest of the word
        // after the group also checks that takeHigh consumed its skipped bits.
        for (int remaining = 0; remaining <= Long.SIZE; remaining++) {
            for (int group = 0; group <= remaining; group++) {
                long tail = fieldMask(0, remaining - group);
                for (int width = 0; width <= group; width++) {
                    long high = fieldMask(remaining - width, width);
                    var longs = LongBits.Selection.highToLow(remaining);
                    var longPrefix = longs.takeHigh(group, width).build();
                    assertEquals(high | tail, longs.take(remaining - group).build().expand(-1L));
                    assertEquals(high, longPrefix.expand(-1L));
                    if (remaining <= Integer.SIZE) {
                        var ints = IntBits.Selection.highToLow(remaining);
                        var intPrefix = ints.takeHigh(group, width).build();
                        assertEquals((int) (high | tail), ints.take(remaining - group).build().expand(-1));
                        assertEquals((int) high, intPrefix.expand(-1));
                    }
                }
            }
        }
    }

    @Test
    void highToLowWidthBounds() {
        for (int width : new int[] {Integer.MIN_VALUE, -1, Integer.SIZE + 1, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> IntBits.Selection.highToLow(width));
        }
        for (int width : new int[] {Integer.MIN_VALUE, -1, Long.SIZE + 1, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> LongBits.Selection.highToLow(width));
        }

        // Skipping the high bits of a full-word builder gives the same window.
        for (int width = 0; width <= Long.SIZE; width++) {
            int tooWide = width + 1;
            var longs = LongBits.Selection.highToLow(width);
            assertThrows(IllegalArgumentException.class, () -> longs.skip(tooWide));
            var fullLong = LongBits.Selection.highToLow().skip(Long.SIZE - width);
            assertEquals(fullLong.take(width).build().expand(-1L), longs.take(width).build().expand(-1L));
            assertThrows(IllegalArgumentException.class, () -> longs.take(1));
            if (width <= Integer.SIZE) {
                var ints = IntBits.Selection.highToLow(width);
                assertThrows(IllegalArgumentException.class, () -> ints.skip(tooWide));
                var fullInt = IntBits.Selection.highToLow().skip(Integer.SIZE - width);
                assertEquals(fullInt.take(width).build().expand(-1), ints.take(width).build().expand(-1));
                assertThrows(IllegalArgumentException.class, () -> ints.take(1));
            }
        }
    }

    @Test
    void invalidHighToLowSteps() {
        var ints = IntBits.Selection.highToLow().take(1).skip(Integer.SIZE - 2);
        var longs = LongBits.Selection.highToLow().take(1).skip(Long.SIZE - 2);
        for (int invalid : new int[] {Integer.MIN_VALUE, -1, 2, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> ints.take(invalid));
            assertThrows(IllegalArgumentException.class, () -> ints.skip(invalid));
            assertThrows(IllegalArgumentException.class, () -> ints.takeHigh(invalid, 1));
            assertThrows(IllegalArgumentException.class, () -> ints.takeHigh(1, invalid));
            assertThrows(IllegalArgumentException.class, () -> longs.take(invalid));
            assertThrows(IllegalArgumentException.class, () -> longs.skip(invalid));
            assertThrows(IllegalArgumentException.class, () -> longs.takeHigh(invalid, 1));
            assertThrows(IllegalArgumentException.class, () -> longs.takeHigh(1, invalid));
        }

        // All rejected steps left the sign bit selected and the low bit available.
        assertEquals(0x8000_0001, ints.take(1).build().expand(-1));
        assertEquals(0x8000_0000_0000_0001L, longs.take(1).build().expand(-1L));
        assertThrows(IllegalArgumentException.class, () -> ints.take(1));
        assertThrows(IllegalArgumentException.class, () -> longs.take(1));
        assertEquals(0x8000_0001, ints.skip(0).take(0).takeHigh(0, 0).build().expand(-1));
        assertEquals(0x8000_0000_0000_0001L, longs.skip(0).take(0).takeHigh(0, 0).build().expand(-1L));
    }

    @Test
    void intSelectionsOfFields() {
        var high = IntBits.Field.ofClosedRange(28, 31);
        var overlap = IntBits.Field.ofClosedRange(25, 29);
        var low = IntBits.Field.ofClosedRange(0, 0);
        var empty = IntBits.Field.of(Integer.SIZE, 0);
        var full = IntBits.Field.ofClosedRange(0, Integer.SIZE - 1);
        IntBits.Field[] fields = {high, empty, overlap, high, low};
        var selection = IntBits.Selection.ofFields(fields);
        fields[0] = full;
        checkIntSelection(selection, 0xFE00_0001, 0xA400_0001, 0xB3);
        checkIntSelection(IntBits.Selection.ofFields(low, overlap, high), 0xFE00_0001, 0xA400_0001, 0xB3);

        var rgb565 = IntBits.Selection.ofFields(IntBits.Field.ofClosedRange(19, 23),
                IntBits.Field.ofClosedRange(10, 15), IntBits.Field.ofClosedRange(3, 7));
        checkIntSelection(rgb565, 0x00F8_FCF8, 0xFF53_AB22, 0xCAFE);
        assertEquals(-1, IntBits.Selection.ofFields(full).expand(-1));
        assertEquals(0, IntBits.Selection.ofFields().expand(-1));
        assertEquals(0, IntBits.Selection.ofFields(empty).expand(-1));
        assertThrows(NullPointerException.class, () -> IntBits.Selection.ofFields((IntBits.Field[]) null));
        assertThrows(NullPointerException.class, () -> IntBits.Selection.ofFields(full, null));
    }

    @Test
    void longSelectionsOfFields() {
        var high = LongBits.Field.ofClosedRange(60, 63);
        var overlap = LongBits.Field.ofClosedRange(57, 61);
        var low = LongBits.Field.ofClosedRange(0, 0);
        var empty = LongBits.Field.of(Long.SIZE, 0);
        var full = LongBits.Field.ofClosedRange(0, Long.SIZE - 1);
        LongBits.Field[] fields = {high, empty, overlap, high, low};
        var selection = LongBits.Selection.ofFields(fields);
        fields[0] = full;
        checkLongSelection(selection, 0xFE00_0000_0000_0001L, 0xA400_0000_0000_0001L, 0xB3L);
        checkLongSelection(LongBits.Selection.ofFields(low, overlap, high),
                0xFE00_0000_0000_0001L, 0xA400_0000_0000_0001L, 0xB3L);

        assertEquals(-1L, LongBits.Selection.ofFields(full).expand(-1L));
        assertEquals(0L, LongBits.Selection.ofFields().expand(-1L));
        assertEquals(0L, LongBits.Selection.ofFields(empty).expand(-1L));
        assertThrows(NullPointerException.class, () -> LongBits.Selection.ofFields((LongBits.Field[]) null));
        assertThrows(NullPointerException.class, () -> LongBits.Selection.ofFields(full, null));
    }

    @Test
    void shufflesOfBits() {
        int[] intSources = new int[Integer.SIZE];
        Arrays.fill(intSources, IntBits.Shuffle.ZERO);
        intSources[0] = intSources[1] = Integer.SIZE - 1;
        intSources[30] = IntBits.Shuffle.ONE;
        intSources[31] = 0;
        var intShuffle = IntBits.Shuffle.ofBits(intSources);
        Arrays.fill(intSources, IntBits.Shuffle.ZERO);
        assertEquals(0x4000_0000, intShuffle.rearrange(0));
        assertEquals(0xC000_0003, intShuffle.rearrange(Integer.MIN_VALUE | 1));
        assertThrows(IllegalStateException.class, intShuffle::inverse);
        Arrays.fill(intSources, IntBits.Shuffle.ONE);
        assertEquals(-1, IntBits.Shuffle.ofBits(intSources).rearrange(0));

        int[] longSources = new int[Long.SIZE];
        Arrays.fill(longSources, LongBits.Shuffle.ZERO);
        longSources[0] = longSources[1] = Long.SIZE - 1;
        longSources[62] = LongBits.Shuffle.ONE;
        longSources[63] = 0;
        var longShuffle = LongBits.Shuffle.ofBits(longSources);
        Arrays.fill(longSources, LongBits.Shuffle.ZERO);
        assertEquals(0x4000_0000_0000_0000L, longShuffle.rearrange(0L));
        assertEquals(0xC000_0000_0000_0003L, longShuffle.rearrange(Long.MIN_VALUE | 1L));
        assertThrows(IllegalStateException.class, longShuffle::inverse);
        Arrays.fill(longSources, LongBits.Shuffle.ONE);
        assertEquals(-1L, LongBits.Shuffle.ofBits(longSources).rearrange(0L));
    }

    @Test
    void randomBitShuffles() {
        var random = new SplittableRandom(0xB175);
        for (int i = 0; i < 100; i++) {
            int[] intSources = random.ints(Integer.SIZE, IntBits.Shuffle.ONE, Integer.SIZE).toArray();
            int word = random.nextInt();
            int expected = (int) referenceShuffle(word, intSources, IntBits.Shuffle.ONE);
            assertEquals(expected, IntBits.Shuffle.ofBits(intSources).rearrange(word));

            int[] longSources = random.ints(Long.SIZE, LongBits.Shuffle.ONE, Long.SIZE).toArray();
            long longWord = random.nextLong();
            long longExpected = referenceShuffle(longWord, longSources, LongBits.Shuffle.ONE);
            assertEquals(longExpected, LongBits.Shuffle.ofBits(longSources).rearrange(longWord));
        }
    }

    private static long referenceShuffle(long word, int[] sources, int one) {
        long result = 0;
        for (int destination = 0; destination < sources.length; destination++) {
            int source = sources[destination];
            if (source == one || (source >= 0 && ((word >>> source) & 1L) != 0)) {
                result |= 1L << destination;
            }
        }
        return result;
    }

    @Test
    void shufflesOfBytes() {
        int[] intSources = {2, 1, 0, IntBits.Shuffle.ZERO};
        var intShuffle = IntBits.Shuffle.ofBytes(intSources);
        intSources[0] = IntBits.Shuffle.ONE;
        assertEquals(0x0056_3412, intShuffle.rearrange(0xEF12_3456));
        assertEquals(0x00AA_AAFF, IntBits.Shuffle.ofBytes(IntBits.Shuffle.ONE, 3, 3, IntBits.Shuffle.ZERO)
                .rearrange(0xAA11_8855));

        int[] longSources = {7, LongBits.Shuffle.ONE, 4, 4, LongBits.Shuffle.ZERO, 2, 0, 6};
        var longShuffle = LongBits.Shuffle.ofBytes(longSources);
        longSources[0] = LongBits.Shuffle.ZERO;
        assertEquals(0xDC10_5400_9898_FFFEL, longShuffle.rearrange(0xFEDC_BA98_7654_3210L));
    }

    @Test
    void intByteShufflePresets() {
        var identity = IntBits.Shuffle.identity();
        var reverse = IntBits.Shuffle.reverseBytes();
        var inverse = reverse.inverse();
        for (int word : INT_VALUES) {
            assertEquals(word, identity.rearrange(word));
            assertEquals(Integer.reverseBytes(word), reverse.rearrange(word));
            assertEquals(word, inverse.rearrange(reverse.rearrange(word)));
        }

        for (int count = 0; count <= Integer.BYTES; count++) {
            var shuffle = IntBits.Shuffle.reverseLowBytes(count);
            for (int word : INT_VALUES) {
                int expected = count == 0 ? 0 : Integer.reverseBytes(word) >>> ((Integer.BYTES - count) * Byte.SIZE);
                assertEquals(expected, shuffle.rearrange(word));
            }
            if (count < Integer.BYTES) {
                assertThrows(IllegalStateException.class, shuffle::inverse);
            }
        }
        for (int invalid : new int[] {Integer.MIN_VALUE, -1, Integer.BYTES + 1, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.reverseLowBytes(invalid));
        }
    }

    @Test
    void longByteShufflePresets() {
        var identity = LongBits.Shuffle.identity();
        var reverse = LongBits.Shuffle.reverseBytes();
        var inverse = reverse.inverse();
        for (long word : LONG_VALUES) {
            assertEquals(word, identity.rearrange(word));
            assertEquals(Long.reverseBytes(word), reverse.rearrange(word));
            assertEquals(word, inverse.rearrange(reverse.rearrange(word)));
        }

        for (int count = 0; count <= Long.BYTES; count++) {
            var shuffle = LongBits.Shuffle.reverseLowBytes(count);
            for (long word : LONG_VALUES) {
                long expected = count == 0 ? 0 : Long.reverseBytes(word) >>> ((Long.BYTES - count) * Byte.SIZE);
                assertEquals(expected, shuffle.rearrange(word));
            }
            if (count < Long.BYTES) {
                assertThrows(IllegalStateException.class, shuffle::inverse);
            }
        }
        for (int invalid : new int[] {Integer.MIN_VALUE, -1, Long.BYTES + 1, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.reverseLowBytes(invalid));
        }
    }

    @Test
    void biShuffleFactories() {
        int[] intSources = boundarySources(Integer.SIZE);
        var intBits = IntBits.BiShuffle.ofBits(intSources);
        Arrays.fill(intSources, 0);
        assertEquals(Integer.MIN_VALUE | 0b01001, intBits.rearrange(Integer.MIN_VALUE | 1, 0));
        assertEquals(Integer.MIN_VALUE | 0b10110, intBits.rearrange(0, Integer.MIN_VALUE | 1));

        int[] longSources = boundarySources(Long.SIZE);
        var longBits = LongBits.BiShuffle.ofBits(longSources);
        Arrays.fill(longSources, 0);
        assertEquals(Long.MIN_VALUE | 0b01001, longBits.rearrange(Long.MIN_VALUE | 1, 0L));
        assertEquals(Long.MIN_VALUE | 0b10110, longBits.rearrange(0L, Long.MIN_VALUE | 1));

        int[] bytes = {3, 4, 7, 0};
        var ints = IntBits.BiShuffle.ofBytes(bytes);
        Arrays.fill(bytes, IntBits.BiShuffle.ONE);
        assertEquals(0x4488_5511, ints.rearrange(0x1122_3344, 0x8855_6655));
        assertEquals(-1, IntBits.BiShuffle.ofBytes(bytes).rearrange(0, 0));

        int[] longBytes = {15, 7, 8, 0, LongBits.BiShuffle.ZERO, LongBits.BiShuffle.ONE, 8, 15};
        var longs = LongBits.BiShuffle.ofBytes(longBytes);
        Arrays.fill(longBytes, LongBits.BiShuffle.ZERO);
        assertEquals(0x9900_FF00_8800_1199L, longs.rearrange(0x1122_3344_5566_7788L, 0x99AA_BBCC_DDEE_FF00L));
        assertEquals(0L, LongBits.BiShuffle.ofBytes(longBytes).rearrange(-1L, -1L));
    }

    // Exercise both ends of each input and select the second word's low bit twice.
    private static int[] boundarySources(int width) {
        int[] sources = new int[width];
        Arrays.fill(sources, IntBits.ShuffleMapping.ZERO);
        sources[0] = width - 1;
        sources[1] = width;
        sources[2] = 2 * width - 1;
        sources[3] = 0;
        sources[4] = width;
        sources[width - 1] = IntBits.ShuffleMapping.ONE;
        return sources;
    }

    @Test
    void invalidBiShuffleFactories() {
        checkInvalidBiSources(Integer.SIZE, IntBits.BiShuffle::ofBits);
        checkInvalidBiSources(Integer.BYTES, IntBits.BiShuffle::ofBytes);
        checkInvalidBiSources(Long.SIZE, LongBits.BiShuffle::ofBits);
        checkInvalidBiSources(Long.BYTES, LongBits.BiShuffle::ofBytes);
    }

    private static void checkInvalidBiSources(int length, Consumer<int[]> factory) {
        assertThrows(NullPointerException.class, () -> factory.accept(null));
        for (int wrongLength : new int[] {0, length - 1, length + 1, length * 2}) {
            assertThrows(IllegalArgumentException.class, () -> factory.accept(new int[wrongLength]));
        }
        int[] sources = new int[length];
        for (int invalid : new int[] {-3, 2 * length, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            sources[length - 1] = invalid;
            assertThrows(IllegalArgumentException.class, () -> factory.accept(sources));
        }
    }

    @Test
    void shuffleComposition() {
        var identity = IntBits.Shuffle.identity();
        var reverse = IntBits.Shuffle.reverseBytes();
        var repeat = IntBits.Shuffle.ofBytes(0, 0, IntBits.Shuffle.ONE, IntBits.Shuffle.ZERO);
        int input = 0x1122_3344;
        IntBits.Shuffle composed = reverse.andThen(repeat);
        assertEquals(0x00FF_1111, composed.rearrange(input));
        assertEquals(0x4444_FF00, repeat.andThen(reverse).rearrange(input));
        assertEquals(input, reverse.andThen(reverse.inverse()).rearrange(input));
        assertThrows(IllegalStateException.class, composed::inverse);

        var withAlpha = IntBits.BiShuffle.ofBytes(0, 1, 2, 4);
        var pack4444 = IntBits.Shuffle.fromVerilogExpression(
                "{16'b0, word[31:28], word[23:20], word[15:12], word[7:4]}");
        IntBits.BiShuffle packed = withAlpha.andThen(pack4444);
        assertEquals(0xA135, packed.rearrange(0xFE12_3456, 0xAB));
        assertEquals("{16'b0, second[7:4], first[23:20], first[15:12], first[7:4]}",
                packed.toVerilogExpression("rearrange"));
        IntBits.ShuffleMapping mapping = packed;
        var chained = assertInstanceOf(IntBits.BiShuffle.class, mapping.andThen(identity));
        assertEquals(0xA135, chained.rearrange(0xFE12_3456, 0xAB));
        assertThrows(NullPointerException.class, () -> mapping.andThen(null));
        assertThrows(NullPointerException.class, () -> reverse.andThen(null));

        var mixed = LongBits.BiShuffle.ofBytes(8, LongBits.BiShuffle.ONE, 15, 7, 0, 1, 2, 3);
        var after = LongBits.Shuffle.ofBytes(1, 1, 2, 3, 0, LongBits.Shuffle.ONE, LongBits.Shuffle.ZERO, 2);
        LongBits.BiShuffle result = mixed.andThen(after);
        assertEquals(0x8800_FF55_1188_FFFFL, result.rearrange(0x1122_3344_5566_7788L, 0x8877_6655_4433_2255L));
        LongBits.ShuffleMapping unary = after;
        var constant = LongBits.Shuffle.fromVerilogExpression("64'h8000000000000000");
        assertInstanceOf(LongBits.Shuffle.class, unary.andThen(constant));
        assertEquals(Long.MIN_VALUE, result.andThen(constant).rearrange(-1L, -1L));
        assertThrows(NullPointerException.class, () -> mixed.andThen(null));
        assertThrows(NullPointerException.class, () -> unary.andThen(null));
    }

    @Test
    void randomShuffleComposition() {
        var random = new SplittableRandom(0x5AFF1E);
        for (int i = 0; i < 100; i++) {
            var intBefore = IntBits.Shuffle.ofBits(random.ints(Integer.SIZE, IntBits.Shuffle.ONE, Integer.SIZE).toArray());
            var intAfter = IntBits.Shuffle.ofBits(random.ints(Integer.SIZE, IntBits.Shuffle.ONE, Integer.SIZE).toArray());
            var intPair = IntBits.BiShuffle.ofBits(random.ints(Integer.SIZE, IntBits.BiShuffle.ONE, 2 * Integer.SIZE).toArray());
            int first = random.nextInt();
            int second = random.nextInt();
            assertEquals(intAfter.rearrange(intBefore.rearrange(first)), intBefore.andThen(intAfter).rearrange(first));
            assertEquals(intAfter.rearrange(intPair.rearrange(first, second)),
                    intPair.andThen(intAfter).rearrange(first, second));

            var longBefore = LongBits.Shuffle.ofBits(random.ints(Long.SIZE, LongBits.Shuffle.ONE, Long.SIZE).toArray());
            var longAfter = LongBits.Shuffle.ofBits(random.ints(Long.SIZE, LongBits.Shuffle.ONE, Long.SIZE).toArray());
            var longPair = LongBits.BiShuffle.ofBits(random.ints(Long.SIZE, LongBits.BiShuffle.ONE, 2 * Long.SIZE).toArray());
            long longFirst = random.nextLong();
            long longSecond = random.nextLong();
            assertEquals(longAfter.rearrange(longBefore.rearrange(longFirst)),
                    longBefore.andThen(longAfter).rearrange(longFirst));
            assertEquals(longAfter.rearrange(longPair.rearrange(longFirst, longSecond)),
                    longPair.andThen(longAfter).rearrange(longFirst, longSecond));
        }
    }

    @Test
    void inverseShuffles() {
        int[] intSources = new int[Integer.SIZE];
        Arrays.setAll(intSources, bit -> (bit + 5) % Integer.SIZE);
        var intShuffle = IntBits.Shuffle.ofBits(intSources);
        intSources[0] = IntBits.Shuffle.ZERO;
        var intInverse = intShuffle.inverse();
        for (int word : INT_VALUES) {
            assertEquals(Integer.rotateRight(word, 5), intShuffle.rearrange(word));
            assertEquals(word, intInverse.rearrange(intShuffle.rearrange(word)));
            assertEquals(word, intShuffle.rearrange(intInverse.rearrange(word)));
        }
        assertThrows(IllegalStateException.class, IntBits.Shuffle.ofBytes(0, 0, 2, 3)::inverse);
        assertThrows(IllegalStateException.class, IntBits.Shuffle.ofBits(intSources)::inverse);

        int[] longSources = new int[Long.SIZE];
        Arrays.setAll(longSources, bit -> (bit + 5) % Long.SIZE);
        var longShuffle = LongBits.Shuffle.ofBits(longSources);
        longSources[0] = LongBits.Shuffle.ONE;
        var longInverse = longShuffle.inverse();
        for (long word : LONG_VALUES) {
            assertEquals(Long.rotateRight(word, 5), longShuffle.rearrange(word));
            assertEquals(word, longInverse.rearrange(longShuffle.rearrange(word)));
            assertEquals(word, longShuffle.rearrange(longInverse.rearrange(word)));
        }
        assertThrows(IllegalStateException.class, LongBits.Shuffle.ofBytes(0, 0, 2, 3, 4, 5, 6, 7)::inverse);
        assertThrows(IllegalStateException.class, LongBits.Shuffle.ofBits(longSources)::inverse);
    }

    @Test
    void shufflesOfFields() {
        var intHigh = IntBits.Field.ofRange(28, 32);
        var intOverlap = IntBits.Field.ofRange(26, 30);
        var intEmpty = IntBits.Field.ofRange(Integer.SIZE, Integer.SIZE);
        var intLow = IntBits.Field.ofRange(0, 2);
        var intFull = IntBits.Field.ofRange(0, Integer.SIZE);
        IntBits.Field[] intFields = {intHigh, intEmpty, intOverlap, intHigh, intLow};
        var intShuffle = IntBits.Shuffle.concatFields(intFields);
        intFields[0] = intEmpty;
        assertEquals(0x3D6D, intShuffle.rearrange(0xD800_0003));
        assertEquals(0, IntBits.Shuffle.concatFields().rearrange(-1));
        assertEquals(Integer.MIN_VALUE, IntBits.Shuffle.concatFields(intFull).rearrange(Integer.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.concatFields(intFull, intLow));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.concatFields((IntBits.Field[]) null));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.concatFields(intFull, null));

        var longHigh = LongBits.Field.ofRange(60, 64);
        var longOverlap = LongBits.Field.ofRange(58, 62);
        var longEmpty = LongBits.Field.ofRange(Long.SIZE, Long.SIZE);
        var longLow = LongBits.Field.ofRange(0, 2);
        var longFull = LongBits.Field.ofRange(0, Long.SIZE);
        LongBits.Field[] longFields = {longHigh, longEmpty, longOverlap, longHigh, longLow};
        var longShuffle = LongBits.Shuffle.concatFields(longFields);
        longFields[0] = longEmpty;
        assertEquals(0x3D6DL, longShuffle.rearrange(0xD800_0000_0000_0003L));
        assertEquals(0L, LongBits.Shuffle.concatFields().rearrange(-1L));
        assertEquals(Long.MIN_VALUE, LongBits.Shuffle.concatFields(longFull).rearrange(Long.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.concatFields(longFull, longLow));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.concatFields((LongBits.Field[]) null));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.concatFields(longFull, null));
    }

    @Test
    void intShufflesHighToLow() {
        var high = IntBits.Field.ofRange(28, 32);
        var low = IntBits.Field.ofRange(0, 4);
        var empty = IntBits.Field.of(Integer.SIZE, 0);
        var full = IntBits.Field.of(0, Integer.SIZE);
        IntBits.Shuffle.Part[] parts = {
                IntBits.Shuffle.literal(0x1A, 4), high, IntBits.Shuffle.zeros(4),
                empty, high, IntBits.Shuffle.literal(-1, 0), low
        };
        var shuffle = IntBits.Shuffle.concatHighToLow(parts);
        parts[0] = low;
        assertEquals(0x000A_D0D3, shuffle.rearrange(0xD800_0003));
        assertThrows(IllegalStateException.class, shuffle::inverse);
        assertEquals(0, IntBits.Shuffle.concatHighToLow().rearrange(-1));
        assertEquals(Integer.MIN_VALUE, IntBits.Shuffle.concatHighToLow(full).rearrange(Integer.MIN_VALUE));
        assertEquals(-1, IntBits.Shuffle.concatHighToLow(IntBits.Shuffle.ones(Integer.SIZE)).rearrange(0));
        assertEquals(0, IntBits.Shuffle.concatHighToLow(IntBits.Shuffle.zeros(Integer.SIZE)).rearrange(-1));
        int literal = 0x89AB_CDEF;
        assertEquals(literal, IntBits.Shuffle.concatHighToLow(IntBits.Shuffle.literal(literal, Integer.SIZE))
                .rearrange(0));
    }

    @Test
    void longShufflesHighToLow() {
        var high = LongBits.Field.ofRange(60, 64);
        var low = LongBits.Field.ofRange(0, 4);
        var empty = LongBits.Field.of(Long.SIZE, 0);
        var full = LongBits.Field.of(0, Long.SIZE);
        LongBits.Shuffle.Part[] parts = {
                LongBits.Shuffle.literal(0x1A, 4), high, LongBits.Shuffle.zeros(4),
                empty, high, LongBits.Shuffle.literal(-1, 0), low
        };
        var shuffle = LongBits.Shuffle.concatHighToLow(parts);
        parts[0] = low;
        assertEquals(0x000A_D0D3L, shuffle.rearrange(0xD800_0000_0000_0003L));
        assertThrows(IllegalStateException.class, shuffle::inverse);
        assertEquals(0L, LongBits.Shuffle.concatHighToLow().rearrange(-1L));
        assertEquals(Long.MIN_VALUE, LongBits.Shuffle.concatHighToLow(full).rearrange(Long.MIN_VALUE));
        assertEquals(-1L, LongBits.Shuffle.concatHighToLow(LongBits.Shuffle.ones(Long.SIZE)).rearrange(0L));
        assertEquals(0L, LongBits.Shuffle.concatHighToLow(LongBits.Shuffle.zeros(Long.SIZE)).rearrange(-1L));
        long literal = 0x89AB_CDEF_0123_4567L;
        assertEquals(literal, LongBits.Shuffle.concatHighToLow(LongBits.Shuffle.literal(literal, Long.SIZE))
                .rearrange(0L));
        assertEquals(0x8000_0000_7FFF_FFFFL, LongBits.Shuffle.concatHighToLow(
                LongBits.Shuffle.literal(1L << 32, 33), LongBits.Field.of(33, 31)).rearrange(-1L));
    }

    @Test
    void repeatToWidth() {
        var intField = IntBits.Field.endingAt(Integer.SIZE, 4);
        var longField = LongBits.Field.endingAt(Long.SIZE, 4);
        long repeated = 0xBBBB_BBBB_BBBB_BBBBL;
        for (int width = 0; width <= Long.SIZE; width++) {
            long expected = width == 0 ? 0 : repeated >>> (Long.SIZE - width);
            var longPart = LongBits.Shuffle.repeatToWidth(longField, width);
            assertEquals(width, longPart.width());
            assertEquals(expected, LongBits.Shuffle.concatHighToLow(longPart).rearrange(0xB000_0000_0000_0001L));
            if (width <= Integer.SIZE) {
                var intPart = IntBits.Shuffle.repeatToWidth(intField, width);
                assertEquals(width, intPart.width());
                assertEquals((int) expected, IntBits.Shuffle.concatHighToLow(intPart).rearrange(0xB000_0001));
            }
        }

        // Concatenate 1, the three bits 101 repeated to eight bits, and 00.
        var intPart = IntBits.Shuffle.repeatToWidth(IntBits.Field.of(7, 3), 8);
        var longPart = LongBits.Shuffle.repeatToWidth(LongBits.Field.of(39, 3), 8);
        assertEquals(0b1_10110110_00, IntBits.Shuffle.concatHighToLow(
                IntBits.Shuffle.ones(1), intPart, IntBits.Shuffle.zeros(2)).rearrange(0b101 << 7));
        assertEquals(0b1_10110110_00L, LongBits.Shuffle.concatHighToLow(
                LongBits.Shuffle.ones(1), longPart, LongBits.Shuffle.zeros(2)).rearrange(0b101L << 39));

        var intEmpty = IntBits.Shuffle.repeatToWidth(IntBits.Field.of(Integer.SIZE, 0), 0);
        var longEmpty = LongBits.Shuffle.repeatToWidth(LongBits.Field.of(Long.SIZE, 0), 0);
        assertEquals(0, IntBits.Shuffle.concatHighToLow(intEmpty).rearrange(-1));
        assertEquals(0L, LongBits.Shuffle.concatHighToLow(longEmpty).rearrange(-1L));
    }

    @Test
    void invalidRepeatToWidth() {
        var intBit = IntBits.Field.of(0, 1);
        var longBit = LongBits.Field.of(0, 1);
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.repeatToWidth(null, 0));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.repeatToWidth(null, 0));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.repeatToWidth(IntBits.Field.of(0, 0), 1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.repeatToWidth(LongBits.Field.of(0, 0), 1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.repeatToWidth(intBit, -1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.repeatToWidth(longBit, -1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.repeatToWidth(intBit, Integer.SIZE + 1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.repeatToWidth(longBit, Long.SIZE + 1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.concatHighToLow(
                IntBits.Shuffle.repeatToWidth(intBit, Integer.SIZE), intBit));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.concatHighToLow(
                LongBits.Shuffle.repeatToWidth(longBit, Long.SIZE), longBit));
    }

    @Test
    void invalidHighToLowShuffles() {
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.literal(0, -1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ones(Integer.SIZE + 1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.zeros(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.concatHighToLow(
                IntBits.Field.of(0, Integer.SIZE), IntBits.Shuffle.ones(1)));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.concatHighToLow((IntBits.Shuffle.Part[]) null));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.concatHighToLow(IntBits.Shuffle.zeros(0), null));

        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.literal(0, -1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ones(Long.SIZE + 1));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.zeros(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.concatHighToLow(
                LongBits.Shuffle.zeros(1), LongBits.Field.of(0, Long.SIZE)));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.concatHighToLow((LongBits.Shuffle.Part[]) null));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.concatHighToLow(LongBits.Shuffle.zeros(0), null));
    }

    @Test
    void invalidShuffles() {
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.ofBits((int[]) null));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.ofBytes((int[]) null));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBits(new int[Integer.SIZE - 1]));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBits(new int[Integer.SIZE + 1]));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBytes(new int[Integer.BYTES - 1]));
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBytes(new int[Integer.BYTES + 1]));
        int[] intBits = new int[Integer.SIZE];
        int[] intBytes = new int[Integer.BYTES];
        for (int source : new int[] {-3, Integer.SIZE, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            intBits[0] = source;
            intBytes[0] = source;
            assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBits(intBits));
            assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBytes(intBytes));
        }
        intBytes[0] = Integer.BYTES;
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.ofBytes(intBytes));

        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.ofBits((int[]) null));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.ofBytes((int[]) null));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBits(new int[Long.SIZE - 1]));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBits(new int[Long.SIZE + 1]));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBytes(new int[Long.BYTES - 1]));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBytes(new int[Long.BYTES + 1]));
        int[] longBits = new int[Long.SIZE];
        int[] longBytes = new int[Long.BYTES];
        for (int source : new int[] {-3, Long.SIZE, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            longBits[0] = source;
            longBytes[0] = source;
            assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBits(longBits));
            assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBytes(longBytes));
        }
        longBytes[0] = Long.BYTES;
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.ofBytes(longBytes));
    }

    private static void checkIntSelection(int mask, int word, int value) {
        checkIntSelection(IntBits.Selection.ofMask(mask), mask, word, value);
    }

    private static void checkIntSelection(IntBits.Selection selection, int mask, int word, int value) {
        assertEquals(Integer.compress(word, mask), selection.compress(word));
        assertEquals(Integer.expand(value, mask), selection.expand(value));
        assertEquals((word & ~mask) | Integer.expand(value, mask), selection.replace(word, value));
        assertEquals(word ^ ((word ^ value) & mask), selection.blend(word, value));
    }

    private static void checkLongSelection(long mask, long word, long value) {
        checkLongSelection(LongBits.Selection.ofMask(mask), mask, word, value);
    }

    private static void checkLongSelection(LongBits.Selection selection, long mask, long word, long value) {
        assertEquals(Long.compress(word, mask), selection.compress(word));
        assertEquals(Long.expand(value, mask), selection.expand(value));
        assertEquals((word & ~mask) | Long.expand(value, mask), selection.replace(word, value));
        assertEquals(word ^ ((word ^ value) & mask), selection.blend(word, value));
    }

    private static List<IndexLayout> indexedLayouts(int size) {
        var layouts = new ArrayList<>(List.of(
                new IndexLayout(18, 6, -6, 4),
                new IndexLayout(2, 5, 3, 4),  // Overlapping fields
                new IndexLayout(0, 1, 1, size),
                new IndexLayout(size - 1, 1, -1, size),
                new IndexLayout(size, 0, -1, size + 1),
                new IndexLayout(3, 5, 0, 3),
                new IndexLayout(0, size, Integer.MIN_VALUE, 1)));
        var random = new SplittableRandom(0xF1E1D);
        for (int i = 0; i < 100; i++) {
            int width = random.nextInt(size + 1);
            int first = random.nextInt(size - width + 1);
            int stride = random.nextInt(-8, 9);
            int distance = stride < 0 ? first : size - width - first;
            int maxCount = stride == 0 ? 4 : distance / Math.abs(stride) + 1;
            layouts.add(new IndexLayout(first, width, stride, random.nextInt(1, maxCount + 1)));
        }
        return layouts;
    }

    private static IndexLayout[] invalidIndexedLayouts(int size) {
        return new IndexLayout[] {
                new IndexLayout(-1, 0, 1, 1),
                new IndexLayout(0, -1, 1, 1),
                new IndexLayout(0, size + 1, 1, 1),
                new IndexLayout(size + 1, 0, 1, 1),
                new IndexLayout(0, 1, 1, 0),
                new IndexLayout(0, 1, 1, -1),
                new IndexLayout(size - 1, 1, 1, 2),
                new IndexLayout(0, 1, -1, 2),
                new IndexLayout(2, 1, Integer.MAX_VALUE, 3),
                new IndexLayout(0, 1, Integer.MIN_VALUE, 3)
        };
    }

    private static long fieldMask(int offset, int width) {
        long mask = 0;
        for (int bit = offset; bit < offset + width; bit++) {
            mask |= 1L << bit;
        }
        return mask;
    }

    private static long signExtend(long extracted, int width) {
        if (width == 0 || width == Long.SIZE || (extracted & (1L << (width - 1))) == 0) {
            return extracted;
        }
        return extracted - (1L << width);
    }

    private record IndexLayout(int first, int width, int stride, int count) {
        int offset(int index) {
            return Math.toIntExact(first + (long) index * stride);
        }
    }
}
