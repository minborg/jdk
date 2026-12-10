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
 * @summary Verify predefined and custom lazy policies and the policy-taking factories
 * @enablePreview
 * @run junit Policies
 */

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Lazy;
import java.util.Lazy.Policy;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Policies {
    @Test
    void standardPolicies() {
        assertSame(Policy.atMostOnce(),
                Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY));
        assertSame(Policy.raceToPublish(),
                Policy.of(Policy.Concurrency.PUBLISH, Policy.Failure.RETRY));
    }

    @Test
    void predefinedAndCustomPoliciesShareImplementation() {
        var custom = Policy.of(Policy.Concurrency.CONFINED, Policy.Failure.RETRY);
        var implementation = custom.getClass();
        assertArrayEquals(new Class<?>[] { implementation }, Policy.class.getPermittedSubclasses());
        assertSame(implementation, Policy.atMostOnce().getClass());
        assertSame(implementation, Policy.raceToPublish().getClass());
    }

    @Test
    void allCombinations() {
        Set<Policy> policies = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var concurrency : Policy.Concurrency.values()) {
            for (var failure : Policy.Failure.values()) {
                Policy policy = Policy.of(concurrency, failure);
                assertNotNull(policy);
                assertTrue(policies.add(policy), () -> "Reused a policy for " + concurrency + ", " + failure);
            }
        }
    }

    @Test
    void nullSettings() {
        assertThrows(NullPointerException.class,
                () -> Policy.of(null, Policy.Failure.RETRY));
        assertThrows(NullPointerException.class,
                () -> Policy.of(Policy.Concurrency.SERIALIZED, null));
    }

    @Test
    void atMostOnceFactories() {
        Policy policy = Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY);
        assertEquals("value", Lazy.ofSupplier(policy, () -> "value").get());
        assertEquals("element", Lazy.ofList(policy, 1, _ -> "element").get(0));
        assertEquals("value", Lazy.ofMap(policy, Set.of("key"), _ -> "value").get("key"));
        assertEquals(Set.of("member"), Lazy.ofSet(policy, Set.of("member"), _ -> true));
    }

    @ParameterizedTest
    @EnumSource(value = Policy.Concurrency.class, names = {"SERIALIZED", "PUBLISH", "UNCOORDINATED"})
    void mapComputesFromStoredKey(Policy.Concurrency concurrency) {
        var stored = new ArrayList<>(List.of("key"));
        var other = new ArrayList<>(List.of("other"));
        var keys = Set.of(stored, other);
        for (var failure : Policy.Failure.values()) {
            var calls = new AtomicInteger();
            var map = Lazy.ofMap(Policy.of(concurrency, failure), keys, key -> {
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
    }

    @ParameterizedTest
    @EnumSource(value = Policy.Concurrency.class, names = {"SERIALIZED", "PUBLISH", "UNCOORDINATED"})
    void setComputesFromStoredCandidate(Policy.Concurrency concurrency) {
        var included = new ArrayList<>(List.of("included"));
        var excluded = new ArrayList<>(List.of("excluded"));
        var candidates = Set.of(included, excluded);
        for (var failure : Policy.Failure.values()) {
            var calls = new AtomicInteger();
            var set = Lazy.ofSet(Policy.of(concurrency, failure), candidates, candidate -> {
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
    }

    @Test
    void serializedMapInvokesKeyFunction() {
        class Computer implements Function<String, String>, IntFunction<String> {
            @Override public String apply(String key) { return key; }
            @Override public String apply(int index) { throw new AssertionError(index); }
        }
        var stored = "key";
        var map = Lazy.ofMap(Set.of(stored), new Computer());
        assertSame(stored, map.get(new String(stored)));
    }

    @Test
    void atMostOnceRecordsFailure() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException();
        var policy = Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY);
        var supplier = Lazy.ofSupplier(policy, () -> {
            calls.incrementAndGet();
            throw failure;
        });

        assertSame(failure, assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertNull(assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertEquals(1, calls.get());
    }

    private enum Factory { SUPPLIER, LIST, MAP, SET }

    @ParameterizedTest
    @EnumSource(Factory.class)
    void serializedReentryUsesFailurePolicy(Factory factory) {
        for (var failure : Policy.Failure.values()) {
            var policy = Policy.of(Policy.Concurrency.SERIALIZED, failure);
            class Cache {
                int calls;
                IllegalStateException reentry;
                final Supplier<Boolean> access = switch (factory) {
                    case SUPPLIER -> Lazy.ofSupplier(policy, this::compute);
                    case LIST -> Lazy.ofList(policy, 1, _ -> compute())::getFirst;
                    case MAP -> Lazy.ofMap(policy, Set.of("key"), _ -> compute())
                            .entrySet().iterator().next()::getValue;
                    case SET -> {
                        var set = Lazy.ofSet(policy, Set.of("key"), _ -> compute());
                        yield () -> set.contains("key");
                    }
                };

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
            if (failure == Policy.Failure.RETRY) {
                var thrown = assertThrows(IllegalStateException.class, cache.access::get);
                assertSame(thrown, cache.reentry);
                assertTrue(cache.access.get());
                assertTrue(cache.access.get());
                assertEquals(2, cache.calls);
            } else {
                var thrown = assertThrows(NoSuchElementException.class, cache.access::get);
                assertNotNull(cache.reentry);
                assertSame(cache.reentry, thrown.getCause());
                assertNull(assertThrows(NoSuchElementException.class, cache.access::get).getCause());
                assertEquals(1, cache.calls);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Policy.Concurrency.class, names = "SERIALIZED", mode = EnumSource.Mode.EXCLUDE)
    void uncheckedReentryWithRetry(Policy.Concurrency concurrency) {
        var policy = Policy.of(concurrency, Policy.Failure.RETRY);
        class Cache {
            int calls;
            final Supplier<String> supplier = Lazy.ofSupplier(policy, this::compute);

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
    void nullPolicy() {
        assertThrows(NullPointerException.class, () -> Lazy.ofSupplier(null, () -> "value"));
        assertThrows(NullPointerException.class, () -> Lazy.ofList(null, 0, i -> i));
        assertThrows(NullPointerException.class, () -> Lazy.ofMap(null, Set.of(), k -> k));
        assertThrows(NullPointerException.class, () -> Lazy.ofSet(null, Set.of(), _ -> true));
    }
}
