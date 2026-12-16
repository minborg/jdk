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
 * @summary Check reentrant installation and receiver confinement for reference fields in NONE mode
 * @enablePreview
 * @run junit PlainReferenceField
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.NONE;
import static org.junit.jupiter.api.Assertions.*;

class PlainReferenceField {
    @ReflectiveAccessOnly
    private String text;

    private static final FieldInitializer<PlainReferenceField, String> CACHED =
            Lazy.ofField(NONE, PlainReferenceField.class, String.class, "text",
                    _ -> fail("Already installed"));

    private String read(Supplier<String> supplier) {
        var initializer = Lazy.ofField(NONE, PlainReferenceField.class, String.class, "text",
                _ -> supplier.get());
        return initializer.get(this);
    }

    @Test
    void reentrantInstallationWins() {
        var receiver = new PlainReferenceField();
        var outer = receiver.read(() -> {
            assertEquals("inner", receiver.read(() -> "inner"));
            return "outer";
        });
        assertEquals("inner", outer);
        assertSame(outer, CACHED.get(receiver));
    }

    @Test
    void failedOuterComputationPreservesInnerInstallation() {
        var receiver = new PlainReferenceField();
        var failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> receiver.read(() -> {
            receiver.read(() -> "inner");
            throw failure;
        })));
        assertEquals("inner", CACHED.get(receiver));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void validatesReceiver() {
        FieldInitializer raw = CACHED;
        assertThrows(NullPointerException.class, () -> raw.get(null));
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
        assertThrows(NullPointerException.class, () -> read(() -> null));
        assertEquals("value", read(() -> "value"));
        assertEquals("value", raw.get(this));
    }

    @Test
    void sharedInitializerWithConfinedReceivers() throws Exception {
        var initializer = Lazy.ofField(NONE, PlainReferenceField.class, String.class, "text",
                _ -> new String("value"));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var installed = pool.submit(() -> {
                var other = new PlainReferenceField();
                var value = initializer.get(other);
                assertSame(value, CACHED.get(other));
                return value;
            });
            var value = initializer.get(this);
            assertSame(value, CACHED.get(this));
            assertNotSame(value, installed.get());
        }
    }

    value record Tag(int number) {}

    @ReflectiveAccessOnly
    private Tag tag;

    @Test
    void nullableValueClassStorage() {
        var initializer = Lazy.ofField(NONE, PlainReferenceField.class, Tag.class, "tag", _ -> new Tag(7));
        assertEquals(new Tag(7), initializer.get(this));
        assertEquals(new Tag(7), initializer.get(this));
    }
}
