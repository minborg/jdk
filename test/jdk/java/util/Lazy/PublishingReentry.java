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
 * @summary Lazy suppliers and collection views preserve results and failures on unchecked reentry
 * @enablePreview
 * @run junit PublishingReentry
 */

import java.util.Lazy;
import java.util.Lazy.Mode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublishingReentry {
    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void uncheckedReentryThroughMapEntry(Mode mode) {
        class Cache {
            int calls;
            final Map<String, String> map = Lazy.ofMap(mode, Set.of("key"), this::compute);

            String compute(String key) {
                if (++calls == 1) {
                    map.entrySet().iterator().next().getValue();
                    return "outer";
                }
                return key;
            }
        }
        var cache = new Cache();
        assertEquals("key", cache.map.get("key"));
        assertEquals("key", cache.map.get("key"));
        assertEquals(2, cache.calls);
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void reentrantSetMembershipKeepsInnerDecision(Mode mode) {
        class Cache {
            int calls;
            final Set<String> set = Lazy.ofSet(mode, Set.of("key"), this::compute);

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

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void retryPropagatesOuterFailureAfterReentry(Mode mode) {
        var failure = new IllegalStateException();
        class Cache {
            int calls;
            final Supplier<String> supplier = Lazy.ofSupplier(mode, this::compute);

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

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void reentryThroughListViewKeepsFunctionForRemainingIndex(Mode mode) {
        class Cache {
            int calls;
            final List<String> list = Lazy.ofList(mode, 2, this::compute);

            String compute(int index) {
                if (++calls == 1) {
                    list.reversed().get(1);
                    return "outer";
                }
                return "inner" + index;
            }
        }
        var cache = new Cache();
        assertEquals("inner0", cache.list.get(0));
        assertEquals("inner1", cache.list.get(1));
        assertEquals(List.of("inner0", "inner1"), cache.list);
        assertEquals(3, cache.calls);
    }

    private enum Traversal { NEXT, PREVIOUS, TRY_ADVANCE, FOR_EACH_REMAINING, SPLIT }

    @ParameterizedTest
    @EnumSource(Traversal.class)
    void retryPropagatesIndexExceptionThroughSubList(Traversal traversal) {
        var failure = new IndexOutOfBoundsException("from computing function");
        class Cache {
            int calls;
            final List<String> list = Lazy.ofList(PUBLICATION, 3, this::compute);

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
