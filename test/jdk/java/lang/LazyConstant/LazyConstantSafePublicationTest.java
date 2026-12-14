/*
 * Copyright (c) 2025, 2026, Oracle and/or its affiliates. All rights reserved.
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

/* @test
 * @summary Check that a lazy supplier safely publishes its result
 * @library /test/lib
 * @enablePreview
 * @run junit LazyConstantSafePublicationTest
 */

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Lazy;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class LazyConstantSafePublicationTest {

    private static final int SIZE = 100_000;
    private static final int THREADS = Math.max(8, Runtime.getRuntime().availableProcessors());

    static final class Holder {
        // These are non-final fields but should be seen
        // fully initialized after the supplier publishes its result.
        int a, b, c, d, e;

        Holder() {
            a = b = c = d = e = 1;
        }
    }

    static final class Consumer implements Runnable {

        final List<Supplier<Holder>> suppliers;
        final AtomicInteger publishedCount;
        final int[] observations = new int[SIZE];
        int i = 0;

        Consumer(List<Supplier<Holder>> suppliers, AtomicInteger publishedCount) {
            this.suppliers = suppliers;
            this.publishedCount = publishedCount;
        }

        @Override
        public void run() {
            for (; i < SIZE; i++) {
                // Opaque polling lets the producer initialize the supplier without
                // providing a separate happens-before edge for the holder's fields.
                while (publishedCount.getOpaque() <= i) {
                    Thread.onSpinWait();
                }
                Holder h = suppliers.get(i).get();
                int a = h.a;
                int b = h.b;
                int c = h.c;
                int d = h.d;
                int e = h.e;
                observations[i] = a + (b << 1) + (c << 2) + (d << 3) + (e << 4);
            }
        }
    }

    static final class Producer implements Runnable {

        final List<Supplier<Holder>> suppliers;
        final AtomicInteger publishedCount;

        Producer(List<Supplier<Holder>> suppliers, AtomicInteger publishedCount) {
            this.suppliers = suppliers;
            this.publishedCount = publishedCount;
        }

        @Override
        public void run() {
            long deadlineNs = System.nanoTime();
            for (int i = 0; i < SIZE; i++) {
                suppliers.get(i).get();
                publishedCount.setOpaque(i + 1);
                deadlineNs += Utils.adjustTimeout(1000L);
                while (System.nanoTime() < deadlineNs) {
                    Thread.onSpinWait();
                }
            }
        }
    }

    @Test
    void mainTest() {
        List<Supplier<Holder>> suppliers = IntStream.range(0, SIZE)
                .mapToObj(_ -> Lazy.ofSupplier(Holder::new))
                .toList();
        AtomicInteger publishedCount = new AtomicInteger();
        List<Consumer> consumers = IntStream.range(0, THREADS)
                .mapToObj(_ -> new Consumer(suppliers, publishedCount))
                .toList();

        List<Thread> consumersThreads = IntStream.range(0, THREADS)
                .mapToObj(i -> Thread.ofPlatform()
                        .name("Consumer Thread " + i)
                        .start(consumers.get(i)))
                .toList();

        Producer producer = new Producer(suppliers, publishedCount);

        Thread producerThread = Thread.ofPlatform()
                .name("Producer Thread")
                .start(producer);

        join(publishedCount, consumers, producerThread);
        join(publishedCount, consumers, consumersThreads.toArray(Thread[]::new));

        int[] histogram = new int[32];
        for (Consumer consumer : consumers) {
            for (int i = 0; i < SIZE; i++) {
                histogram[consumer.observations[i]]++;
            }
        }

        // unless a = 1, ..., e = 1, zero observations should be seen
        for (int i = 0; i < 31; i++) {
            assertEquals(0, histogram[i]);
        }
        // a = 1, ..., e = 1 : index 2^5-1 = 31
        // All observations should end up in this bucket
        assertEquals(THREADS * SIZE, histogram[31]);
    }

    static void join(AtomicInteger publishedCount, List<Consumer> consumers, Thread... threads) {
        try {
            for (Thread t:threads) {
                long deadline = System.nanoTime() + Utils.adjustTimeout(TimeUnit.MINUTES.toNanos(4));
                while (t.isAlive()) {
                    t.join(TimeUnit.SECONDS.toMillis(20));
                    if (t.isAlive()) {
                        String stack = Arrays.stream(t.getStackTrace())
                                .map(Objects::toString)
                                .collect(Collectors.joining(System.lineSeparator()));
                        System.err.println(t + ": " + stack);
                        for (int i = 0; i < consumers.size(); i++) {
                            System.err.println("Consumer " + i + ": " + consumers.get(i).i);
                        }
                    }
                    if (System.nanoTime() > deadline) {
                        fail("Giving up! Supplier results published: " + publishedCount.getOpaque());
                    }
                }
            }
        } catch (InterruptedException ie) {
            fail(ie);
        }
    }
}
