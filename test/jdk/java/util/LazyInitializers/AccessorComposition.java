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
 * @summary Composed initializers follow installed receivers, share the invocation context,
 *          and can expose a supertype of the final stage's result
 * @enablePreview
 * @build java.base/java.util.TestInitializers
 * @run junit AccessorComposition
 */

import java.util.LazyInitializers.OfArray;
import java.util.LazyInitializers.OfScalar;
import java.util.Optional;
import java.util.TestInitializers;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class AccessorComposition {
    private static final class Cache {
        final AtomicReference<Storage> storage = new AtomicReference<>();
    }

    private static final class Storage {
        final AtomicReference<String> text = new AtomicReference<>();
        final AtomicReferenceArray<String> elements = new AtomicReferenceArray<>(2);
        final AtomicReference<Integer> count = new AtomicReference<>();
        final AtomicReferenceArray<Integer> counts = new AtomicReferenceArray<>(2);
    }

    // Model storage with atomic references
    // and exercise the real composition and serialization methods.
    private static <T, C, R> OfScalar<T, C, R> field(Function<T, AtomicReference<R>> location,
                                                      Function<C, R> computer) {
        return new TestInitializers.Scalar<>() {
            @Override
            public Optional<R> get(T receiver) {
                return Optional.ofNullable(location.apply(receiver).get());
            }

            @Override
            public R getOrCompute(T receiver, C context) {
                AtomicReference<R> slot = location.apply(receiver);
                R observed = slot.get();
                if (observed != null) {
                    return observed;
                }
                R candidate = computer.apply(context);
                R witness = slot.compareAndExchange(null, candidate);
                return witness == null ? candidate : witness;
            }
        };
    }

    private static <T, C, R> OfArray<T, C, R> array(Function<T, AtomicReferenceArray<R>> location,
                                                     OfArray.Computer<T, C, R> computer) {
        return new TestInitializers.Array<>() {
            @Override
            public Optional<R> get(T receiver, int index) {
                return Optional.ofNullable(location.apply(receiver).get(index));
            }

            @Override
            public R getOrCompute(T receiver, int index, C context) {
                AtomicReferenceArray<R> slots = location.apply(receiver);
                R observed = slots.get(index);
                if (observed != null) {
                    return observed;
                }
                R candidate = computer.compute(receiver, index, context);
                R witness = slots.compareAndExchange(index, null, candidate);
                return witness == null ? candidate : witness;
            }
        };
    }

    private static final OfArray<Storage, IntFunction<String>, String> ELEMENT =
            array(storage -> storage.elements, (_, i, compute) -> compute.apply(i));

    private static <C> OfScalar<Cache, C, Storage> storage(Function<C, Storage> computer) {
        return field(cache -> cache.storage, computer);
    }

    private static final OfScalar<Cache, Object, Storage> STORAGE = storage(_ -> new Storage());
    private static final OfScalar<Storage, Supplier<String>, String> TEXT =
            field(storage -> storage.text, Supplier::get);
    private static final OfScalar<Storage, Void, Integer> COUNT =
            field(storage -> storage.count, _ -> 42);

    @Test
    void scalarThenScalarExposesIntegerAsNumber() {
        OfScalar<Cache, Void, Number> composed = STORAGE.andThen(COUNT);
        var root = new Cache();

        assertEquals(Integer.valueOf(42), composed.getOrCompute(root, null));
        assertEquals(Optional.of(42), composed.get(root));
        Number serialized = composed.getOrComputeSerialized(null, root, null);
        assertEquals(Integer.valueOf(42), serialized);

        var freshRoot = new Cache();
        assertTrue(composed.get(freshRoot).isEmpty());
        Number onMiss = composed.getOrComputeSerialized(new Object(), freshRoot, null);
        assertEquals(Integer.valueOf(42), onMiss);
        assertEquals(Optional.of(42), composed.get(freshRoot));
    }

    @Test
    void scalarThenArrayExposesIntegerAsNumber() {
        OfArray<Storage, Void, Integer> counts =
                array(storage -> storage.counts, (_, i, _) -> i + 1);
        OfArray<Cache, Void, Number> composed = STORAGE.andThen(counts);
        var root = new Cache();

        assertEquals(Integer.valueOf(2), composed.getOrCompute(root, 1, null));
        assertEquals(Optional.of(2), composed.get(root, 1));
        Number serialized = composed.getOrComputeSerialized(null, root, 1, null);
        assertEquals(Integer.valueOf(2), serialized);

        var freshRoot = new Cache();
        assertTrue(composed.get(freshRoot, 1).isEmpty());
        Number onMiss = composed.getOrComputeSerialized(new Object(), freshRoot, 1, null);
        assertEquals(Integer.valueOf(2), onMiss);
        assertEquals(Optional.of(2), composed.get(freshRoot, 1));
    }

    @Test
    void arrayThenScalarExposesIntegerAsNumber() {
        OfArray<AtomicReferenceArray<Storage>, Void, Storage> entries =
                array(rows -> rows, (_, _, _) -> new Storage());
        OfArray<AtomicReferenceArray<Storage>, Void, Number> composed = entries.andThen(COUNT);
        var rows = new AtomicReferenceArray<Storage>(2);

        assertEquals(Integer.valueOf(42), composed.getOrCompute(rows, 1, null));
        assertEquals(Optional.of(42), composed.get(rows, 1));
        Number serialized = composed.getOrComputeSerialized(null, rows, 1, null);
        assertEquals(Integer.valueOf(42), serialized);

        var freshRows = new AtomicReferenceArray<Storage>(2);
        assertTrue(composed.get(freshRows, 1).isEmpty());
        Number onMiss = composed.getOrComputeSerialized(new Object(), freshRows, 1, null);
        assertEquals(Integer.valueOf(42), onMiss);
        assertEquals(Optional.of(42), composed.get(freshRows, 1));
    }

    @Test
    void scalarUsesInstalledReceiverAndSharesItsValue() {
        var root = new Cache();
        var winner = new Storage();
        var loser = new Storage();
        Supplier<String> request = () -> "name";
        var first = storage((Object context) -> {
            assertSame(request, context);
            root.storage.set(winner); // Another installation wins before this candidate is returned.
            return loser;
        });
        var composed = first.andThen(TEXT);

        assertTrue(composed.get(root).isEmpty());
        assertNull(root.storage.get());
        assertEquals("name", composed.getOrCompute(root, request));
        assertTrue(TEXT.get(loser).isEmpty());
        assertEquals(TEXT.get(winner), composed.get(root));
        assertEquals("name", composed.getOrCompute(root, null));

        var other = new Cache();
        other.storage.set(new Storage());
        other.storage.get().text.set("existing");
        assertEquals(Optional.of("existing"), composed.get(other));
    }

    @Test
    void arrayChecksIndexWhenReachedAndCachesEachIndex() {
        var root = new Cache();
        var composed = STORAGE.andThen(ELEMENT);

        assertTrue(composed.get(root, 2).isEmpty());
        assertNull(root.storage.get());
        assertThrows(IndexOutOfBoundsException.class,
                () -> composed.getOrCompute(root, 2, i -> fail("invalid index " + i)));
        var holder = root.storage.get();
        assertThrows(IndexOutOfBoundsException.class, () -> composed.get(root, 2));
        assertTrue(composed.get(root, 1).isEmpty());
        assertEquals("item 1", composed.getOrCompute(root, 1, i -> "item " + i));
        assertEquals(Optional.of("item 1"), ELEMENT.get(holder, 1));
        assertEquals("item 1", composed.getOrCompute(root, 1, null));
        ELEMENT.getOrCompute(holder, 0, i -> "direct");
        assertEquals(Optional.of("direct"), composed.get(root, 0));
    }

    @Test
    void omittedContextFailsAtTextStageThenSucceedsOnCacheHit() {
        var root = new Cache();
        var composed = STORAGE.andThen(TEXT);

        assertThrows(NullPointerException.class, () -> composed.getOrCompute(root));
        var storage = STORAGE.get(root).orElseThrow();
        assertTrue(TEXT.get(storage).isEmpty());

        assertEquals("retried", composed.getOrCompute(root, () -> "retried"));
        assertSame(storage, STORAGE.get(root).orElseThrow());
        assertEquals(Optional.of("retried"), TEXT.get(storage));
        assertEquals("retried", composed.getOrCompute(root));
    }

    @Test
    void omittedContextFailsAtElementStageThenSucceedsOnCacheHit() {
        var root = new Cache();
        var composed = STORAGE.andThen(ELEMENT);
        int index = 1;

        assertThrows(NullPointerException.class, () -> composed.getOrCompute(root, index));
        var storage = STORAGE.get(root).orElseThrow();
        assertTrue(ELEMENT.get(storage, index).isEmpty());

        IntFunction<String> retry = i -> "item " + i;
        assertEquals("item 1", composed.getOrCompute(root, index, retry));
        assertSame(storage, STORAGE.get(root).orElseThrow());
        assertEquals(Optional.of("item 1"), ELEMENT.get(storage, index));
        assertEquals("item 1", composed.getOrCompute(root, index));
        assertTrue(ELEMENT.get(storage, 0).isEmpty());
    }

    @Test
    void failuresPropagateAndRetryAtTheMissingStage() {
        var root = new Cache();
        var failure = new IllegalStateException();
        var failing = storage(_ -> { throw failure; }).andThen(TEXT);
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> failing.getOrCompute(root, () -> fail("second stage reached"))));
        assertNull(root.storage.get());

        var composed = STORAGE.andThen(TEXT);
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> composed.getOrCompute(root, () -> { throw failure; })));
        assertTrue(STORAGE.get(root).isPresent());
        assertTrue(composed.get(root).isEmpty());
        assertEquals("retried", failing.getOrCompute(root, () -> "retried"));
    }

    @Test
    void scalarCompositionCanBeFollowedByAnArrayAccessor() {
        IntFunction<String> request = i -> "item " + i;
        OfScalar<AtomicReference<Cache>, IntFunction<String>, Cache> cache =
                field(ref -> ref, context -> {
                    assertSame(request, context);
                    return new Cache();
                });
        var storage = cache.andThen(STORAGE);
        OfArray<AtomicReference<Cache>, IntFunction<String>, CharSequence> values =
                storage.andThen(ELEMENT);
        var root = new AtomicReference<Cache>();

        assertTrue(values.get(root, 0).isEmpty());
        assertNull(root.get());
        assertEquals("item 0", values.getOrCompute(root, 0, request));
        IntFunction<String> later = i -> "page " + i;
        assertEquals("page 1", values.getOrCompute(root, 1, later));
        assertEquals("item 0", values.getOrCompute(root, 0, later));
        assertEquals(ELEMENT.get(root.get().storage.get(), 0), values.get(root, 0));
    }

    @Test
    void arrayThenScalarUsesTheInstalledElementAsReceiver() {
        var rows = new AtomicReferenceArray<Storage>(2);
        var winner = new Storage();
        var loser = new Storage();
        Supplier<String> request = () -> "name";
        OfArray<AtomicReferenceArray<Storage>, Object, Storage> entries =
                array(ref -> ref, (receiver, index, context) -> {
                    assertSame(request, context);
                    assertEquals(1, index);
                    receiver.set(index, winner); // A competing candidate is installed first.
                    return loser;
                });
        OfArray<AtomicReferenceArray<Storage>, Supplier<String>, CharSequence> names =
                entries.andThen(TEXT);

        assertThrows(IndexOutOfBoundsException.class, () -> names.get(rows, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> names.getOrCompute(rows, 2, request));
        assertTrue(names.get(rows, 1).isEmpty());
        assertNull(rows.get(1));
        assertEquals("name", names.getOrCompute(rows, 1, request));
        assertEquals(Optional.of("name"), TEXT.get(winner));
        assertTrue(TEXT.get(loser).isEmpty());

        assertTrue(names.get(rows, 0).isEmpty());
        rows.set(0, winner);
        assertEquals(Optional.of("name"), names.get(rows, 0));
        assertEquals("name", names.getOrCompute(rows, 0, null));
    }

    @Test
    void serializedArrayThenScalarRetainsElementAfterFieldFailure() {
        var rows = new AtomicReferenceArray<Storage>(1);
        var monitor = new Object();
        var failure = new IllegalStateException();
        OfArray<AtomicReferenceArray<Storage>, Object, Storage> entries =
                array(ref -> ref, (_, _, _) -> {
                    assertTrue(Thread.holdsLock(monitor));
                    return new Storage();
                });
        var names = entries.andThen(TEXT);

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> names.getOrComputeSerialized(monitor, rows, 0, () -> {
                    assertTrue(Thread.holdsLock(monitor));
                    throw failure;
                })));
        Storage installed = entries.get(rows, 0).orElseThrow();
        assertTrue(names.get(rows, 0).isEmpty());
        assertEquals("retried", names.getOrComputeSerialized(monitor, rows, 0, () -> "retried"));
        assertEquals(Optional.of("retried"), TEXT.get(installed));
        assertEquals("retried", names.getOrComputeSerialized(null, rows, 0, null));
    }

    @Test
    void serializedScalarCoversBothStagesOnlyOnMiss() {
        var root = new Cache();
        var monitor = new Object();
        Supplier<String> request = () -> {
            assertTrue(Thread.holdsLock(monitor));
            return "name";
        };
        var first = storage((Supplier<String> context) -> {
            assertSame(request, context);
            assertTrue(Thread.holdsLock(monitor));
            return new Storage();
        });
        var composed = first.andThen(TEXT);
        assertThrows(NullPointerException.class,
                () -> composed.getOrComputeSerialized(null, root, null));
        assertEquals("name", composed.getOrComputeSerialized(monitor, root, request));
        assertEquals("name", composed.getOrComputeSerialized(null, root, null));
    }

    @Test
    void serializedArrayCoversBothStagesOnlyOnMiss() {
        var root = new Cache();
        var monitor = new Object();
        IntFunction<String> request = i -> {
            assertTrue(Thread.holdsLock(monitor));
            return "item " + i;
        };
        var first = storage((IntFunction<String> context) -> {
            assertSame(request, context);
            assertTrue(Thread.holdsLock(monitor));
            return new Storage();
        });
        var composed = first.andThen(ELEMENT);
        assertThrows(NullPointerException.class,
                () -> composed.getOrComputeSerialized(null, root, 1, null));
        assertEquals("item 1", composed.getOrComputeSerialized(monitor, root, 1, request));
        assertEquals("item 1", composed.getOrComputeSerialized(null, root, 1, null));
        assertTrue(composed.get(root, 0).isEmpty());
    }

    @Test
    void nullNextRejectedAtComposition() {
        assertThrows(NullPointerException.class,
                () -> STORAGE.andThen((OfScalar<Storage, Void, String>) null));
        assertThrows(NullPointerException.class,
                () -> STORAGE.andThen((OfArray<Storage, Void, String>) null));
        assertThrows(NullPointerException.class, () -> ELEMENT.andThen(null));
    }

    @Test
    void voidStagesShareANullContext() {
        OfScalar<Cache, Void, Storage> first = storage(context -> {
            assertNull(context);
            return new Storage();
        });
        OfScalar<Storage, Void, String> second = field(s -> s.text, context -> {
            assertNull(context);
            return "name";
        });
        assertEquals("name", first.andThen(second).getOrCompute(new Cache(), null));
    }
}
