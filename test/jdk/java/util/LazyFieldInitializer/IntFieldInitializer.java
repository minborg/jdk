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
 * @summary Instance int initializers validate, publish and observe nonzero Integer values
 * @enablePreview
 * @run junit IntFieldInitializer
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.LazyFieldInitializer;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class IntFieldInitializer {
    static class Holder {
        @ReflectiveAccessOnly
        private int value;
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"}) // Exercise erased calls and candidate checks.
    void validationAndRetry() {
        var receiver = new Holder();
        var calls = new AtomicInteger();
        var candidate = new AtomicReference<>();
        Function<Holder, Object> computingFunction = holder -> {
            calls.incrementAndGet();
            return candidate.get();
        };
        LazyFieldInitializer raw = LazyFieldInitializer.of(
                Holder.class, int.class, "value", (Function) computingFunction);
        assertEquals(Optional.empty(), raw.get(receiver));
        assertThrows(NullPointerException.class, () -> raw.get(null));
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(new Object()));
        assertEquals(0, calls.get());
        assertThrows(NullPointerException.class, () -> raw.getOrCompute(receiver));
        candidate.set(42L);
        assertThrows(ClassCastException.class, () -> raw.getOrCompute(receiver));
        candidate.set(0);
        assertThrows(IllegalArgumentException.class, () -> raw.getOrCompute(receiver));
        assertEquals(Optional.empty(), raw.get(receiver));
        candidate.set(Integer.MIN_VALUE);
        assertEquals(Integer.MIN_VALUE, raw.getOrComputeSerialized(this, receiver));
        assertEquals(Optional.of(Integer.MIN_VALUE), raw.get(receiver));
        assertEquals(Integer.MIN_VALUE, raw.getOrCompute(receiver));
        assertEquals(Integer.MIN_VALUE, raw.getOrComputeSerialized(null, receiver));
        assertEquals(4, calls.get());
    }

    @Test
    void racingInitializersAcquireTheWinnersData() throws Exception {
        var receiver = new Holder();
        var computing = new CountDownLatch(2);
        int[] writes = new int[2];
        IntUnaryOperator compute = id -> {
            computing.countDown();
            try {
                assertTrue(computing.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                throw new AssertionError(ex);
            }
            // These writes follow the rendezvous. The loser must acquire the winner's write.
            int candidate = 1000 + id;
            writes[id] = candidate;
            return candidate;
        };
        var first = LazyFieldInitializer.of(Holder.class, int.class, "value", holder -> compute.applyAsInt(0));
        var second = LazyFieldInitializer.of(Holder.class, Integer.class, "value", holder -> compute.applyAsInt(1));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> computeAndCheck(first, receiver, writes));
            var b = pool.submit(() -> computeAndCheck(second, receiver, writes));
            int winner = a.get();
            assertEquals(winner, b.get());
            assertEquals(Optional.of(winner), first.get(receiver));
            assertEquals(Optional.of(winner), second.get(receiver));
        }
    }

    private static int computeAndCheck(LazyFieldInitializer<Holder, Integer> initializer,
                                       Holder receiver, int[] writes) {
        int winner = initializer.getOrCompute(receiver);
        assertTrue(winner == 1000 || winner == 1001);
        assertEquals(winner, writes[winner - 1000]);
        return winner;
    }
}
