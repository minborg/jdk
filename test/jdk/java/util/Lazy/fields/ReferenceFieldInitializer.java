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
 * @library /test/lib
 * @enablePreview
 * @build support.ProtectedHolder
 * @run junit ReferenceFieldInitializer
 * @run junit/othervm -Djdk.reflect.useNativeAccessorOnly=true ReferenceFieldInitializer
 */

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;
import support.ProtectedHolder;

import static java.util.Lazy.Mode.RACE_TO_PUBLISH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ReferenceFieldInitializer {
    private static final long TIMEOUT = Utils.adjustTimeout(10_000);
    private static final Function<ProtectedHolder, String> COMPUTE_TEXT = _ -> "value";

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
        static final FieldInitializer<ProtectedHolder, String> TEXT =
                Lazy.ofField(RACE_TO_PUBLISH, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);

        @SuppressWarnings("unchecked")
        static FieldInitializer<ProtectedHolder, String> reflectiveInitializer() throws ReflectiveOperationException {
            return (FieldInitializer<ProtectedHolder, String>) fieldFactory().invoke(null,
                    RACE_TO_PUBLISH, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
        }

        static MethodHandle factoryHandle() throws ReflectiveOperationException {
            return MethodHandles.lookup().unreflect(fieldFactory());
        }
    }

    private static Method fieldFactory() throws NoSuchMethodException {
        return Lazy.class.getMethod("ofField", Lazy.Mode.class, Class.class, Class.class,
                String.class, Function.class);
    }

    @SuppressWarnings("unchecked")
    private static FieldInitializer<ProtectedHolder, String> invokeFactory(MethodHandle handle) throws Throwable {
        return (FieldInitializer<ProtectedHolder, String>) handle.invokeExact(
                RACE_TO_PUBLISH, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
    }

    private static void checkProtectedReceiver(FieldInitializer<ProtectedHolder, String> initializer) {
        assertThrows(ClassCastException.class, () -> initializer.get(new ProtectedHolder()));
        assertEquals("value", initializer.get(new Child()));
    }

    @Test
    void protectedReceiverIsCheckedBeforeReadingStorage() {
        checkProtectedReceiver(Child.TEXT);
    }

    @Test
    void protectedFieldUsesReflectiveCaller() throws ReflectiveOperationException {
        checkProtectedReceiver(Child.reflectiveInitializer());
        var factory = fieldFactory();
        var denied = assertThrows(InvocationTargetException.class, () -> factory.invoke(null,
                RACE_TO_PUBLISH, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT));
        assertInstanceOf(IllegalArgumentException.class, denied.getCause());
        assertThrows(IllegalArgumentException.class, () -> factory.invoke(null, RACE_TO_PUBLISH));
    }

    @Test
    void protectedFieldUsesMethodHandleLookupClass() throws Throwable {
        // The lookup in Child supplies access even when another class invokes the handle.
        checkProtectedReceiver(invokeFactory(Child.factoryHandle()));
        var denied = MethodHandles.lookup().unreflect(fieldFactory());
        assertThrows(IllegalArgumentException.class, () -> invokeFactory(denied));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise calls across erased type boundaries.
    void checkReceiverOnEveryAccess() {
        var calls = new AtomicInteger();
        FieldInitializer raw = Lazy.ofField(RACE_TO_PUBLISH,
                Holder.class, String.class, "text", holder -> {
                    calls.incrementAndGet();
                    return "value";
                });
        var receiver = new Holder();
        assertThrows(NullPointerException.class, () -> raw.get(null));
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
        assertEquals(0, calls.get());
        assertEquals("value", raw.get(receiver));
        assertEquals("value", raw.get(receiver));
        assertEquals(1, calls.get());
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
    }

    @Test
    void failedOrInvalidCandidateLeavesFieldAvailableForRetry() {
        var candidate = new AtomicReference<>();
        var initializer = Lazy.ofField(RACE_TO_PUBLISH,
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
                () -> initializer.get(receiver)));
        candidate.set(null);
        assertThrows(NullPointerException.class, () -> initializer.get(receiver));
        candidate.set(42);
        assertThrows(ClassCastException.class, () -> initializer.get(receiver));
        candidate.set("retry");
        assertEquals("retry", initializer.get(receiver));
        assertEquals("retry", initializer.get(receiver));
    }

    @Test
    void concurrentCandidatesReturnTheSamePublishedArray() throws Exception {
        var computing = new CountDownLatch(2);
        var candidates = new AtomicInteger();
        var initializer = Lazy.ofField(RACE_TO_PUBLISH,
                Holder.class, int[].class, "payload", holder -> {
                    rendezvous(computing);
                    return new int[] { candidates.incrementAndGet() };
                });
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> computeAndCheck(initializer, receiver));
            var second = pool.submit(() -> computeAndCheck(initializer, receiver));
            assertSame(first.get(), second.get());
            assertSame(first.get(), initializer.get(receiver));
        }
    }

    @Test
    void independentInitializersPublishOneValueClassCandidate() throws Exception {
        var computing = new CountDownLatch(2);
        var first = Lazy.ofField(RACE_TO_PUBLISH, Holder.class, Tag.class, "tag", holder -> {
            rendezvous(computing);
            return new Tag(1);
        });
        var second = Lazy.ofField(RACE_TO_PUBLISH, Holder.class, Tag.class, "tag", holder -> {
            rendezvous(computing);
            return new Tag(2);
        });
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> first.get(receiver));
            var b = pool.submit(() -> second.get(receiver));
            Tag winner = a.get();
            assertTrue(winner.value() == 1 || winner.value() == 2);
            assertEquals(winner, b.get());
            assertEquals(winner, first.get(receiver));
            assertEquals(winner, second.get(receiver));
        }
    }

    private static void rendezvous(CountDownLatch computing) {
        computing.countDown();
        try {
            assertTrue(computing.await(TIMEOUT, TimeUnit.MILLISECONDS));
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }

    private static int[] computeAndCheck(FieldInitializer<Holder, int[]> initializer, Holder receiver) {
        int[] installed = initializer.get(receiver);
        assertTrue(installed[0] == 1 || installed[0] == 2);
        return installed;
    }
}
