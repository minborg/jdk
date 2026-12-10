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
 * @summary Uncoordinated lazy suppliers and collections support external handoff and reentry
 * @enablePreview
 * @run junit Uncoordinated
 */

import java.util.EnumSet;
import java.util.Lazy;
import java.util.Lazy.Policy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Uncoordinated {
    private enum Key { FIRST, MIDDLE, LAST }

    @ParameterizedTest
    @EnumSource(Policy.Failure.class)
    void externallySynchronizedHandoff(Policy.Failure failure) throws Exception {
        var policy = Policy.of(Policy.Concurrency.UNCOORDINATED, failure);
        var lock = new Object();
        var calls = new int[4];
        var supplier = Lazy.ofSupplier(policy, () -> ++calls[0]);
        var list = Lazy.ofList(policy, 3, i -> {
            calls[1]++;
            return "item " + i;
        });
        var map = Lazy.ofMap(policy, EnumSet.of(Key.FIRST, Key.LAST), k -> {
            calls[2]++;
            return k.name();
        });
        var set = Lazy.ofSet(policy, Set.of("a", "b"), k -> {
            calls[3]++;
            return k.equals("a");
        });
        var view = list.subList(1, 3);
        var entry = map.entrySet().iterator().next();

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<?> worker;
            synchronized (lock) {
                worker = pool.submit(() -> {
                    synchronized (lock) {
                        assertEquals(1, supplier.get());
                        assertEquals("item 1", view.get(0));
                        assertEquals("item 2", view.get(1));
                        assertEquals(entry.getKey().name(), entry.getValue());
                        assertFalse(set.contains("b"));
                    }
                });
                // These installations occur after submission. Releasing the lock publishes them.
                assertEquals(1, supplier.get());
                assertEquals("item 1", list.get(1));
            }
            worker.get();
        }
        synchronized (lock) {
            assertEquals("item 2", list.get(2));
            assertEquals(entry.getKey().name(), map.get(entry.getKey()));
            assertFalse(set.contains("b"));
            assertArrayEquals(new int[] {1, 2, 1, 1}, calls);
        }
    }

    @ParameterizedTest
    @EnumSource(Policy.Failure.class)
    void uncheckedReentryThroughMapEntry(Policy.Failure failure) {
        var policy = Policy.of(Policy.Concurrency.UNCOORDINATED, failure);
        class Cache {
            int calls;
            final Map<String, String> map = Lazy.ofMap(policy, Set.of("key"), this::compute);

            String compute(String key) {
                return ++calls == 1 ? map.entrySet().iterator().next().getValue() : key;
            }
        }
        var cache = new Cache();
        assertEquals("key", cache.map.get("key"));
        assertEquals("key", cache.map.get("key"));
        assertEquals(2, cache.calls);
    }

    @Test
    void reentrantSetMembershipKeepsInnerDecision() {
        var policy = Policy.of(Policy.Concurrency.UNCOORDINATED, Policy.Failure.STICKY);
        class Cache {
            int calls;
            final Set<String> set = Lazy.ofSet(policy, Set.of("key"), this::compute);

            boolean compute(String key) {
                if (++calls == 1) {
                    return !set.contains(key);
                }
                return true;
            }
        }
        var cache = new Cache();
        assertTrue(cache.set.contains("key"));
        assertEquals(Set.of("key"), cache.set);
        assertEquals(2, cache.calls);
    }

    @Test
    void retryPropagatesOuterFailureAfterReentry() {
        var policy = Policy.of(Policy.Concurrency.UNCOORDINATED, Policy.Failure.RETRY);
        var failure = new IllegalStateException();
        class Cache {
            int calls;
            final Supplier<String> supplier = Lazy.ofSupplier(policy, this::compute);

            String compute() {
                if (++calls == 1) {
                    supplier.get();
                    throw failure;
                }
                return "inner";
            }
        }
        var cache = new Cache();
        assertSame(failure, assertThrows(IllegalStateException.class, cache.supplier::get));
        assertEquals("inner", cache.supplier.get());
        assertEquals(2, cache.calls);
    }

    private enum Traversal { NEXT, PREVIOUS, TRY_ADVANCE, FOR_EACH_REMAINING, SPLIT }

    @ParameterizedTest
    @EnumSource(Traversal.class)
    void retryPropagatesIndexExceptionThroughSubList(Traversal traversal) {
        var policy = Policy.of(Policy.Concurrency.UNCOORDINATED, Policy.Failure.RETRY);
        var failure = new IndexOutOfBoundsException("from computing function");
        class Cache {
            int calls;
            final List<String> list = Lazy.ofList(policy, 3, this::compute);

            String compute(int index) {
                assertEquals(1, index);
                if (++calls == 1) {
                    list.get(index);
                    throw failure;
                }
                return "inner";
            }
        }
        var cache = new Cache();
        var view = cache.list.subList(1, 3);
        var thrown = assertThrows(IndexOutOfBoundsException.class, () -> {
            switch (traversal) {
                case NEXT -> view.iterator().next();
                case PREVIOUS -> view.listIterator(1).previous();
                case TRY_ADVANCE -> view.spliterator().tryAdvance(_ -> {});
                case FOR_EACH_REMAINING -> view.spliterator().forEachRemaining(_ -> {});
                case SPLIT -> {
                    var prefix = view.spliterator().trySplit();
                    assertNotNull(prefix);
                    assertEquals(0, cache.calls);
                    prefix.tryAdvance(_ -> {});
                }
            }
        });
        assertSame(failure, thrown);
        assertEquals("inner", view.get(0));
        assertEquals(2, cache.calls);
    }
}
