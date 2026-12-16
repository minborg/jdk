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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import support.ProtectedHolder;

import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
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
        static final FieldInitializer<ProtectedHolder, String> DEFAULT_TEXT =
                Lazy.ofField(ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
        static FieldInitializer<ProtectedHolder, String> textInitializer(Lazy.Mode mode) {
            return Lazy.ofField(mode, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
        }

        static FieldInitializer<Child, String> ownTextInitializer(Lazy.Mode mode) {
            return Lazy.ofField(mode, Child.class, String.class, "text", COMPUTE_TEXT);
        }

        @SuppressWarnings("unchecked")
        static FieldInitializer<ProtectedHolder, String> reflectiveInitializer(Method factory, Object... args)
                throws ReflectiveOperationException {
            return (FieldInitializer<ProtectedHolder, String>) factory.invoke(null, args);
        }

        static MethodHandle factoryHandle(Method factory) throws IllegalAccessException {
            return MethodHandles.lookup().unreflect(factory);
        }
    }

    private static Method fieldFactory(boolean explicitMode) throws NoSuchMethodException {
        return explicitMode
                ? Lazy.class.getMethod("ofField", Lazy.Mode.class, Class.class, Class.class, String.class, Function.class)
                : Lazy.class.getMethod("ofField", Class.class, Class.class, String.class, Function.class);
    }

    @SuppressWarnings("unchecked")
    private static FieldInitializer<ProtectedHolder, String> invokeFactory(MethodHandle handle, boolean explicitMode)
            throws Throwable {
        if (explicitMode) {
            return (FieldInitializer<ProtectedHolder, String>) handle.invokeExact(
                    PUBLICATION, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
        }
        return (FieldInitializer<ProtectedHolder, String>) handle.invokeExact(
                ProtectedHolder.class, String.class, "text", COMPUTE_TEXT);
    }

    private static void checkProtectedReceiver(FieldInitializer<ProtectedHolder, String> initializer) {
        assertThrows(NullPointerException.class, () -> initializer.get(null));
        assertThrows(ClassCastException.class, () -> initializer.get(new ProtectedHolder()));
        var child = new Child();
        assertEquals("value", initializer.get(child));
        assertEquals("value", initializer.get(child));
    }

    @Test
    void protectedReceiverIsCheckedBeforeReadingStorage() {
        checkProtectedReceiver(Child.DEFAULT_TEXT);
        for (var mode : new Lazy.Mode[] { Lazy.Mode.NONE, PUBLICATION, Lazy.Mode.EXECUTION }) {
            var broad = Child.textInitializer(mode);
            checkProtectedReceiver(broad);
            // When the owner is the caller, the ordinary owner check suffices.
            var own = Child.ownTextInitializer(mode);
            var direct = Lazy.ofField(mode, Holder.class, String.class, "text", _ -> "value");
            assertSame(direct.getClass(), own.getClass());
            assertNotSame(direct.getClass(), broad.getClass());
            assertEquals("value", own.get(new Child()));
        }
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(ProtectedHolder.class, String.class, "text", COMPUTE_TEXT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void protectedFieldUsesReflectiveCaller(boolean explicitMode) throws ReflectiveOperationException {
        var factory = fieldFactory(explicitMode);
        Object[] args = explicitMode
                ? new Object[] { PUBLICATION, ProtectedHolder.class, String.class, "text", COMPUTE_TEXT }
                : new Object[] { ProtectedHolder.class, String.class, "text", COMPUTE_TEXT };
        checkProtectedReceiver(Child.reflectiveInitializer(factory, args));
        var denied = assertThrows(InvocationTargetException.class, () -> factory.invoke(null, args));
        assertInstanceOf(IllegalArgumentException.class, denied.getCause());
        assertThrows(IllegalArgumentException.class, () -> factory.invoke(null, PUBLICATION));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void protectedFieldUsesMethodHandleLookupClass(boolean explicitMode) throws Throwable {
        // The lookup in Child supplies access even when another class invokes the handle.
        var factory = fieldFactory(explicitMode);
        checkProtectedReceiver(invokeFactory(Child.factoryHandle(factory), explicitMode));
        var denied = MethodHandles.lookup().unreflect(factory);
        assertThrows(IllegalArgumentException.class, () -> invokeFactory(denied, explicitMode));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise calls across erased type boundaries.
    void checkReceiverOnEveryAccess() {
        var calls = new AtomicInteger();
        FieldInitializer raw = Lazy.ofField(PUBLICATION,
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedOrInvalidCandidateLeavesFieldAvailableForRetry(boolean explicitMode) {
        var candidate = new AtomicReference<>();
        Function<Holder, Object> compute = holder -> {
            var value = candidate.get();
            if (value instanceof RuntimeException ex) {
                throw ex;
            }
            return value;
        };
        var initializer = explicitMode
                ? Lazy.ofField(PUBLICATION, Holder.class, Object.class, "text", compute)
                : Lazy.ofField(Holder.class, Object.class, "text", compute);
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentCandidatesReturnTheSamePublishedArray(boolean explicitMode) throws Exception {
        var computing = new CountDownLatch(2);
        var candidates = new AtomicInteger();
        Function<Holder, int[]> compute = holder -> {
            rendezvous(computing);
            return new int[] { candidates.incrementAndGet() };
        };
        var initializer = explicitMode
                ? Lazy.ofField(PUBLICATION, Holder.class, int[].class, "payload", compute)
                : Lazy.ofField(Holder.class, int[].class, "payload", compute);
        var receiver = new Holder();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> computeAndCheck(initializer, receiver));
            var second = pool.submit(() -> computeAndCheck(initializer, receiver));
            assertSame(first.get(), second.get());
            assertSame(first.get(), initializer.get(receiver));
            assertEquals(2, candidates.get());
        }
    }

    @ParameterizedTest
    @EnumSource(value = Lazy.Mode.class, names = {"PUBLICATION", "EXECUTION"})
    void independentInitializersPublishOneValueClassCandidate(Lazy.Mode mode) throws Exception {
        var computing = new CountDownLatch(2);
        var first = Lazy.ofField(PUBLICATION, Holder.class, Tag.class, "tag", holder -> {
            rendezvous(computing);
            return new Tag(1);
        });
        var second = Lazy.ofField(mode, Holder.class, Tag.class, "tag", holder -> {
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
