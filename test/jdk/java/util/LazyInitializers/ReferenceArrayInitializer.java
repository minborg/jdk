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
 * @summary Instance array initializers enforce runtime storage constraints and publish one winner per element
 * @enablePreview
 * @modules java.base/jdk.internal.value
 * @run junit ReferenceArrayInitializer
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.util.LazyInitializers;
import java.util.LazyInitializers.OfArray;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import jdk.internal.value.ValueClass;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ReferenceArrayInitializer {
    record Holder(@ReflectiveAccessOnly(Scope.ELEMENTS) Object[] entries) {}

    record AccessorOnly(Object[] entries) {
        @Override
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        public Object[] entries() { return entries; }
    }

    value record Tag(int value) {}

    private static <C> OfArray<Holder, C, Object> initializer(
            Class<C> context, OfArray.Computer<Holder, C, Object> computer) {
        return LazyInitializers.ofArrayField(Holder.class, Object.class, "entries", context, computer);
    }

    @Test
    void arrayFieldFactoryRequiresTheBackingFieldToReserveElements() throws ReflectiveOperationException {
        assertEquals(Scope.ELEMENTS, AccessorOnly.class.getDeclaredMethod("entries")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertNull(AccessorOnly.class.getDeclaredField("entries").getDeclaredAnnotation(ReflectiveAccessOnly.class));
        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayField(
                AccessorOnly.class, Object.class, "entries", Void.class, (_, _, _) -> "value"));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void checksBeforeReadingOrComputing() {
        OfArray raw = initializer(String.class, (_, _, value) -> value);
        var receiver = new Holder(new String[] { "installed", null });
        assertThrows(NullPointerException.class, () -> raw.get(null, 0));
        assertThrows(ClassCastException.class, () -> raw.get(new Object(), 0));
        assertThrows(NullPointerException.class, () -> raw.get(new Holder(null), 0));
        assertThrows(IndexOutOfBoundsException.class, () -> raw.get(receiver, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> raw.getOrCompute(receiver, 2, 1));
        assertEquals("installed", raw.getOrComputeSerialized(null, receiver, 0, 1));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(receiver, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> raw.getOrCompute(receiver, 1, null));
        assertTrue(raw.get(receiver, 1).isEmpty());
        assertEquals("retry", raw.getOrComputeSerialized(this, receiver, 1, "retry"));
        assertEquals("retry", raw.get(receiver, 1).orElseThrow());
    }

    @Test
    void checksRuntimeComponentBeforeInstalling() {
        var receiver = new Holder(new String[1][]);
        var init = initializer(Object.class, (_, _, value) -> value);
        assertThrows(ArrayStoreException.class, () -> init.getOrCompute(receiver, 0, new Object[1]));
        assertTrue(init.get(receiver, 0).isEmpty());
        var row = new String[] { "OK" };
        assertSame(row, init.getOrCompute(receiver, 0, row));
        assertSame(row, init.get(receiver, 0).orElseThrow());
    }

    @Test
    void nullRestrictedArraysAreRejectedEvenOnHits() {
        var init = initializer(Void.class, (_, _, _) -> fail("unexpected computation"));
        var receiver = new Holder(ValueClass.newNullRestrictedAtomicArray(Tag.class, 1, new Tag(9)));
        assertThrows(IllegalArgumentException.class, () -> init.get(receiver, 0));
        assertThrows(IllegalArgumentException.class, () -> init.getOrCompute(receiver, 0, null));
    }

    @Test
    void aliasesPublishOneWinner() throws Exception {
        checkRace(new Object[1], new Object(), new Object());
        checkRace(ValueClass.newNullableAtomicArray(Tag.class, 2), new Tag(11), new Tag(22));
    }

    private static void checkRace(Object[] array, Object a, Object b) throws Exception {
        var computing = new CountDownLatch(2);
        OfArray.Computer<Holder, Object, Object> computer = (_, _, value) -> {
            computing.countDown();
            try {
                assertTrue(computing.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                throw new AssertionError(ex);
            }
            return value;
        };
        var first = initializer(Object.class, computer);
        var second = initializer(Object.class, computer);
        var left = new Holder(array);
        var right = new Holder(array);
        int index = array.length - 1;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var f = pool.submit(() -> first.getOrCompute(left, index, a));
            var g = pool.submit(() -> second.getOrCompute(right, index, b));
            Object winner = f.get();
            assertTrue(winner == a || winner == b);
            assertSame(winner, g.get());
            assertSame(winner, second.get(right, index).orElseThrow());
        }
    }
}
