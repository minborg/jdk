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
 * @summary Ordered and atomic views of bit fields and codecs in memory segments
 * @run junit TestBitAccessVarHandle
 * @run junit/othervm -Djava.lang.invoke.VarHandle.VAR_HANDLE_GUARDS=false
 *      -Djava.lang.invoke.VarHandle.VAR_HANDLE_IDENTITY_ADAPT=true TestBitAccessVarHandle
 */

import java.lang.foreign.Arena;
import java.lang.foreign.BitAccess;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.nio.ByteOrder;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

import static java.lang.foreign.ValueLayout.*;
import static java.lang.invoke.VarHandle.AccessMode.*;
import static org.junit.jupiter.api.Assertions.*;

class TestBitAccessVarHandle {
    private static final EnumSet<AccessMode> PLAIN = EnumSet.of(GET, SET);
    private static final EnumSet<AccessMode> READS = EnumSet.of(GET_OPAQUE, GET_ACQUIRE, GET_VOLATILE);
    private static final EnumSet<AccessMode> WRITES = EnumSet.of(SET_OPAQUE, SET_RELEASE, SET_VOLATILE);
    private static final EnumSet<AccessMode> CAS = EnumSet.of(COMPARE_AND_SET, COMPARE_AND_EXCHANGE,
            COMPARE_AND_EXCHANGE_ACQUIRE, COMPARE_AND_EXCHANGE_RELEASE, WEAK_COMPARE_AND_SET,
            WEAK_COMPARE_AND_SET_PLAIN, WEAK_COMPARE_AND_SET_ACQUIRE, WEAK_COMPARE_AND_SET_RELEASE);

    @SafeVarargs
    private static void modes(VarHandle handle, Class<?> type, EnumSet<AccessMode>... groups) {
        var expected = EnumSet.copyOf(PLAIN);
        for (var group : groups) {
            expected.addAll(group);
        }
        assertEquals(type, handle.varType());
        assertEquals(List.of(MemorySegment.class, long.class), handle.coordinateTypes());
        for (var mode : AccessMode.values()) {
            assertEquals(expected.contains(mode), handle.isAccessModeSupported(mode), mode::name);
            assertEquals(handle.accessModeType(mode), handle.toMethodHandle(mode).type());
        }
    }

    @Test
    void supportedModes() {
        var field = IntBits.Field.of(2, 3);
        var longField = LongBits.Field.of(2, 3);
        var id = IntBits.Shuffle.identity();
        var longId = LongBits.Shuffle.identity();
        modes(BitAccess.field(JAVA_INT, field).varHandle(), int.class, READS, WRITES, CAS);
        modes(BitAccess.field(JAVA_LONG, longField).varHandle(), long.class, READS, WRITES, CAS);
        modes(BitAccess.field(JAVA_INT, longField).varHandle(), long.class, READS, WRITES, CAS);
        modes(BitAccess.codec(JAVA_INT, id, id).varHandle(), int.class, READS, WRITES);
        modes(BitAccess.codec(JAVA_LONG, longId, longId).varHandle(), long.class, READS, WRITES);
        modes(BitAccess.field(JAVA_SHORT_UNALIGNED, field).varHandle(), int.class);
        modes(BitAccess.codec(JAVA_LONG_UNALIGNED, longId, longId).varHandle(), long.class);
        for (var layout : List.<ValueLayout>of(JAVA_BYTE, JAVA_SHORT, JAVA_CHAR)) {
            var full = IntBits.Field.of(0, (int) layout.byteSize() * Byte.SIZE);
            modes(BitAccess.field(layout, full).varHandle(), int.class, READS, WRITES);
            var partial = BitAccess.field(layout, field).varHandle();
            modes(partial, int.class, READS, layout.varHandle().isAccessModeSupported(COMPARE_AND_EXCHANGE)
                    ? WRITES : EnumSet.noneOf(AccessMode.class));
        }
    }

