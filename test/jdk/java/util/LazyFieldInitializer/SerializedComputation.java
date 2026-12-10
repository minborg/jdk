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
 * @summary Serialized field initialization holds the monitor through publication and retries failures
 * @enablePreview
 * @run junit SerializedComputation
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.LazyFieldInitializer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class SerializedComputation {
    private static final String VALUE = "installed";
    private static final int TIMEOUT_SECONDS = 10;

    @Test
    void waiterObservesPublicationWithoutComputing() throws Exception {
        var cell = new Cell();
        var candidateReady = new CountDownLatch(1);
        var allowPublication = new CountDownLatch(1);
        cell.computingFunction = () -> {
            candidateReady.countDown();
            await(allowPublication);
            return VALUE;
        };

        var first = new FutureTask<>(cell::read);
        var second = new FutureTask<>(cell::read);
        Thread.ofPlatform().daemon().start(first);
        try {
            await(candidateReady);
            Thread waiter = Thread.ofPlatform().daemon().start(second);
            long start = System.nanoTime();
            while (waiter.getState() != Thread.State.BLOCKED) {
                assertFalse(second.isDone(), "Waiter completed before publication");
                assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS),
                        "Waiter did not block on the monitor");
                Thread.sleep(1);
            }
            assertEquals(1, cell.attempts.get());
        } finally {
            allowPublication.countDown();
        }
        assertSame(VALUE, first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(VALUE, second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, cell.attempts.get());
    }

    @Test
    void failurePropagatesAndPermitsRetry() {
        var cell = new Cell();
        var failure = new RuntimeException("first attempt");
        cell.computingFunction = () -> {
            if (cell.attempts.get() == 1) {
                throw failure;
            }
            return VALUE;
        };
        assertSame(failure, assertThrows(RuntimeException.class, cell::read));
        assertTrue(Cell.FIELD.get(cell).isEmpty());
        assertSame(VALUE, cell.read());
        assertSame(VALUE, cell.read());
        assertEquals(2, cell.attempts.get());
    }

    @Test
    void publishedValueDoesNotAcquireMonitor() throws Exception {
        var cell = new Cell();
        assertSame(VALUE, cell.read());
        var result = new FutureTask<>(cell::read);
        synchronized (cell.monitor) {
            Thread.ofPlatform().daemon().start(result);
            assertSame(VALUE, result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertEquals(1, cell.attempts.get());
    }

    @Test
    void invalidMonitorsAreRejectedOnlyOnInitialMiss() {
        var cell = new Cell();
        Object valueMonitor = new ValueMonitor();
        assertThrows(NullPointerException.class, () -> Cell.FIELD.getOrComputeSerialized(null, cell));
        assertThrows(IdentityException.class, () -> Cell.FIELD.getOrComputeSerialized(valueMonitor, cell));
        assertEquals(0, cell.attempts.get());
        assertSame(VALUE, cell.read());
        assertSame(VALUE, Cell.FIELD.getOrComputeSerialized(null, cell));
        assertSame(VALUE, Cell.FIELD.getOrComputeSerialized(valueMonitor, cell));
        assertEquals(1, cell.attempts.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "Timed out waiting for worker");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static value class ValueMonitor { }

    private static final class Cell {
        static final LazyFieldInitializer<Cell, String> FIELD =
                LazyFieldInitializer.of(Cell.class, String.class, "value", Cell::compute);

        final Object monitor = new Object();
        final AtomicInteger attempts = new AtomicInteger();
        Supplier<String> computingFunction = () -> VALUE;

        @ReflectiveAccessOnly
        private String value;

        String read() {
            return FIELD.getOrComputeSerialized(monitor, this);
        }

        private String compute() {
            assertTrue(Thread.holdsLock(monitor), "Computation must hold the monitor");
            attempts.incrementAndGet();
            return computingFunction.get();
        }
    }
}
