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
 * @summary Check plain int specialization, receiver validation, and publication of nonzero values
 * @library /test/lib
 * @enablePreview
 * @build support.ProtectedHolder
 * @run junit IntFieldInitializer
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import support.ProtectedHolder;

import static java.util.Lazy.Mode.EXECUTION;
import static java.util.Lazy.Mode.NONE;
import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class IntFieldInitializer {
    private static final long TIMEOUT = Utils.adjustTimeout(10_000);

    static class Holder {
        @ReflectiveAccessOnly
        private int value;
        @ReflectiveAccessOnly
        protected int count;
        @ReflectiveAccessOnly
        private Integer boxed;
        @ReflectiveAccessOnly
        private long other;
    }

    static class Child extends ProtectedHolder {
        static FieldInitializer<ProtectedHolder, Integer> countInitializer(Lazy.Mode mode) {
            return Lazy.ofField(mode, ProtectedHolder.class, int.class, "count", _ -> 42);
        }

        static FieldInitializer<Grandchild, Integer> narrowInitializer(Lazy.Mode mode) {
            return Lazy.ofField(mode, Grandchild.class, int.class, "count", _ -> 43);
        }
    }

    static class Grandchild extends Child {
        static FieldInitializer<ProtectedHolder, Integer> restrictedInitializer(Lazy.Mode mode) {
            return Lazy.ofField(mode, ProtectedHolder.class, int.class, "count", _ -> 44);
        }
    }

    @Test
    void specializesPlainInt() {
        var plain = Lazy.ofField(NONE, Holder.class, int.class, "value", _ -> 1);
        var specialized = plain.getClass();
        assertEquals("PlainIntPrimitiveFieldInitializer", specialized.getSimpleName());
        assertSame(specialized, Lazy.ofField(NONE, Holder.class, Integer.class, "value", _ -> 1).getClass());

        // A protected field in the caller's package needs no additional receiver check.
        assertSame(specialized, Lazy.ofField(NONE, Holder.class, int.class, "count", _ -> 1).getClass());

        assertNotSame(specialized, Lazy.ofField(NONE, Holder.class, Integer.class, "boxed", _ -> 1).getClass());
        assertNotSame(specialized, Lazy.ofField(NONE, Holder.class, long.class, "other", _ -> 1L).getClass());
        assertNotSame(specialized, Lazy.ofField(PUBLICATION, Holder.class, int.class, "value", _ -> 1).getClass());
        assertNotSame(specialized, Lazy.ofField(EXECUTION, Holder.class, int.class, "value", _ -> 1).getClass());
        assertNotSame(specialized, Lazy.ofField(Holder.class, int.class, "value", _ -> 1).getClass());
    }

    @ParameterizedTest
    @EnumSource(value = Lazy.Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    @SuppressWarnings({"rawtypes", "unchecked"}) // Bypass the narrower owner's static type.
    void protectedReceiverCheck(Lazy.Mode mode) {
        var initializer = Child.countInitializer(mode);
        assertThrows(NullPointerException.class, () -> initializer.get(null));
        assertThrows(ClassCastException.class, () -> initializer.get(new ProtectedHolder()));

        var child = new Child();
        var grandchild = new Grandchild();
        var restricted = Grandchild.restrictedInitializer(mode);
        FieldInitializer narrow = Child.narrowInitializer(mode);
        // A Grandchild owner already enforces Child's protected receiver constraint.
        var direct = Lazy.ofField(mode, Holder.class, int.class, "count", _ -> 1);
        assertSame(direct.getClass(), narrow.getClass());
        assertNotSame(direct.getClass(), initializer.getClass());
        assertThrows(NullPointerException.class, () -> narrow.get(null));
        // The caller constraint and the requested owner each apply before the load.
        assertThrows(ClassCastException.class, () -> restricted.get(child));
        assertThrows(ClassCastException.class, () -> narrow.get(child));
        assertEquals(42, initializer.get(child));
        assertThrows(ClassCastException.class, () -> restricted.get(child));
        assertThrows(ClassCastException.class, () -> narrow.get(child));
        assertEquals(44, restricted.get(grandchild));
        assertEquals(44, narrow.get(grandchild));
        assertEquals(44, initializer.get(grandchild));
    }

    @ParameterizedTest
    @EnumSource(value = Lazy.Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise erased calls and candidate checks.
    void validationAndRetry(Lazy.Mode mode) {
        var receiver = new Holder();
        var calls = new AtomicInteger();
        var candidate = new AtomicReference<>();
        Function<Holder, Object> computingFunction = holder -> {
            calls.incrementAndGet();
            return candidate.get();
        };
        FieldInitializer raw = Lazy.ofField(mode,
                Holder.class, int.class, "value", (Function) computingFunction);
        assertThrows(NullPointerException.class, () -> raw.get(null));
        Object wrongReceiver = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("Receiver validation must not call toString()");
            }
        };
        assertThrows(ClassCastException.class, () -> raw.get(wrongReceiver));
        assertEquals(0, calls.get());
        assertThrows(NullPointerException.class, () -> raw.get(receiver));
        candidate.set(42L);
        assertThrows(ClassCastException.class, () -> raw.get(receiver));
        candidate.set(0);
        assertThrows(IllegalArgumentException.class, () -> raw.get(receiver));
        candidate.set(Integer.MIN_VALUE);
        assertEquals(Integer.MIN_VALUE, raw.get(receiver));
        assertEquals(Integer.MIN_VALUE, raw.get(receiver));
        assertEquals(4, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Lazy.Mode.class, names = {"PUBLICATION", "EXECUTION"})
    void racingInitializersAcquireTheWinnersData(Lazy.Mode mode) throws Exception {
        var receiver = new Holder();
        var computing = new CountDownLatch(2);
        int[] writes = new int[2];
        IntUnaryOperator compute = id -> {
            computing.countDown();
            try {
                assertTrue(computing.await(TIMEOUT, TimeUnit.MILLISECONDS));
            } catch (InterruptedException ex) {
                throw new AssertionError(ex);
            }
            // These writes follow the rendezvous. The loser must acquire the winner's write.
            int candidate = 1000 + id;
            writes[id] = candidate;
            return candidate;
        };
        var first = Lazy.ofField(mode, Holder.class, int.class, "value", holder -> compute.applyAsInt(0));
        var second = Lazy.ofField(PUBLICATION, Holder.class, Integer.class, "value", holder -> compute.applyAsInt(1));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> computeAndCheck(first, receiver, writes));
            var b = pool.submit(() -> computeAndCheck(second, receiver, writes));
            int winner = a.get();
            assertEquals(winner, b.get());
            assertEquals(winner, first.get(receiver));
            assertEquals(winner, second.get(receiver));
        }
    }

    private static int computeAndCheck(FieldInitializer<Holder, Integer> initializer, Holder receiver, int[] writes) {
        int winner = initializer.get(receiver);
        assertTrue(winner == 1000 || winner == 1001);
        assertEquals(winner, writes[winner - 1000]);
        return winner;
    }
}
