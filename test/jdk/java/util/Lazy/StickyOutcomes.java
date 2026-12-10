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
 * @summary The first installed sticky outcome is shared by racing and reentrant accesses
 * @enablePreview
 * @library /test/lib
 * @run junit StickyOutcomes
 */

import java.util.Lazy;
import java.util.Lazy.Policy;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StickyOutcomes {
    private static final long TIMEOUT = Utils.adjustTimeout(10_000);

    private final Object winningValue = new Object();
    private final Object losingValue = new Object();
    private final RuntimeException winningFailure = new IllegalArgumentException("winner");
    private final RuntimeException losingFailure = new ArithmeticException("loser");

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
    void publishingRace(Candidate winner, Candidate loser) throws Exception {
        var policy = Policy.of(Policy.Concurrency.PUBLISH, Policy.Failure.STICKY);
        var calls = new AtomicInteger();
        var firstEntered = new CompletableFuture<Void>();
        var releaseFirst = new CompletableFuture<Void>();
        var supplier = Lazy.ofSupplier(policy, () -> {
            if (calls.incrementAndGet() == 1) {
                firstEntered.complete(null);
                releaseFirst.join();
                return loser.compute(losingValue, losingFailure);
            }
            return winner.compute(winningValue, winningFailure);
        });

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> observe(supplier));
            try {
                firstEntered.get(TIMEOUT, MILLISECONDS);
                // The second access completes installation while the first is still computing.
                var second = pool.submit(() -> observe(supplier));
                assertInstallingAccess(winner, second.get(TIMEOUT, MILLISECONDS));
            } finally {
                releaseFirst.complete(null);
            }
            assertObservingAccess(winner, first.get(TIMEOUT, MILLISECONDS));
        }
        assertObservingAccess(winner, observe(supplier));
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(Policy.Failure.class)
    void serializedDetectsReentryOnlyForTheSameResult(Policy.Failure failure) {
        var policy = Policy.of(Policy.Concurrency.SERIALIZED, failure);
        class Cache {
            final List<Integer> values = Lazy.ofList(policy, 2, this::compute);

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
    void confinedAccessChecksIncludeViewsAndTraversal() throws Exception {
        var policy = Policy.of(Policy.Concurrency.CONFINED, Policy.Failure.STICKY);
        var supplier = Lazy.ofSupplier(policy, () -> 42);
        var list = Lazy.ofList(policy, 4, i -> i);
        var view = list.subList(1, 4).reversed();
        var iterator = view.listIterator();
        var spliterator = list.spliterator();
        var split = spliterator.trySplit();
        assertEquals(42, supplier.get());
        assertEquals(3, view.getFirst());

        try (var pool = Executors.newSingleThreadExecutor()) {
            pool.submit(() -> {
                assertThrows(WrongThreadException.class, supplier::get);
                assertThrows(WrongThreadException.class, () -> list.get(3));
                assertThrows(WrongThreadException.class, view::size);
                assertThrows(WrongThreadException.class, () -> view.containsAll(List.of()));
                assertThrows(WrongThreadException.class, view::clear);
                assertThrows(WrongThreadException.class, iterator::hasNext);
                assertThrows(WrongThreadException.class, spliterator::estimateSize);
                if (split != null) {
                    assertThrows(WrongThreadException.class, split::estimateSize);
                }
            }).get(TIMEOUT, MILLISECONDS);
        }
        assertEquals(3, iterator.next());
    }

    @ParameterizedTest
    @CsvSource({
        "CONFINED, VALUE, FAILURE",   "CONFINED, FAILURE, VALUE",
        "UNCOORDINATED, VALUE, FAILURE", "UNCOORDINATED, FAILURE, VALUE",
        "UNCOORDINATED, VALUE, VALUE",   "UNCOORDINATED, FAILURE, FAILURE",
        "PUBLISH, VALUE, FAILURE",    "PUBLISH, FAILURE, VALUE"
    })
    void reentrantSubList(Policy.Concurrency concurrency, Candidate inner, Candidate outer) {
        var policy = Policy.of(concurrency, Policy.Failure.STICKY);
        class Cache {
            int calls;
            Object innerObservation;
            final List<Object> parent = Lazy.ofList(policy, 3, this::compute);
            final List<Object> view = parent.subList(1, 3);

            Object compute(int index) {
                if (++calls == 1) {
                    // view[0] is parent[1]. Let the inner access install before the outer returns or throws.
                    innerObservation = observe(() -> view.get(0));
                    return outer.compute(losingValue, losingFailure);
                }
                return inner.compute(winningValue, winningFailure);
            }
        }

        var cache = new Cache();
        Object outerObservation = observe(() -> cache.parent.get(1));
        assertInstallingAccess(inner, cache.innerObservation);
        assertObservingAccess(inner, outerObservation);
        assertObservingAccess(inner, observe(() -> cache.parent.get(1)));
        assertObservingAccess(inner, observe(() -> cache.view.get(0)));
        assertEquals(2, cache.calls);
    }

    @Test
    void failureInstalledThroughViewIsVisibleInParent() {
        var calls = new AtomicInteger();
        var parent = Lazy.ofList(Policy.atMostOnce(), 3, i -> {
            calls.incrementAndGet();
            throw winningFailure;
        });
        var view = parent.subList(1, 3);
        assertInstallingAccess(Candidate.FAILURE, observe(() -> view.get(0)));
        assertObservingAccess(Candidate.FAILURE, observe(() -> parent.get(1)));
        assertObservingAccess(Candidate.FAILURE, observe(() -> view.get(0)));
        assertEquals(1, calls.get());
    }

    // Capture what the access reports. Check it outside the computing function so a
    // sticky outcome cannot mask an assertion failure in a losing computation.
    private static Object observe(Supplier<?> access) {
        try {
            return access.get();
        } catch (NoSuchElementException failure) {
            return failure;
        }
    }

    private void assertInstallingAccess(Candidate winner, Object observed) {
        if (winner == Candidate.VALUE) {
            assertSame(winningValue, observed);
        } else {
            var failure = assertInstanceOf(NoSuchElementException.class, observed);
            assertSame(winningFailure, failure.getCause());
        }
    }

    private void assertObservingAccess(Candidate winner, Object observed) {
        if (winner == Candidate.VALUE) {
            assertSame(winningValue, observed);
        } else {
            var failure = assertInstanceOf(NoSuchElementException.class, observed);
            assertNull(failure.getCause());
            assertTrue(failure.getMessage().contains(winningFailure.getClass().getName()),
                    failure::getMessage);
        }
    }
}