    @Test
    void unsupportedInvocations() {
        var bytes = MemorySegment.ofArray(new int[2]);
        var unaligned = BitAccess.field(JAVA_INT_UNALIGNED, IntBits.Field.of(1, 2)).varHandle();
        unaligned.set(bytes, 0L, 2);
        assertEquals(2, (int) unaligned.get(bytes, 0L));
        assertThrows(UnsupportedOperationException.class, () -> unaligned.getAcquire(bytes, 0L));
        assertThrows(UnsupportedOperationException.class, () -> unaligned.setVolatile(bytes, 0L, 1));
        var field = BitAccess.field(JAVA_INT, IntBits.Field.of(0, 8)).varHandle();
        assertThrows(UnsupportedOperationException.class, () -> field.getAndAdd(bytes, 0L, 1));
        assertThrows(UnsupportedOperationException.class, () -> field.getAndBitwiseOr(bytes, 0L, 1));

        var narrow = BitAccess.field(JAVA_SHORT, IntBits.Field.of(0, 3)).varHandle();
        assertThrows(UnsupportedOperationException.class, () -> narrow.compareAndSet(bytes, 0L, 0, 1));
        if (!JAVA_SHORT.varHandle().isAccessModeSupported(COMPARE_AND_EXCHANGE)) {
            assertThrows(UnsupportedOperationException.class, () -> narrow.setRelease(bytes, 0L, 1));
        }

        var id = IntBits.Shuffle.identity();
        var codec = BitAccess.codec(JAVA_INT, id, id).varHandle().withInvokeExactBehavior();
        assertThrows(UnsupportedOperationException.class, () -> {
            boolean ignored = (boolean) codec.compareAndSet(bytes, 0L, 0, 1);
        });
        var bound = MethodHandles.insertCoordinates(codec, 0, bytes);
        assertFalse(bound.isAccessModeSupported(COMPARE_AND_EXCHANGE));
        var exchange = bound.toMethodHandle(COMPARE_AND_EXCHANGE);
        assertThrows(UnsupportedOperationException.class, () -> {
            int ignored = (int) exchange.invokeExact(0L, 0, 1);
        });
    }

