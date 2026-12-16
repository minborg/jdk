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
 * @summary Execution-mode field initializers hold the receiver's monitor and allow reentrant computation
 * @library /test/lib
 * @enablePreview
 * @run junit SerializedComputation
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.PUBLICATION;
import static java.util.Lazy.Mode.EXECUTION;
import static org.junit.jupiter.api.Assertions.*;

public class SerializedComputation {
    private static final long TIMEOUT = Utils.adjustTimeout(10_000);

    private static class Cell {
        @ReflectiveAccessOnly private Object serialized;
        @ReflectiveAccessOnly private Object nested;
        @ReflectiveAccessOnly private int number;
    }

    private static final class Child extends Cell {}

    @Test
    void computingFunctionHoldsReceiverMonitor() {
        var cell = new Cell();
        var reference = Lazy.ofField(EXECUTION, Cell.class, Boolean.class, "serialized", Thread::holdsLock);
        var primitive = Lazy.ofField(EXECUTION, Cell.class, int.class, "number", receiver -> {
            assertTrue(Thread.holdsLock(receiver));
            return 42;
        });
        assertTrue(reference.get(cell));
        assertEquals(42, primitive.get(cell));
    }

    @Test
    void receiverMonitorOwnerCanInitializeAheadOfBlockedCaller() throws Exception {
        var cell = new Cell();
        var initializer = Lazy.ofField(EXECUTION, Cell.class, Object.class, "serialized", _ -> new Object());
        var contender = new FutureTask<>(() -> initializer.get(cell));
        var owner = new FutureTask<>(() -> {
            synchronized (cell) {
                var thread = Thread.ofPlatform().daemon().start(contender);
                assertTrue(Utils.waitForCondition(
                        () -> thread.getState() == Thread.State.BLOCKED || contender.isDone(), TIMEOUT));
                assertFalse(contender.isDone(), "Contender initialized the field while its receiver was locked");
                return initializer.get(cell);
            }
        });
        Thread.ofPlatform().daemon().start(owner);
        assertSame(owner.get(TIMEOUT, TimeUnit.MILLISECONDS), contender.get(TIMEOUT, TimeUnit.MILLISECONDS));
    }

    @Test
    void primitiveWaiterRechecksAfterAcquiringMonitor() throws Exception {
        var cell = new Cell();
        var waiting = Lazy.ofField(EXECUTION, Cell.class, int.class, "number",
                _ -> fail("The value was installed while waiting for the monitor"));
        var publisher = Lazy.ofField(PUBLICATION, Cell.class, int.class, "number", _ -> 1234);
        var result = new FutureTask<>(() -> waiting.get(cell));
        synchronized (cell) {
            var thread = Thread.ofPlatform().daemon().start(result);
            assertTrue(Utils.waitForCondition(
                    () -> thread.getState() == Thread.State.BLOCKED || result.isDone(), TIMEOUT));
            assertFalse(result.isDone());
            assertEquals(1234, publisher.get(cell));
        }
        assertEquals(1234, result.get(TIMEOUT, TimeUnit.MILLISECONDS));
    }

    @Test
    void waiterObservesFirstInstallationAcrossInitializers() throws Exception {
        var receiver = new Child();
        var entered = new CountDownLatch(1);
        var waiterStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        Object result = new Object();
        var first = Lazy.ofField(EXECUTION, Cell.class, Object.class, "serialized", _ -> {
            calls.incrementAndGet();
            entered.countDown();
            await(release);
            return result;
        });
        var second = Lazy.ofField(EXECUTION, Child.class, Object.class, "serialized",
                _ -> fail("The first initializer must install the result"));
        var winner = new FutureTask<>(() -> first.get(receiver));
        var waiter = new FutureTask<>(() -> {
            waiterStarted.countDown();
            return second.get(receiver);
        });
        Thread.ofPlatform().daemon().start(winner);
        try {
            await(entered);
            Thread.ofPlatform().daemon().start(waiter);
            await(waiterStarted);
            assertThrows(TimeoutException.class,
                    () -> waiter.get(Utils.adjustTimeout(100), TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
        }
        assertSame(result, winner.get(TIMEOUT, TimeUnit.MILLISECONDS));
        assertSame(result, waiter.get(TIMEOUT, TimeUnit.MILLISECONDS));
        assertEquals(1, calls.get());
    }

    @Test
    void nestedInstallationSurvivesFailureThroughAnotherInitializer() {
        var receiver = new Child();
        var failure = new IllegalArgumentException();
        var nested = Lazy.ofField(EXECUTION, Cell.class, Integer.class, "serialized", _ -> 17);
        var outer = Lazy.ofField(EXECUTION, Child.class, Integer.class, "serialized", cell -> {
            assertEquals(17, nested.get(cell));
            throw failure;
        });
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> outer.get(receiver)));
        assertEquals(17, nested.get(receiver));
        assertEquals(17, outer.get(receiver));
    }

    @Test
    void racingInitializerPublishesDuringSerializedComputation() throws Exception {
        var receiver = new Child();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var winner = new Object();
        var observer = Lazy.ofField(EXECUTION, Cell.class, Object.class, "serialized",
                _ -> fail("Already installed"));
        var serialized = Lazy.ofField(EXECUTION, Cell.class, Object.class, "serialized", cell -> {
            entered.countDown();
            await(release);
            assertSame(winner, observer.get(cell));
            return new Object();
        });
        var racy = Lazy.ofField(PUBLICATION, Child.class, Object.class, "serialized", _ -> winner);
        var slow = new FutureTask<>(() -> serialized.get(receiver));
        Thread.ofPlatform().daemon().start(slow);
        try {
            await(entered);
            var fast = new FutureTask<>(() -> racy.get(receiver));
            Thread.ofPlatform().daemon().start(fast);
            assertSame(winner, fast.get(TIMEOUT, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
        }
        assertSame(winner, slow.get(TIMEOUT, TimeUnit.MILLISECONDS));
        assertSame(winner, serialized.get(receiver));
    }

    @Test
    void otherReceiversAndOtherFieldsAreIndependent() {
        var inner = Lazy.ofField(EXECUTION, Cell.class, String.class, "serialized", _ -> "inner");
        var otherField = Lazy.ofField(EXECUTION, Cell.class, String.class, "nested", _ -> "field");
        var outer = Lazy.ofField(EXECUTION, Cell.class, String.class, "serialized", cell ->
                inner.get(new Cell()) + otherField.get(cell));
        assertEquals("innerfield", outer.get(new Cell()));
    }

    @Test
    void failurePropagatesAndPermitsRetry() {
        var cell = new Cell();
        var attempts = new AtomicInteger();
        var failure = new IllegalArgumentException();
        var f = Lazy.ofField(EXECUTION, Cell.class, String.class, "serialized", _ -> {
            if (attempts.getAndIncrement() == 0) throw failure;
            return "value";
        });
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> f.get(cell)));
        assertEquals("value", f.get(cell));
        assertEquals("value", f.get(cell));
        assertEquals(2, attempts.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(TIMEOUT, TimeUnit.MILLISECONDS));
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }
}
