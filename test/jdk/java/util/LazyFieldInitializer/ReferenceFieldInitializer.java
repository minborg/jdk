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
import java.util.LazyFieldInitializer;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
        static final LazyFieldInitializer<ProtectedHolder, String> TEXT =
                LazyFieldInitializer.of(ProtectedHolder.class, String.class, "text",
                        _ -> "value");
    }

    @Test
    void protectedReceiverIsCheckedBeforeReadingStorage() {
        var parent = new ProtectedHolder();
        assertThrows(ClassCastException.class, () -> Child.TEXT.get(parent));
        assertThrows(ClassCastException.class, () -> Child.TEXT.getOrCompute(parent));
        var child = new Child();
        assertEquals("value", Child.TEXT.getOrCompute(child));
        assertEquals(Optional.of("value"), Child.TEXT.get(child));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise calls across erased type boundaries.
    void checkReceiverOnEveryAccess() {
        var calls = new AtomicInteger();
        LazyFieldInitializer raw = LazyFieldInitializer.of(
                Holder.class, String.class, "text", holder -> {
                    calls.incrementAndGet();
                    return "value";
                });
        var receiver = new Holder();
        assertEquals(Optional.empty(), raw.get(receiver));
        assertThrows(NullPointerException.class, () -> raw.get(null));
        assertThrows(NullPointerException.class, () -> raw.getOrCompute(null));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(new Object()));
        assertEquals(0, calls.get());
        assertEquals("value", raw.getOrCompute(receiver));
        assertEquals("value", raw.getOrComputeSerialized(null, receiver));
        assertEquals(1, calls.get());
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(new Object()));
    }

    @Test
    void failedOrInvalidCandidateLeavesFieldAvailableForRetry() {
        var candidate = new AtomicReference<>();
        var initializer = LazyFieldInitializer.of(
                Holder.class, Object.class, "text", holder -> {
                    var value = candidate.get();
                    if (value instanceof RuntimeException ex) {
                        throw ex;
                    }
                    return value;
                });
        var receiver = new Holder();
        var failure = new IllegalStateException();
        candidate.set(failure);
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> initializer.getOrCompute(receiver)));
        candidate.set(null);
        assertThrows(IllegalArgumentException.class, () -> initializer.getOrCompute(receiver));
        candidate.set(42);
        assertThrows(ClassCastException.class, () -> initializer.getOrCompute(receiver));
        assertTrue(initializer.get(receiver).isEmpty());
        candidate.set("retry");
        assertEquals("retry", initializer.getOrComputeSerialized(this, receiver));
        assertEquals(Optional.of("retry"), initializer.get(receiver));
    }

    @Test
    void concurrentCandidatesReturnTheSamePublishedArray() throws Exception {
        var computing = new CountDownLatch(2);
        var candidates = new AtomicInteger();
        var initializer = LazyFieldInitializer.of(
                Holder.class, int[].class, "payload", holder -> {
                    rendezvous(computing);
                    return new int[] { candidates.incrementAndGet() };
                });
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> computeAndCheck(initializer, receiver));
            var second = pool.submit(() -> computeAndCheck(initializer, receiver));
            assertSame(first.get(), second.get());
            assertSame(first.get(), initializer.get(receiver).orElseThrow());
        }
    }

    @Test
    void independentInitializersPublishOneValueClassCandidate() throws Exception {
        var computing = new CountDownLatch(2);
        var first = LazyFieldInitializer.of(Holder.class, Tag.class, "tag", holder -> {
            rendezvous(computing);
            return new Tag(1);
        });
        var second = LazyFieldInitializer.of(Holder.class, Tag.class, "tag", holder -> {
            rendezvous(computing);
            return new Tag(2);
        });
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> first.getOrCompute(receiver));
            var b = pool.submit(() -> second.getOrCompute(receiver));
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

    private static int[] computeAndCheck(LazyFieldInitializer<Holder, int[]> initializer,
                                         Holder receiver) {
        int[] installed = initializer.getOrCompute(receiver);
        assertTrue(installed[0] == 1 || installed[0] == 2);
        return installed;
    }
}