    @Test
    void compareLogicalValues() throws Throwable {
        try (var arena = Arena.ofConfined()) {
            MemorySegment s = arena.allocate(16, 8);
            for (var order : List.of(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
                var layout = JAVA_INT.withOrder(order);
                var h = BitAccess.field(layout, IntBits.Field.of(4, 3)).varHandle();
                s.set(layout, 0, 0x8ABCDEFA);
                assertFalse(h.compareAndSet(s, 0L, 15, 1)); // Expected values are never truncated.
                assertEquals(7, (int) h.compareAndExchangeAcquire(s, 0L, -1, 2));
                assertEquals(7, (int) h.compareAndExchangeRelease(s, 0L, 7, 10));
                assertEquals(0x8ABCDEAA, s.get(layout, 0));
                assertEquals(2, (int) h.compareAndExchange(s, 0L, 2, 1));
                for (var mode : List.of(WEAK_COMPARE_AND_SET_PLAIN, WEAK_COMPARE_AND_SET,
                        WEAK_COMPARE_AND_SET_ACQUIRE, WEAK_COMPARE_AND_SET_RELEASE)) {
                    var weak = h.toMethodHandle(mode);
                    while (!(boolean) weak.invokeExact(s, 0L, 1, 2)) {
                        Thread.onSpinWait();
                    }
                    h.setRelease(s, 0L, 1);
                }
                assertEquals(1, (int) h.withInvokeExactBehavior().getAcquire(s, 0L));
                var full = BitAccess.field(layout, IntBits.Field.of(0, 32)).varHandle();
                full.setOpaque(s, 0L, -1);
                assertTrue(full.compareAndSet(s, 0L, -1, Integer.MIN_VALUE));
                var wide = BitAccess.field(layout, LongBits.Field.of(0, 32)).varHandle();
                assertEquals(0x8000_0000L, (long) wide.compareAndExchange(s, 0L, 0x8000_0000L, 0xFFFF_FFFFL));
                assertFalse(wide.compareAndSet(s, 0L, -1L, 0L));
            }
            var empty = BitAccess.field(JAVA_LONG, LongBits.Field.of(64, 0)).varHandle();
            s.set(JAVA_LONG, 0, Long.MIN_VALUE);
            assertTrue(empty.compareAndSet(s, 0L, 0L, -1L));
            assertEquals(Long.MIN_VALUE, s.get(JAVA_LONG, 0));
            assertEquals(0L, (long) empty.compareAndExchange(s, 0L, -1L, 1L));
            assertThrows(IllegalArgumentException.class, () -> empty.compareAndSet(s.asReadOnly(), 0L, -1L, 0L));
            assertThrows(IllegalArgumentException.class, () -> empty.setRelease(s, 1L, 0L));
            assertThrows(IndexOutOfBoundsException.class, () -> empty.compareAndSet(s, 16L, 1L, 0L));
        }
    }

    @Test
    void orderedCodec() {
        var decode = IntBits.Shuffle.fromVerilogExpression(
                "{8'hff, p[15:11], p[15:13], p[10:5], p[10:9], p[4:0], p[4:2]}");
        var encode = IntBits.Selection.ofMask(0x00F8_FCF8).compressor();
        var h = BitAccess.codec(JAVA_SHORT, decode, encode).varHandle();
        var s = MemorySegment.ofArray(new short[2]);
        h.setRelease(s, 2L, 0x8012_3456);
        assertEquals((short) 0x11AA, s.get(JAVA_SHORT, 2));
        assertEquals(0xFF10_3452, (int) h.getAcquire(s, 2L));
        h.setOpaque(s, 0L, 0xFFFE_0000);
        assertEquals(0xFFFF_0000, (int) h.getOpaque(s, 0L));
        assertThrows(UnsupportedOperationException.class, () -> h.compareAndSet(s, 0L, 0xFFFE_0000, 0));
        var id = LongBits.Shuffle.identity();
        var wide = BitAccess.codec(JAVA_SHORT, id, id).varHandle();
        assertEquals(0xF800L, (long) wide.getVolatile(s, 0L));
        wide.setVolatile(s, 2L, -1L);
        assertEquals(0xFFFFL, (long) wide.getAcquire(s, 2L));
    }

    @Test
    void releasePublishesPayload() throws Exception {
        int entries = 1024;
        int stride = 2 * Integer.BYTES;
        var ready = BitAccess.field(JAVA_INT, IntBits.Field.of(7, 1)).varHandle();
        try (var arena = Arena.ofShared(); var pool = Executors.newSingleThreadExecutor()) {
            var segment = arena.allocate((long) entries * stride, Integer.BYTES);
            var writer = pool.submit(() -> {
                for (int i = 0; i < entries; i++) {
                    long offset = (long) i * stride;
                    segment.set(JAVA_INT, offset + Integer.BYTES, ~i);
                    ready.setRelease(segment, offset, 1);
                }
            });
            for (int i = 0; i < entries; i++) {
                long offset = (long) i * stride;
                while ((int) ready.getAcquire(segment, offset) == 0) {
                    if (writer.isDone()) {
                        writer.get(); // Propagate writer failures instead of spinning.
                        assertEquals(1, (int) ready.getAcquire(segment, offset));
                        break;
                    }
                    Thread.onSpinWait();
                }
                assertEquals(~i, segment.get(JAVA_INT, offset + Integer.BYTES));
            }
            writer.get();
        }
    }

    @Test
    void neighbouringFields() throws Exception {
        try (var arena = Arena.ofShared()) {
            MemorySegment s = arena.allocate(8, 8);
            var layout = JAVA_LONG.withOrder(ByteOrder.BIG_ENDIAN);
            var low = BitAccess.field(layout, LongBits.Field.of(0, 16)).varHandle();
            var high = BitAccess.field(layout, LongBits.Field.of(48, 16)).varHandle();
            s.set(layout, 0, 0x0000_CAFE_BABE_0000L);
            exerciseNeighbours(s, low, high);
            assertEquals(0x4000_CAFE_BABE_4000L, s.get(layout, 0));

            s.set(JAVA_INT, 0, 0);
            exerciseNeighbours(s, BitAccess.field(JAVA_INT, IntBits.Field.of(0, 16)).varHandle(),
                    BitAccess.field(JAVA_INT, IntBits.Field.of(16, 16)).varHandle());
            assertEquals(0x4000_4000, s.get(JAVA_INT, 0));
        }
    }

    private static void exerciseNeighbours(MemorySegment s, VarHandle low, VarHandle high) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> counter = () -> {
                start.await();
                for (int i = 1; i <= 0x4000; i++) {
                    assertTrue(low.compareAndSet(s, 0L, i - 1, i));
                }
                return null;
            };
            Callable<Void> writer = () -> {
                start.await();
                for (int i = 1; i <= 0x4000; i++) {
                    assertEquals(i - 1L, (long) high.getAcquire(s, 0L));
                    switch (i & 3) {
                        case 0 -> high.setRelease(s, 0L, i);
                        case 1 -> high.setOpaque(s, 0L, i);
                        case 2 -> high.setVolatile(s, 0L, i);
                        case 3 -> assertTrue(high.compareAndSet(s, 0L, i - 1, i));
                    }
                }
                return null;
            };
            var a = pool.submit(counter);
            var b = pool.submit(writer);
            a.get();
            b.get();
        }
    }
}
