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
 * @summary Bind bit fields and directional codecs to foreign memory layouts
 * @run junit TestBitAccess
 */

import java.lang.foreign.Arena;
import java.lang.foreign.BitAccess;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import static java.lang.foreign.ValueLayout.*;
import static org.junit.jupiter.api.Assertions.*;

class TestBitAccess {
    private static final IntBits.Shuffle ID = IntBits.Shuffle.identity();
    private static final LongBits.Shuffle LONG_ID = LongBits.Shuffle.identity();

    @Test
    void redField() {
        for (var order : List.of(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
            var layout = JAVA_SHORT_UNALIGNED.withOrder(order);
            var red = BitAccess.field(layout, IntBits.Field.of(11, 5));
            byte[] bytes = {0x55, 0, 0, 0x66};
            var segment = MemorySegment.ofArray(bytes);
            segment.set(layout, 1, (short) 0xF81F);
            assertEquals(31, red.get(segment, 1));
            red.set(segment, 1, 0x31); // Only the low five bits are written.
            assertEquals(layout, red.layout());
            assertEquals((short) 0x881F, segment.get(layout, 1));
            byte[] expected = order == ByteOrder.BIG_ENDIAN
                    ? new byte[] {0x55, (byte) 0x88, 0x1F, 0x66}
                    : new byte[] {0x55, 0x1F, (byte) 0x88, 0x66};
            assertArrayEquals(expected, bytes);
        }
    }

    @Test
    void rgb565Codec() {
        var widen = IntBits.Shuffle.fromVerilogExpression(
                "{8'hff, p[15:11], p[15:13], p[10:5], p[10:9], p[4:0], p[4:2]}");
        var pack = IntBits.Selection.ofMask(0x00F8_FCF8).compressor();
        var layout = JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
        var codec = BitAccess.codec(layout, widen, pack);
        byte[] bytes = {0x55, 0x66, 0, 0};
        var segment = MemorySegment.ofArray(bytes);
        codec.setAtIndex(segment, 1, 0x8012_3456);
        assertArrayEquals(new byte[] {0x55, 0x66, 0x11, (byte) 0xAA}, bytes);
        assertEquals(0xFF10_3452, codec.get(segment, 2));

        for (int pixel = 0; pixel <= 0xFFFF; pixel++) {
            segment.set(layout, 2, (short) pixel);
            codec.set(segment, 2, codec.getAtIndex(segment, 1));
            assertEquals(pixel, Short.toUnsignedInt(segment.get(layout, 2)));
        }
    }

    @Test
    void storageWidths() {
        try (var arena = Arena.ofConfined()) {
            var segment = arena.allocate(16, 8);
            for (var layout : List.<ValueLayout>of(JAVA_BYTE, JAVA_SHORT, JAVA_CHAR, JAVA_INT, JAVA_LONG,
                    JAVA_SHORT.withSignedness(false), JAVA_INT.withSignedness(false))) {
                int bits = Math.toIntExact(layout.byteSize() * Byte.SIZE);
                long mask = -1L >>> (Long.SIZE - bits);
                var codec = BitAccess.codec(layout, LONG_ID, LONG_ID);
                var full = BitAccess.field(layout, LongBits.Field.of(0, bits));
                var sign = BitAccess.field(layout, LongBits.Field.of(bits - 1, 1));

                segment.fill((byte) 0);
                codec.setAtIndex(segment, 1, -1L);
                assertEquals(mask, codec.get(segment, layout.byteSize()));
                assertEquals(0L, codec.getAtIndex(segment, 0));
                assertEquals(mask, full.getAtIndex(segment, 1));
                assertEquals(1L, sign.getAtIndex(segment, 1));
                sign.setAtIndex(segment, 1, 0);
                assertEquals(mask >>> 1, full.getAtIndex(segment, 1));

                if (bits <= Integer.SIZE) {
                    var ints = BitAccess.codec(layout, ID, ID);
                    ints.setAtIndex(segment, 0, -1);
                    assertEquals((int) mask, ints.getAtIndex(segment, 0));
                }
            }
        }
    }

    @Test
    void longCodecAndEmptyField() {
        var layout = JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
        var codec = BitAccess.codec(layout, LongBits.Shuffle.reverseBytes(), LONG_ID);
        var segment = MemorySegment.ofArray(new byte[9]);
        long word = 0xFEDC_BA98_7654_3210L;
        codec.set(segment, 1, word);
        assertEquals((byte) 0x10, segment.get(JAVA_BYTE, 1));
        assertEquals(Long.reverseBytes(word), codec.get(segment, 1));

        var empty = BitAccess.field(layout, LongBits.Field.of(Long.SIZE, 0));
        assertEquals(0L, empty.get(segment, 1));
        empty.set(segment, 1, -1L);
        assertEquals(word, segment.get(layout, 1));
        assertThrows(IllegalArgumentException.class, () -> empty.set(segment.asReadOnly(), 1, 0L));
    }

    @Test
    void invalidBindings() {
        var f = IntBits.Field.of(7, 2);
        var lf = LongBits.Field.of(32, 1);
        assertThrows(IllegalArgumentException.class, () -> BitAccess.field(JAVA_BYTE, f));
        assertThrows(IllegalArgumentException.class, () -> BitAccess.field(JAVA_INT, lf));
        assertThrows(IllegalArgumentException.class, () -> BitAccess.field(JAVA_BYTE, IntBits.Field.of(9, 0)));
        assertThrows(IllegalArgumentException.class, () -> BitAccess.field(JAVA_LONG, f));
        assertThrows(IllegalArgumentException.class, () -> BitAccess.codec(JAVA_LONG, ID, ID));
        for (var layout : List.<ValueLayout>of(JAVA_BOOLEAN, JAVA_FLOAT, JAVA_DOUBLE, ADDRESS)) {
            assertThrows(IllegalArgumentException.class, () -> BitAccess.field(layout, f));
            assertThrows(IllegalArgumentException.class, () -> BitAccess.codec(layout, LONG_ID, LONG_ID));
        }
        assertThrows(NullPointerException.class, () -> BitAccess.field(null, f));
        assertThrows(NullPointerException.class, () -> BitAccess.field(JAVA_SHORT, (IntBits.Field) null));
        assertThrows(NullPointerException.class, () -> BitAccess.codec(JAVA_INT, null, ID));
        assertThrows(NullPointerException.class, () -> BitAccess.codec(JAVA_LONG, LONG_ID, null));
    }

    @Test
    void segmentChecks() {
        var field = BitAccess.field(JAVA_INT, IntBits.Field.of(8, 8));
        var codec = BitAccess.codec(JAVA_LONG, LONG_ID, LONG_ID);
        MemorySegment segment;
        try (var arena = Arena.ofConfined()) {
            segment = arena.allocate(9, 8);
            assertThrows(IllegalArgumentException.class, () -> field.get(segment, 1));
            assertThrows(IllegalArgumentException.class, () -> codec.set(segment, 1, 0L));
            assertThrows(IndexOutOfBoundsException.class, () -> field.get(segment, -4));
            assertThrows(IndexOutOfBoundsException.class, () -> codec.get(segment, 8));
            for (long index : new long[] {-1, 2, 1L << 62, Long.MIN_VALUE, Long.MAX_VALUE}) {
                assertThrows(IndexOutOfBoundsException.class, () -> field.setAtIndex(segment, index, 0));
                assertThrows(IndexOutOfBoundsException.class, () -> codec.getAtIndex(segment, index));
            }
            var overAligned = BitAccess.codec(JAVA_INT.withByteAlignment(8), ID, ID);
            overAligned.set(segment, 0, 42);
            assertEquals(42, overAligned.get(segment, 0));
            assertThrows(IllegalArgumentException.class, () -> overAligned.getAtIndex(segment, 0));
            assertThrows(IllegalArgumentException.class, () -> codec.setAtIndex(segment.asReadOnly(), 0, 0L));
            CompletableFuture.runAsync(() ->
                    assertThrows(WrongThreadException.class, () -> field.get(segment, 0))).join();
        }
        assertThrows(IllegalStateException.class, () -> field.getAtIndex(segment, 0));
        assertThrows(IllegalStateException.class, () -> codec.set(segment, 0, 0L));
    }
}
