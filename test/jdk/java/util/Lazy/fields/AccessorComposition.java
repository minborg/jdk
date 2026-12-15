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
 * @summary Field initializers compose with compatible receiver and result types and preserve stage order and failures
 * @enablePreview
 * @run junit AccessorComposition
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.RACE_TO_PUBLISH;
import static java.util.Lazy.Mode.SERIALIZED;
import static org.junit.jupiter.api.Assertions.*;

public class AccessorComposition {
    private static final class Cache {
        @ReflectiveAccessOnly
        private LocalStorage storage;
    }

    private static class Storage {
        @ReflectiveAccessOnly
        private String text;
        @ReflectiveAccessOnly
        private int count;
    }

    private static final class LocalStorage extends Storage { }

    private static final FieldInitializer<Cache, LocalStorage> STORAGE =
            Lazy.ofField(RACE_TO_PUBLISH, Cache.class, LocalStorage.class, "storage", cache -> new LocalStorage());
    private static final FieldInitializer<Storage, Integer> COUNT =
            Lazy.ofField(SERIALIZED, Storage.class, int.class, "count", storage -> 42);

    @Test
    void acceptsReceiverSupertypeAndExposesIntegerAsNumber() {
        FieldInitializer<Cache, Number> composed = STORAGE.andThen(COUNT);
        var receiver = new Cache();
        Number value = composed.get(receiver);
        assertInstanceOf(Integer.class, value);
        assertEquals(42, value);
        assertEquals(42, COUNT.get(STORAGE.get(receiver)));
        assertEquals(42, composed.get(receiver));
    }

    @Test
    void composedInitializerAcceptsAnotherStage() {
        FieldInitializer<Number, String> format = Object::toString;
        FieldInitializer<Cache, String> composed = STORAGE.andThen(COUNT).andThen(format);
        assertEquals("42", composed.get(new Cache()));
    }

    @Test
    void rejectsNullStageAtComposition() {
        assertThrows(NullPointerException.class, () -> STORAGE.andThen(null));
    }

    @Test
    void firstStageFailureSkipsSecondStage() {
        var failure = new IllegalStateException();
        FieldInitializer<Cache, LocalStorage> first =
                Lazy.ofField(SERIALIZED, Cache.class, LocalStorage.class, "storage", _ -> { throw failure; });
        var composed = first.andThen(storage -> fail("Second stage must not run"));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> composed.get(new Cache())));
    }

    @Test
    void failureRetainsFirstStageAndRetriesMissingField() {
        var receiver = new Cache();
        var attempts = new AtomicInteger();
        var firstStorage = new AtomicReference<Storage>();
        var failure = new IllegalStateException();
        var next = Lazy.ofField(RACE_TO_PUBLISH, Storage.class, String.class, "text", storage -> {
            if (attempts.getAndIncrement() == 0) {
                firstStorage.set(storage);
                throw failure;
            }
            assertSame(firstStorage.get(), storage);
            return "value";
        });
        FieldInitializer<Cache, String> composed = STORAGE.andThen(next);

        assertSame(failure, assertThrows(IllegalStateException.class, () -> composed.get(receiver)));
        assertEquals("value", composed.get(receiver));
        assertSame(firstStorage.get(), STORAGE.get(receiver));
        assertEquals("value", next.get(firstStorage.get()));
        assertEquals("value", composed.get(receiver));
        assertEquals(2, attempts.get());
    }
}
