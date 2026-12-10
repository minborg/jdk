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
 * @summary Bind an element formula to managed array storage and publish one value per element
 * @enablePreview
 * @run junit BoundArrayElements
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.lang.reflect.Array;
import java.util.LazyInitializers;
import java.util.LazyInitializers.ArrayElements;
import java.util.LazyInitializers.ElementComputer;
import java.util.LazyInitializers.OfArray;
import java.util.LazyInitializers.OfScalar;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoundArrayElements {
    static class Cache {
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) boolean[] booleans;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) byte[] bytes;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) char[] chars;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) short[] shorts;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) int[] ints;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) long[] longs;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) float[] floats;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) double[] doubles;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) String[] strings;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) String[][] matrix;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) Object[] objects;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) String invalid;
        @ReflectiveAccessOnly String[] fieldOnly;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) final int[] finalFieldAndElements = new int[1];
        @ReflectiveAccessOnly Cache child;
        @ReflectiveAccessOnly(Scope.ELEMENTS) final int[] fixed = new int[2];
    }

    private static <A> OfScalar<Cache, Object, A> storage(Class<? super A> type, String field,
                                                           Supplier<? extends A> factory) {
        return LazyInitializers.ofField(Cache.class, type, field, Object.class, (_, _) -> factory.get());
    }

    @Test
    void declaredScopesAreVisibleAtRunTime() throws NoSuchFieldException {
        assertEquals(Scope.DECLARATION, Cache.class.getDeclaredField("fieldOnly")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertEquals(Scope.ELEMENTS, Cache.class.getDeclaredField("fixed")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertEquals(Scope.DECLARATION_AND_ELEMENTS, Cache.class.getDeclaredField("ints")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
    }

    @Test
    void allPrimitiveElements() {
        check(boolean[].class, Boolean.class, "booleans", false, true);
        check(byte[].class, byte.class, "bytes", (byte) 0, (byte) -7);
        check(char[].class, char.class, "chars", (char) 0, 'a');
        check(short[].class, Short.class, "shorts", (short) 0, (short) -3);
        check(int[].class, int.class, "ints", 0, 101);
        check(long[].class, long.class, "longs", 0L, 1L << 45);
        check(float[].class, Float.class, "floats", 0.0f, -0.0f);
        check(double[].class, double.class, "doubles", 0.0, -0.0);
        check(float[].class, float.class, "floats", 0.0f, Float.NaN);
        check(double[].class, Double.class, "doubles", 0.0, Double.NaN);
    }

    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise erased candidate and receiver checks.
    private static <A, E> void check(Class<A> arrayType, Class<E> element, String name, E zero, E value) {
        var calls = new AtomicInteger();
        var storage = storage(arrayType, name, () -> arrayType.cast(Array.newInstance(arrayType.componentType(), 3)));
        ArrayElements<A, E, E> formula = LazyInitializers.ofArrayElements(arrayType, element, Object.class,
                (_, candidate) -> {
                    calls.incrementAndGet();
                    return candidate;
                });
        var init = storage.andThen(formula);
        var cache = new Cache();
        assertTrue(init.get(cache, -1).isEmpty());
        assertTrue(storage.get(cache).isEmpty());
        assertThrows(IndexOutOfBoundsException.class, () -> init.getOrCompute(cache, 3, value));
        assertTrue(storage.get(cache).isPresent());
        assertThrows(IndexOutOfBoundsException.class, () -> init.get(cache, -1));
        assertEquals(0, calls.get());
        assertThrows(IllegalArgumentException.class, () -> init.getOrCompute(cache, 1, zero));
        assertThrows(NullPointerException.class, () -> init.getOrCompute(cache, 1));
        OfArray raw = init;
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(cache, 1, "wrong wrapper"));
        assertTrue(init.get(cache, 1).isEmpty());
        assertEquals(value, init.getOrComputeSerialized(cache, cache, 1, value));
        assertEquals(value, init.getOrComputeSerialized(null, cache, 1, null));
        assertEquals(Optional.of(value), init.get(cache, 1));
        assertTrue(init.get(cache, 0).isEmpty());
        assertEquals(4, calls.get());
    }

    @Test
    void longArrayRejectsIntegerCandidate() {
        var cache = new Cache();
        var storage = storage(long[].class, "longs", () -> new long[1]);
        ElementComputer<Object, Object> computer = (_, candidate) -> candidate;
        // Erase the result type so the Integer reaches the initializer's candidate check.
        @SuppressWarnings({"rawtypes", "unchecked"})
        ArrayElements<long[], Object, Long> elements = LazyInitializers.ofArrayElements(
                long[].class, long.class, Object.class, (ElementComputer) computer);
        var bound = storage.andThen(elements);
        assertThrows(ClassCastException.class, () -> bound.getOrCompute(cache, 0, Integer.valueOf(1)));
        assertTrue(bound.get(cache, 0).isEmpty());
        assertEquals(1L, bound.getOrCompute(cache, 0, Long.valueOf(1)));
    }

    @Test
    void fieldAndElementsSupportsBoundElementAccess() {
        var storage = storage(int[].class, "ints", () -> new int[1]);
        ArrayElements<int[], Number, Integer> elements = LazyInitializers.ofArrayElements(
                int[].class, int.class, Number.class, (i, n) -> i + n.intValue());
        OfArray<Cache, Integer, Number> bound = storage.andThen(elements);
        var cache = new Cache();
        assertEquals(1, bound.getOrCompute(cache, 0, 1));
        assertEquals(Optional.of(1), bound.get(cache, 0));

        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayField(
                Cache.class, int.class, "finalFieldAndElements", Void.class, (_, i, _) -> i + 1));
    }

    @Test
    void checksOwnershipAndTypeOfTerminalFieldAtBindTime() {
        ArrayElements<String[], Void, String> formula = LazyInitializers.ofArrayElements(
                String[].class, String.class, Void.class, (i, _) -> "value " + i);
        var cache = new Cache();
        var child = storage(Cache.class, "child", Cache::new);
        var allowed = storage(String[].class, "strings", () -> new String[1]);
        var fieldOnly = storage(String[].class, "fieldOnly", () -> fail("unexpected allocation"));
        // Type erasure and a supertype token can disguise the declared storage type.
        OfScalar<Cache, Object, String[]> widerField = storage(Object[].class, "objects", () -> new String[1]);
        assertThrows(IllegalArgumentException.class, () -> widerField.andThen(formula));
        assertThrows(IllegalArgumentException.class, () -> fieldOnly.andThen(formula));
        assertThrows(IllegalArgumentException.class, () -> child.andThen(fieldOnly).andThen(formula));
        assertThrows(NullPointerException.class, () -> allowed.andThen((ArrayElements<String[], Void, String>) null));
        assertThrows(IllegalArgumentException.class, () -> storage(String.class, "invalid", () -> "x"));
        var composed = child.andThen(allowed).andThen(formula);
        assertTrue(child.get(cache).isEmpty());
        assertTrue(composed.get(cache, 0).isEmpty());
        assertEquals("value 0", composed.getOrCompute(cache, 0));
        assertEquals(Optional.of("value 0"), composed.get(cache, 0));
    }

    @Test
    void objectArrayDescriptorBindsDirectlyToStringArrayStorage() {
        OfScalar<Cache, Object, String[]> strings = storage(String[].class, "strings", () -> new String[1]);
        ArrayElements<Object[], Object, Object> elements = LazyInitializers.ofArrayElements(
                Object[].class, Object.class, Object.class, (_, candidate) -> candidate);
        var bound = strings.andThen(elements);
        var cache = new Cache();
        assertThrows(ArrayStoreException.class, () -> bound.getOrCompute(cache, 0, 42));
        assertTrue(bound.get(cache, 0).isEmpty());
        assertEquals("ok", bound.getOrCompute(cache, 0, "ok"));
        assertEquals(Optional.of("ok"), bound.get(cache, 0));
    }

    @Test
    void declaredAndRuntimeArrayTypes() {
        ArrayElements<Object[], Object, Object> formula = LazyInitializers.ofArrayElements(
                Object[].class, Object.class, Object.class, (_, candidate) -> candidate);
        OfScalar<Cache, Object, Object[]> matrix = storage(Object[].class, "matrix", () -> new String[1][]);
        assertThrows(IllegalArgumentException.class, () -> matrix.andThen(formula));
        OfScalar<Cache, Object, Object[]> strings = storage(Object[].class, "strings", () -> new String[1]);
        var init = strings.andThen(formula);
        var cache = new Cache();
        assertThrows(ArrayStoreException.class, () -> init.getOrCompute(cache, 0, 42));
        assertEquals("ok", init.getOrCompute(cache, 0, "ok"));
        // Only the declared field type is restricted to one dimension.
        var objects = storage(Object[].class, "objects", () -> (Object[]) new String[1][]);
        var outer = objects.andThen(formula);
        String[] row = {"row"};
        assertSame(row, outer.getOrCompute(cache, 0, row));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void contextIsCheckedOnlyByStagesThatCompute() {
        var allocations = new AtomicInteger();
        var computations = new AtomicInteger();
        OfScalar<Cache, Object, String[]> storage = LazyInitializers.ofField(Cache.class,
                String[].class, "strings", Object.class, (_, context) -> {
                    assertNull(context);
                    allocations.incrementAndGet();
                    return new String[2];
                });
        ArrayElements<String[], String, String> elements = LazyInitializers.ofArrayElements(
                String[].class, String.class, String.class, (i, prefix) -> {
                    computations.incrementAndGet();
                    return prefix.concat(Integer.toString(i));
                });
        var bound = storage.andThen(elements);
        var cache = new Cache();
        assertThrows(NullPointerException.class, () -> bound.getOrCompute(cache, 0));
        assertTrue(storage.get(cache).isPresent());
        assertTrue(bound.get(cache, 0).isEmpty());
        OfArray raw = bound;
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(cache, 0, 7));
        assertEquals("Page 0", bound.getOrCompute(cache, 0, "Page "));
        assertEquals("Page 0", raw.getOrComputeSerialized(null, cache, 0, 7));
        assertEquals("Page 0", bound.getOrCompute(cache, 0));
        assertTrue(bound.get(cache, 1).isEmpty());
        assertEquals(1, allocations.get());
        assertEquals(2, computations.get());
    }

    @Test
    void validatesTokensAtCreation() {
        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayElements(
                int[].class, Long.class, Void.class, (i, _) -> (long) i));
        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayElements(
                Integer[][].class, Integer.class, Void.class, (i, _) -> i));
        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayElements(
                Object.class, Object.class, Void.class, (i, _) -> i));
        assertThrows(IllegalArgumentException.class, () -> LazyInitializers.ofArrayElements(
                int[].class, Integer.class, int.class, (i, _) -> i));
        assertThrows(NullPointerException.class, () -> LazyInitializers.ofArrayElements(
                int[].class, Integer.class, Void.class, null));
    }

    static boolean initialized;

    static class StaticCache {
        static { initialized = true; }
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) static int[] values;
    }

    @Test
    void bindingStaticStorageDefersClassInitialization() {
        OfScalar<Void, Object, int[]> storage = LazyInitializers.ofStaticField(StaticCache.class,
                int[].class, "values", Object.class, (_, _) -> new int[2]);
        ArrayElements<int[], Void, Integer> elements = LazyInitializers.ofArrayElements(
                int[].class, int.class, Void.class, (i, _) -> i + 1);
        var bound = storage.andThen(elements);
        assertFalse(initialized);
        assertTrue(bound.get(null, 0).isEmpty());
        assertTrue(initialized);
        assertEquals(2, bound.getOrCompute(null, 1));
    }

    @ReflectiveAccessOnly(Scope.ELEMENTS)
    private static final long[] directStatic = new long[1];

    @Test
    void directStaticPrimitiveArray() {
        OfArray<Void, Long, Long> init = LazyInitializers.ofStaticArrayField(
                BoundArrayElements.class, long.class, "directStatic", Long.class, (_, _, value) -> value);
        assertTrue(init.get(null, 0).isEmpty());
        assertEquals(1L << 47, init.getOrCompute(null, 0, 1L << 47));
        assertEquals(Optional.of(1L << 47), init.get(null, 0));
    }

    @Test
    void sharedPrimitiveArrayPublishesOneWinner() throws Exception {
        var cache = new Cache();
        var shared = cache.fixed;
        var storage = storage(int[].class, "ints", () -> shared);
        var computing = new CountDownLatch(2);
        OfArray<Cache, Integer, Integer> direct = LazyInitializers.ofArrayField(Cache.class, int.class,
                "fixed", Integer.class, (_, _, value) -> rendezvous(computing, value));
        ArrayElements<int[], Integer, Integer> elements = LazyInitializers.ofArrayElements(int[].class,
                int.class, Integer.class, (_, value) -> rendezvous(computing, value));
        var bound = storage.andThen(elements);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> bound.getOrCompute(cache, 1, 21));
            var b = pool.submit(() -> direct.getOrCompute(cache, 1, 42));
            int winner = a.get();
            assertTrue(winner == 21 || winner == 42);
            assertEquals(winner, b.get());
            assertEquals(Optional.of(winner), bound.get(cache, 1));
        }
    }

    private static int rendezvous(CountDownLatch latch, int value) {
        latch.countDown();
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
        return value;
    }
}
