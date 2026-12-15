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
 * @summary Verify lazy factory defaults and computation modes
 * @enablePreview
 * @library /test/lib
 * @run junit LazyModes
 */

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Lazy;
import java.util.Lazy.Mode;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LazyModes {
    @Test
    void convenienceFactoriesRecordFailure() {
        var failure = new IllegalArgumentException();
        Supplier<Boolean> fail = () -> { throw failure; };
        var supplier = Lazy.ofSupplier(fail);
        var list = Lazy.ofList(1, _ -> fail.get());
        var map = Lazy.ofMap(Set.of("key"), _ -> fail.get());
        var set = Lazy.ofSet(Set.of("key"), _ -> fail.get());
        for (var access : List.<Supplier<Boolean>>of(supplier, list::getFirst,
                () -> map.get("key"), () -> set.contains("key"))) {
            assertSame(failure, assertThrows(NoSuchElementException.class, access::get).getCause());
            assertNull(assertThrows(NoSuchElementException.class, access::get).getCause());
        }
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void mapComputesFromStoredKey(Mode mode) {
        var stored = new ArrayList<>(List.of("key"));
        var other = new ArrayList<>(List.of("other"));
        var keys = Set.of(stored, other);
        var calls = new AtomicInteger();
        var map = Lazy.ofMap(mode, keys, key -> {
            calls.incrementAndGet();
            return key;
        });
        assertNull(map.get(List.of("absent")));
        assertEquals(0, calls.get());
        assertSame(stored, map.get(List.copyOf(stored)));
        assertSame(other, map.getOrDefault(new ArrayList<>(other), null));
        assertSame(stored, map.get(stored));
        map.forEach((key, value) -> assertSame(key, value));
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void setComputesFromStoredCandidate(Mode mode) {
        var included = new ArrayList<>(List.of("included"));
        var excluded = new ArrayList<>(List.of("excluded"));
        var candidates = Set.of(included, excluded);
        var calls = new AtomicInteger();
        var set = Lazy.ofSet(mode, candidates, candidate -> {
            calls.incrementAndGet();
            assertTrue(candidate == included || candidate == excluded);
            return candidate == included;
        });
        assertFalse(set.contains(List.of("absent")));
        assertEquals(0, calls.get());
        assertTrue(set.contains(List.copyOf(included)));
        assertFalse(set.contains(new ArrayList<>(excluded)));
        assertSame(included, set.iterator().next());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void mapInvokesKeyFunction(Mode mode) {
        class Computer implements Function<String, String>, IntFunction<String> {
            @Override public String apply(String key) { return key; }
            @Override public String apply(int index) { throw new AssertionError(index); }
        }
        var stored = "key";
        var map = Lazy.ofMap(mode, Set.of(stored), new Computer());
        assertSame(stored, map.get(new String(stored)));
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void retriesOnlyTheFailedKey(Mode mode) {
        enum Key { FIRST, MIDDLE, LAST }
        var calls = new int[Key.values().length];
        var failure = new IllegalStateException();
        var map = Lazy.ofMap(mode, EnumSet.of(Key.FIRST, Key.LAST), key -> {
            if (++calls[key.ordinal()] == 1 && key == Key.LAST) {
                throw failure;
            }
            return key;
        });

        assertSame(failure, assertThrows(IllegalStateException.class, () -> map.get(Key.LAST)));
        assertNull(map.get(Key.MIDDLE));
        assertSame(Key.FIRST, map.get(Key.FIRST));
        assertSame(Key.LAST, map.get(Key.LAST));
        map.forEach((key, value) -> assertSame(key, value));
        assertEquals(1, calls[Key.FIRST.ordinal()]);
        assertEquals(2, calls[Key.LAST.ordinal()]);
    }

    @Test
    void atMostOnceRecordsFailure() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException();
        var supplier = Lazy.ofSupplier(Mode.INITIALIZATION, () -> {
            calls.incrementAndGet();
            throw failure;
        });

        assertSame(failure, assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertNull(assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertEquals(1, calls.get());
    }

    private enum Factory {
        SUPPLIER, LIST, MAP, SET;

        Supplier<Boolean> access(Mode mode, Supplier<Boolean> compute) {
            return switch (this) {
                case SUPPLIER -> Lazy.ofSupplier(mode, compute);
                case LIST -> Lazy.ofList(mode, 1, _ -> compute.get())::getFirst;
                case MAP -> Lazy.ofMap(mode, Set.of("key"), _ -> compute.get())
                        .entrySet().iterator().next()::getValue;
                case SET -> {
                    var set = Lazy.ofSet(mode, Set.of("key"), _ -> compute.get());
                    yield () -> set.contains("key");
                }
            };
        }
    }

    @ParameterizedTest
    @EnumSource(Factory.class)
    void atMostOnceRecordsReentryFailure(Factory factory) {
        class Cache {
            int calls;
            IllegalStateException reentry;
            final Supplier<Boolean> access = factory.access(Mode.INITIALIZATION, this::compute);

            boolean compute() {
                if (++calls == 1) {
                    try {
                        return access.get();
                    } catch (IllegalStateException ex) {
                        reentry = ex;
                        throw ex;
                    }
                }
                return true;
            }
        }
        var cache = new Cache();
        var thrown = assertThrows(NoSuchElementException.class, cache.access::get);
        assertNotNull(cache.reentry);
        assertSame(cache.reentry, thrown.getCause());
        assertNull(assertThrows(NoSuchElementException.class, cache.access::get).getCause());
        assertEquals(1, cache.calls);
    }

    @ParameterizedTest
    @EnumSource(Factory.class)
    void executionCanRetryNestedFailure(Factory factory) {
        var failure = new IllegalArgumentException();
        class Cache {
            int calls;
            final Supplier<Boolean> access = factory.access(Mode.EXECUTION, this::compute);

            boolean compute() {
                return switch (++calls) {
                    case 1 -> {
                        assertSame(failure, assertThrows(IllegalArgumentException.class, access::get));
                        assertTrue(access.get());
                        yield false; // The successful nested retry already installed true.
                    }
                    case 2 -> throw failure;
                    default -> true;
                };
            }
        }
        var cache = new Cache();
        assertTrue(cache.access.get());
        assertTrue(cache.access.get());
        assertEquals(3, cache.calls);
    }

    @ParameterizedTest
    @EnumSource(Factory.class)
    void executionCompetitorWaitsAfterNestedFailure(Factory factory) throws Exception {
        long timeout = Utils.adjustTimeout(10_000);
        var nestedFailed = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var competing = new CompletableFuture<Void>();
        var calls = new AtomicInteger();
        var failure = new IllegalArgumentException();
        class Cache {
            final Supplier<Boolean> access = factory.access(Mode.EXECUTION, this::compute);

            boolean compute() {
                return switch (calls.incrementAndGet()) {
                    case 1 -> {
                        assertSame(failure, assertThrows(IllegalArgumentException.class, access::get));
                        nestedFailed.complete(null);
                        release.join();
                        throw failure;
                    }
                    case 2 -> throw failure;
                    default -> true;
                };
            }
        }
        var access = new Cache().access;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(access::get);
            try {
                nestedFailed.get(timeout, MILLISECONDS);
                var second = pool.submit(() -> {
                    competing.complete(null);
                    return access.get();
                });
                competing.get(timeout, MILLISECONDS);
                assertThrows(TimeoutException.class, () -> second.get(Utils.adjustTimeout(100), MILLISECONDS));
                assertEquals(2, calls.get());
                release.complete(null);
                assertTrue(second.get(timeout, MILLISECONDS));
                assertSame(failure, assertThrows(ExecutionException.class,
                        () -> first.get(timeout, MILLISECONDS)).getCause());
            } finally {
                release.complete(null);
            }
        }
        assertTrue(access.get());
        assertEquals(3, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void uncheckedReentryKeepsInstalledValue(Mode mode) {
        class Cache {
            int calls;
            final Supplier<String> supplier = Lazy.ofSupplier(mode, this::compute);

            String compute() {
                if (++calls == 1) {
                    supplier.get();
                    return "outer";
                }
                return "inner";
            }
        }
        var cache = new Cache();
        assertEquals("inner", cache.supplier.get());
        assertEquals("inner", cache.supplier.get());
        assertEquals(2, cache.calls);
    }

    @Test
    void nullMode() {
        assertThrows(NullPointerException.class, () -> Lazy.ofSupplier(null, () -> "value"));
        assertThrows(NullPointerException.class, () -> Lazy.ofList(null, 0, i -> i));
        assertThrows(NullPointerException.class, () -> Lazy.ofMap(null, Set.of(), k -> k));
        assertThrows(NullPointerException.class, () -> Lazy.ofSet(null, Set.of(), _ -> true));
    }
}
