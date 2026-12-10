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
 * @summary Uncoordinated initialization preserves reentrant installations and
 *          supports an externally ordered handoff of reference fields
 * @enablePreview
 * @modules java.base/jdk.internal.util.lazy
 * @run junit UncoordinatedReferenceField
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import jdk.internal.util.lazy.UncoordinatedFieldInitializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UncoordinatedReferenceField {
    @ReflectiveAccessOnly
    private String text;

    private static final UncoordinatedFieldInitializer<UncoordinatedReferenceField, String> CACHED =
            UncoordinatedFieldInitializer.of(UncoordinatedReferenceField.class,
                    String.class, "text", receiver -> fail("Already installed"));

    private String read(Supplier<String> supplier) {
        var initializer = UncoordinatedFieldInitializer.of(UncoordinatedReferenceField.class,
                String.class, "text", receiver -> supplier.get());
        return initializer.getOrComputeUncoordinated(this);
    }

    @Test
    void reentrantInstallationWins() {
        var receiver = new UncoordinatedReferenceField();
        var outer = receiver.read(() -> {
            assertEquals("inner", receiver.read(() -> "inner"));
            return "outer";
        });
        assertEquals("inner", outer);
        assertSame(outer, CACHED.getOrComputeUncoordinated(receiver));
    }

    @Test
    void failedOuterComputationPreservesInnerInstallation() {
        var receiver = new UncoordinatedReferenceField();
        var failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> receiver.read(() -> {
            receiver.read(() -> "inner");
            throw failure;
        })));
        assertEquals("inner", CACHED.getOrComputeUncoordinated(receiver));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void validatesReceiver() {
        UncoordinatedFieldInitializer raw = CACHED;
        assertThrows(NullPointerException.class, () -> raw.getOrComputeUncoordinated(null));
        assertThrows(ClassCastException.class, () -> raw.getOrComputeUncoordinated(new Object()));
        assertEquals("value", read(() -> "value"));
        assertEquals("value", raw.getOrComputeUncoordinated(this));
    }

    @Test
    void orderedHandoffReusesInstallation() throws Exception {
        var receiver = new UncoordinatedReferenceField();
        assertThrows(IllegalArgumentException.class, () -> receiver.read(() -> null));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var installed = pool.submit(() -> receiver.read(() -> new String("worker"))).get();
            assertSame(installed, CACHED.getOrComputeUncoordinated(receiver));
        }
    }

    value record Tag(int number) {}

    @ReflectiveAccessOnly
    private Tag tag;

    @Test
    void nullableValueClassStorage() {
        var initializer = UncoordinatedFieldInitializer.of(UncoordinatedReferenceField.class,
                Tag.class, "tag", receiver -> new Tag(7));
        assertEquals(new Tag(7), initializer.getOrComputeUncoordinated(this));
        assertEquals(new Tag(7), initializer.getOrComputeUncoordinated(this));
    }
}
