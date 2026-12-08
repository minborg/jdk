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
 * @summary Reference field initializers check receivers and candidates and publish one winner
 * @enablePreview
 * @build support.ProtectedHolder
 * @run junit ReferenceFieldInitializer
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.LazyInitializers;
import java.util.LazyInitializers.OfScalar;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import support.ProtectedHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ReferenceFieldInitializer {
    static class Holder {
        @ReflectiveAccessOnly
        private String text;
        @ReflectiveAccessOnly
        private int[] payload;
        @ReflectiveAccessOnly
        private Tag tag;
    }

    value record Tag(int value) {}

    static class Child extends ProtectedHolder {
        static final OfScalar<ProtectedHolder, Void, String> TEXT =
                LazyInitializers.ofField(ProtectedHolder.class, String.class, "text", Void.class,
                        (_, _) -> "value");
    }

    @Test
    void protectedReceiverIsCheckedBeforeReadingStorage() {
        var parent = new ProtectedHolder();
        assertThrows(ClassCastException.class, () -> Child.TEXT.get(parent));
        assertThrows(ClassCastException.class, () -> Child.TEXT.getOrCompute(parent, null));
        var child = new Child();
        assertEquals("value", Child.TEXT.getOrCompute(child, null));
        assertEquals(Optional.of("value"), Child.TEXT.get(child));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise calls across erased type boundaries.
    void checkReceiverOnEveryAccessAndContextOnlyOnMiss() {
        var calls = new AtomicInteger();
        OfScalar raw = LazyInitializers.ofField(Holder.class, String.class, "text",
                String.class, (_, context) -> {
                    calls.incrementAndGet();
                    return context;
                });
        var receiver = new Holder();
        assertEquals(Optional.empty(), raw.get(receiver));
        assertThrows(NullPointerException.class, () -> raw.get(null));
        assertThrows(NullPointerException.class, () -> raw.getOrCompute(null, "value"));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(receiver, 42));
        assertEquals(0, calls.get());
        assertEquals("value", raw.getOrCompute(receiver, "value"));
        assertEquals("value", raw.getOrCompute(receiver, 42));
        assertEquals("value", raw.getOrComputeSerialized(null, receiver, 42));
        assertEquals(1, calls.get());
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(new Object(), "value"));
    }

    @Test
    void failedOrInvalidCandidateLeavesFieldAvailableForRetry() {
        OfScalar<Holder, Object, Object> initializer = LazyInitializers.ofField(
                Holder.class, Object.class, "text", Object.class, (_, candidate) -> {
                    if (candidate instanceof RuntimeException ex) {
                        throw ex;
                    }
                    return candidate;
                });
        var receiver = new Holder();
        var failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> initializer.getOrCompute(receiver, failure)));
        assertThrows(IllegalArgumentException.class, () -> initializer.getOrCompute(receiver, null));
        assertThrows(ClassCastException.class, () -> initializer.getOrCompute(receiver, 42));
        assertTrue(initializer.get(receiver).isEmpty());
        assertEquals("retry", initializer.getOrComputeSerialized(this, receiver, "retry"));
        assertEquals(Optional.of("retry"), initializer.get(receiver));
    }

    @Test
    void concurrentCandidatesReturnTheSamePublishedArray() throws Exception {
        var computing = new CountDownLatch(2);
        OfScalar<Holder, Integer, int[]> initializer = LazyInitializers.ofField(
                Holder.class, int[].class, "payload", Integer.class, (_, value) -> {
                    rendezvous(computing);
                    // Both threads passed the initial read. Populate each candidate after the barrier.
                    return new int[] { value };
                });
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> computeAndCheck(initializer, receiver, 1));
            var second = pool.submit(() -> computeAndCheck(initializer, receiver, 2));
            assertSame(first.get(), second.get());
            assertSame(first.get(), initializer.get(receiver).orElseThrow());
        }
    }

    @Test
    void independentInitializersPublishOneValueClassCandidate() throws Exception {
        var computing = new CountDownLatch(2);
        OfScalar.Computer<Holder, Integer, Tag> computer = (_, value) -> {
            rendezvous(computing);
            return new Tag(value);
        };
        var first = LazyInitializers.ofField(Holder.class, Tag.class, "tag", Integer.class, computer);
        var second = LazyInitializers.ofField(Holder.class, Tag.class, "tag", Integer.class, computer);
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> first.getOrCompute(receiver, 1));
            var b = pool.submit(() -> second.getOrCompute(receiver, 2));
            Tag winner = a.get();
            assertTrue(winner.value() == 1 || winner.value() == 2);
            assertEquals(winner, b.get());
            assertEquals(winner, first.get(receiver).orElseThrow());
            assertEquals(winner, second.get(receiver).orElseThrow());
        }
    }

    private static void rendezvous(CountDownLatch computing) {
        computing.countDown();
        try {
            assertTrue(computing.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }

    private static int[] computeAndCheck(OfScalar<Holder, Integer, int[]> initializer,
                                         Holder receiver, int value) {
        int[] installed = initializer.getOrCompute(receiver, value);
        assertTrue(installed[0] == 1 || installed[0] == 2);
        return installed;
    }
}
