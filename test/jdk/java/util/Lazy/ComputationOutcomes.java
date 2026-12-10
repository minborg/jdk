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
 * @summary Verify installed values and failed accesses under the lazy computation modes
 * @enablePreview
 * @library /test/lib
 * @run junit ComputationOutcomes
 */

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Lazy;
import java.util.Lazy.Mode;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComputationOutcomes {
    private static final long TIMEOUT = Utils.adjustTimeout(10_000);

    private final Object secondValue = new Object();
    private final Object firstValue = new Object();
    private final RuntimeException secondFailure = new IllegalArgumentException("second");
    private final RuntimeException firstFailure = new ArithmeticException("first");

    enum Candidate {
        VALUE, FAILURE;

        Object compute(Object value, RuntimeException failure) {
            if (this == FAILURE) {
                throw failure;
            }
            return value;
        }
    }

    @ParameterizedTest
    @CsvSource({"VALUE, FAILURE", "FAILURE, VALUE", "VALUE, VALUE", "FAILURE, FAILURE"})
    void publishingRace(Candidate firstCandidate, Candidate secondCandidate) throws Exception {
        var calls = new AtomicInteger();
        var firstEntered = new CompletableFuture<Void>();
        var releaseFirst = new CompletableFuture<Void>();
        var supplier = Lazy.ofSupplier(Mode.RACE_TO_PUBLISH, () -> {
            int call = calls.incrementAndGet();
            if (call == 1) {
                firstEntered.complete(null);
                releaseFirst.join();
                return firstCandidate.compute(firstValue, firstFailure);
            }
            return call == 2 ? secondCandidate.compute(secondValue, secondFailure) : secondValue;
        });

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> observe(supplier));
            try {
                firstEntered.get(TIMEOUT, MILLISECONDS);
                // The second access finishes while the first is still computing.
                var second = pool.submit(() -> observe(supplier));
                assertSame(secondCandidate == Candidate.VALUE ? secondValue : secondFailure,
                        second.get(TIMEOUT, MILLISECONDS));
            } finally {
                releaseFirst.complete(null);
            }
            Object published = secondCandidate == Candidate.VALUE ? secondValue : firstValue;
            assertSame(firstCandidate == Candidate.VALUE ? published : firstFailure,
                    first.get(TIMEOUT, MILLISECONDS));
        }
        boolean bothFailed = firstCandidate == Candidate.FAILURE && secondCandidate == Candidate.FAILURE;
        Object expected = secondCandidate == Candidate.VALUE || bothFailed ? secondValue : firstValue;
        assertSame(expected, supplier.get());
        assertSame(expected, supplier.get());
        assertEquals(bothFailed ? 3 : 2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mapEqualityPropagatesFailuresAndRetries(boolean failureInReceiver) {
        var calls = new AtomicInteger();
        var failure = new ClassCastException("from value computation");
        var keys = Set.of("key");
        var flaky = Lazy.ofMap(Mode.RACE_TO_PUBLISH, keys, _ -> switch (calls.incrementAndGet()) {
            case 1 -> throw failure;
            case 2 -> null;
            default -> 42;
        });
        var left = failureInReceiver ? flaky : Lazy.ofMap(keys, _ -> 42);
        var right = failureInReceiver ? Map.of("key", 42) : flaky;

        assertSame(failure, assertThrows(ClassCastException.class, () -> left.equals(right)));
        assertThrows(NullPointerException.class, () -> left.equals(right));
        assertTrue(left.equals(right));
        assertTrue(left.equals(right));
        assertEquals(3, calls.get());
    }

    @Test
    void mapEqualityRejectsIncompatibleLookupKey() {
        var lazy = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of("key"), _ -> 42);
        var other = new TreeMap<>(Map.of(1, 42));
        assertFalse(lazy.equals(other));
        assertFalse(lazy.equals(Collections.singletonMap(null, 42)));
        assertFalse(lazy.equals(Collections.singletonMap("key", null)));
    }

    @Test
    void mapEqualityChecksEveryReceiverKey() {
        var lazy = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of("a", "b"), _ -> 42);
        var other = new IdentityHashMap<String, Integer>();
        other.put("a", 42);
        other.put(new String("a"), 42);
        assertFalse(lazy.equals(other));
        var wrapped = Collections.unmodifiableMap(other);
        assertFalse(lazy.equals(wrapped));
        assertFalse(lazy.entrySet().equals(wrapped.entrySet()));
        other.clear();
        other.put("a", 42);
        other.put("b", 42);
        assertTrue(lazy.equals(wrapped));
    }

    @Test
    void mapEqualityPropagatesLazyKeyFailures() {
        var calls = new AtomicInteger();
        var first = new ClassCastException("from key computation");
        var second = new NullPointerException("from key computation");
        var key = Lazy.ofList(Mode.RACE_TO_PUBLISH, 1, _ -> switch (calls.incrementAndGet()) {
            case 1 -> throw first;
            case 2 -> throw second;
            default -> "key";
        });
        var left = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of(key), _ -> 42);
        var right = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of(List.of("key")), _ -> 42);

        assertEquals(0, calls.get());
        assertSame(first, assertThrows(ClassCastException.class, () -> left.equals(right)));
        assertSame(second, assertThrows(NullPointerException.class, () -> left.equals(right)));
        assertTrue(left.equals(right));
        assertTrue(right.equals(left));
        assertEquals(3, calls.get());
    }

    @Test
    void mapKeyComparisonCanHandleNestedFailure() {
        var calls = new AtomicInteger();
        var lazyKey = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of("inner"), _ -> {
            if (calls.incrementAndGet() == 1) {
                throw new ClassCastException("from inner value computation");
            }
            return 1;
        });
        var lazy = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of(lazyKey), _ -> 42);
        var other = Map.of(new HashMap<>(Map.of("inner", 1)), 42);

        // HashMap.equals handles the exception from reading the lazy key's value.
        assertFalse(lazy.equals(other));
        assertEquals(1, calls.get());
        assertTrue(lazy.equals(other));
        assertEquals(2, calls.get());
    }

    @Test
    void mapEqualityRetriesWithDifferentlyRepresentedStoredKeys() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException("from key computation");
        var lazyKey = Lazy.ofList(Mode.RACE_TO_PUBLISH, 1, _ -> {
            if (calls.incrementAndGet() == 1) {
                throw failure;
            }
            return "key";
        });
        var lazy = Lazy.ofMap(Mode.RACE_TO_PUBLISH, Set.of(lazyKey), _ -> 42);
        var sorted = new TreeMap<ArrayList<String>, Integer>((a, b) ->
                Arrays.compare(a.toArray(String[]::new), b.toArray(String[]::new)));
        sorted.put(new ArrayList<>(List.of("key")), 42);

        assertSame(failure, assertThrows(IllegalStateException.class, () -> lazy.equals(sorted)));
        assertTrue(lazy.equals(sorted));
        assertTrue(sorted.equals(lazy));
        assertEquals(2, calls.get());
    }

    @Test
    void mapEqualityWithValueComputingKeyLookup() {
        var calls = new AtomicInteger();
        var failure = new NullPointerException("from value computation");
        var keys = Set.of("key");
        var lazy = Lazy.ofMap(Mode.RACE_TO_PUBLISH, keys, _ -> {
            if (calls.incrementAndGet() == 1) throw failure;
            return 42;
        });
        var other = new AbstractMap<String, Integer>() {
            @Override public Set<Entry<String, Integer>> entrySet() { return lazy.entrySet(); }
            @Override public boolean containsKey(Object key) { return lazy.get(key) != null; }
        };
        var left = Lazy.ofMap(keys, _ -> 42);
        assertSame(failure, assertThrows(NullPointerException.class, () -> left.equals(other)));
        assertTrue(left.equals(other));
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"RACE_TO_PUBLISH", "SERIALIZED"})
    void supplierRetriesAfterNullResult(Mode mode) {
        var calls = new AtomicInteger();
        var value = new Object();
        var supplier = Lazy.ofSupplier(mode,
                () -> calls.incrementAndGet() == 1 ? null : value);

        assertThrows(NullPointerException.class, supplier::get);
        assertSame(value, supplier.get());
        assertSame(value, supplier.get());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"RACE_TO_PUBLISH", "SERIALIZED"})
    void supplierRetriesAfterError(Mode mode) {
        var calls = new AtomicInteger();
        var value = new Object();
        var error = new AssertionError("from supplier");
        var supplier = Lazy.ofSupplier(mode, () -> {
            if (calls.incrementAndGet() == 1) {
                throw error;
            }
            return value;
        });

        assertSame(error, assertThrows(AssertionError.class, supplier::get));
        assertSame(value, supplier.get());
        assertSame(value, supplier.get());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"AT_MOST_ONCE", "SERIALIZED"})
    void detectsReentryOnlyForTheSameResult(Mode mode) {
        class Cache {
            final List<Integer> values = Lazy.ofList(mode, 2, this::compute);

            int compute(int index) {
                if (index == 0) {
                    return values.get(1);
                }
                // The reversed view's last element is the parent's first element.
                assertThrows(IllegalStateException.class, () -> values.reversed().get(1));
                return 42;
            }
        }
        var cache = new Cache();
        assertEquals(List.of(42, 42), cache.values);
    }

    @Test
    void failureInstalledThroughViewIsVisibleInParent() {
        var calls = new AtomicInteger();
        var original = new IllegalStateException();
        var parent = Lazy.ofList(Mode.AT_MOST_ONCE, 3, i -> {
            calls.incrementAndGet();
            throw original;
        });
        var view = parent.subList(1, 3);
        assertSame(original, assertThrows(NoSuchElementException.class, () -> view.get(0)).getCause());
        for (var access : List.<Supplier<?>>of(() -> parent.get(1), () -> view.get(0))) {
            var failure = assertThrows(NoSuchElementException.class, access::get);
            assertNull(failure.getCause());
            assertTrue(failure.getMessage().contains(original.getClass().getName()));
        }
        assertEquals(1, calls.get());
    }

    private static Object observe(Supplier<?> access) {
        try {
            return access.get();
        } catch (RuntimeException failure) {
            return failure;
        }
    }
}
