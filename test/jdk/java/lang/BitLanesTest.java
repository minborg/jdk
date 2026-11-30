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
 * @summary Dense int and long lanes, exact comparison masks, and first matching lane
 * @run junit BitLanesTest
 */

import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BitLanesTest {
    @Test
    void invalidWidths() {
        for (int w : new int[]{Integer.MIN_VALUE, -1, 0, 3, 5, 31, 33, 63, 65, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> IntBits.Lanes.ofWidth(w));
            assertThrows(IllegalArgumentException.class, () -> LongBits.Lanes.ofWidth(w));
        }
        assertThrows(IllegalArgumentException.class, () -> IntBits.Lanes.ofWidth(64));
    }

    @Test
    void masksAgainstScalarOracle() {
        var random = new Random(0x5eed);
        for (int width = 1; width <= Long.SIZE; width *= 2) {
            var longs = LongBits.Lanes.ofWidth(width);
            var ints = width <= Integer.SIZE ? IntBits.Lanes.ofWidth(width) : null;
            long valueMask = -1L >>> (Long.SIZE - width);
            for (int i = 0; i < 256; i++) {
                long word = random.nextLong();
                long value = random.nextLong();
                // Force some equal lanes even at widths where random matches are rare.
                int selectedLane = random.nextInt(Long.SIZE / width);
                long shiftMask = valueMask << (selectedLane * width);
                long second = (random.nextLong() & ~shiftMask) | (word & shiftMask);
                if ((i & 1) == 0) {
                    value = (value & ~valueMask) | ((word >>> (selectedLane * width)) & valueMask);
                }
                long equal = 0, different = 0;
                for (int lane = 0; lane < Long.SIZE / width; lane++) {
                    int shift = lane * width;
                    long bits = (word >>> shift) & valueMask;
                    if (bits == (value & valueMask)) {
                        equal |= 1L << lane;
                    }
                    if (bits != ((second >>> shift) & valueMask)) {
                        different |= 1L << lane;
                    }
                }
                assertEquals(equal, longs.equalToMask(word, value));
                assertEquals(different, longs.differentMask(word, second));
                assertEquals(firstSet(equal, Long.SIZE / width), longs.firstTrue(equal));
                if (ints != null) {
                    int count = Integer.SIZE / width;
                    int mask = -1 >>> (Integer.SIZE - count);
                    assertEquals((int) equal & mask, ints.equalToMask((int) word, (int) value));
                    assertEquals((int) different & mask, ints.differentMask((int) word, (int) second));
                    assertEquals(firstSet(equal, count), ints.firstTrue((int) equal));
                }
            }
        }
    }

    private static int firstSet(long mask, int count) {
        for (int i = 0; i < count; i++) {
            if ((mask & (1L << i)) != 0) {
                return i;
            }
        }
        return count;
    }

    @Test
    void neighboursAndSignBits() {
        var ints = IntBits.Lanes.ofWidth(8);
        var longs = LongBits.Lanes.ofWidth(8);
        // A zero next to 0x01 can borrow into its neighbour in an inexact zero test.
        assertEquals(0b0101, ints.equalToMask(0x0100_0100, 0));
        assertEquals(0x24L, longs.equalToMask(0x1122_0033_4400_5566L, 0));
        assertEquals(0b1010, ints.equalToMask(0xff80_ff00, -1));
        assertEquals(0xffL, longs.equalToMask(0x8080_8080_8080_8080L, 0x180L));
        assertEquals(0b1001, ints.differentMask(0x8001_0100, 0x0001_0180));
        assertEquals(0x81L, longs.differentMask(0x8000_0000_0000_0080L, 0));
    }

    @Test
    void allLaneIndicesAndEmptyMasks() {
        for (int width = 1; width <= Long.SIZE; width *= 2) {
            var longs = LongBits.Lanes.ofWidth(width);
            int count = Long.SIZE / width;
            long valid = -1L >>> (Long.SIZE - count);
            assertEquals(valid, longs.equalToMask(-1, -1));
            assertEquals(0L, longs.differentMask(-1, -1));
            assertEquals(count, longs.firstTrue(0));
            assertEquals(count, longs.firstTrue(~valid));
            for (int bit = 0; bit < count; bit++) {
                assertEquals(bit, longs.firstTrue(-1L << bit));
                assertEquals(1L << bit, longs.differentMask(0, 1L << (bit * width)));
            }
            if (width <= Integer.SIZE) {
                var ints = IntBits.Lanes.ofWidth(width);
                int intCount = Integer.SIZE / width;
                int intValid = -1 >>> (Integer.SIZE - intCount);
                assertEquals(intValid, ints.equalToMask(-1, -1));
                assertEquals(0, ints.differentMask(-1, -1));
                assertEquals(intCount, ints.firstTrue(0));
                assertEquals(intCount, ints.firstTrue(~intValid));
                for (int bit = 0; bit < intCount; bit++) {
                    assertEquals(bit, ints.firstTrue(-1 << bit));
                    assertEquals(1 << bit, ints.differentMask(0, 1 << (bit * width)));
                }
            }
        }
    }

    @Test
    void verilog() {
        BitRecipe halves = IntBits.Lanes.ofWidth(16);
        assertEquals("{30'b0, (word[31:16] == value[15:0]), (word[15:0] == value[15:0])}",
                halves.toVerilogExpression("equalToMask"));
        assertEquals("{30'b0, (a[31:16] != b[31:16]), (a[15:0] != b[15:0])}",
                halves.toVerilogExpression("differentMask", "a", "b"));
        assertEquals("(m[0] ? 32'd0 : (m[1] ? 32'd1 : 32'd2))", halves.toVerilogExpression("firstTrue", "m"));
        var full = LongBits.Lanes.ofWidth(64);
        assertEquals("{63'b0, (x == value)}", full.toVerilogExpression("equalToMask", "x"));
        assertEquals("(mask[0] ? 32'd0 : 32'd1)", full.toVerilogExpression("firstTrue"));
        assertThrows(IllegalArgumentException.class, () -> full.toVerilogExpression("firstTrue", "a", "b"));
        assertThrows(IllegalArgumentException.class, () -> halves.toVerilogExpression("width"));
    }
}
