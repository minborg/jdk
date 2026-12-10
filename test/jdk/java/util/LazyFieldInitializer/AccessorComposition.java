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
 * @summary Composed field initializers use the installed receiver and retry at missing fields
 * @enablePreview
 * @run junit AccessorComposition
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.LazyFieldInitializer;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class AccessorComposition {
    private static final class Cache {
        @ReflectiveAccessOnly
        private Storage storage;
    }

    private static final class Storage {
        @ReflectiveAccessOnly
        private String text;
        @ReflectiveAccessOnly
        private int count;
    }

    private static final LazyFieldInitializer<Cache, Storage> STORAGE =
            LazyFieldInitializer.of(Cache.class, Storage.class, "storage", cache -> new Storage());
    private static final LazyFieldInitializer<Storage, Integer> COUNT =
            LazyFieldInitializer.of(Storage.class, int.class, "count", storage -> 42);

    @Test
    void exposesIntegerAsNumber() {
        LazyFieldInitializer<Cache, Number> composed = STORAGE.andThen(COUNT);
        var receiver = new Cache();
        assertEquals(Optional.empty(), composed.get(receiver));
        assertEquals(Optional.empty(), STORAGE.get(receiver));
        assertEquals(42, composed.getOrCompute(receiver));
        assertEquals(Optional.of(42), COUNT.get(STORAGE.get(receiver).orElseThrow()));
        assertEquals(Optional.of(42), composed.get(receiver));
    }

    @Test
    void failureRetainsFirstStageAndRetriesMissingField() {
        var receiver = new Cache();
        var attempts = new AtomicInteger();
        var failure = new IllegalStateException();
        var next = LazyFieldInitializer.of(Storage.class, String.class, "text", storage -> {
            assertSame(STORAGE.get(receiver).orElseThrow(), storage);
            if (attempts.getAndIncrement() == 0) {
                throw failure;
            }
            return "value";
        });
        var composed = STORAGE.andThen(next);

        assertSame(failure, assertThrows(IllegalStateException.class, () -> composed.getOrCompute(receiver)));
        var installed = STORAGE.get(receiver).orElseThrow();
        assertTrue(composed.get(receiver).isEmpty());
        assertEquals("value", composed.getOrCompute(receiver));
        assertSame(installed, STORAGE.get(receiver).orElseThrow());
        assertEquals(Optional.of("value"), next.get(installed));
        assertEquals("value", composed.getOrCompute(receiver));
        assertEquals(2, attempts.get());
    }

    @Test
    void serializedMissCoversBothStages() {
        var monitor = new Object();
        var first = LazyFieldInitializer.of(Cache.class, Storage.class, "storage", cache -> {
            assertTrue(Thread.holdsLock(monitor));
            return new Storage();
        });
        var next = LazyFieldInitializer.of(Storage.class, String.class, "text", storage -> {
            assertTrue(Thread.holdsLock(monitor));
            return "value";
        });
        var composed = first.andThen(next);
        var receiver = new Cache();

        assertEquals("value", composed.getOrComputeSerialized(monitor, receiver));
        assertEquals("value", composed.getOrComputeSerialized(null, receiver));
    }

    @Test
    void rejectsNullNext() {
        assertThrows(NullPointerException.class, () -> STORAGE.andThen(null));
    }
}
