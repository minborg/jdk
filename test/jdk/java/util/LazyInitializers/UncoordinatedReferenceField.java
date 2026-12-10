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
import java.util.LazyInitializers;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import jdk.internal.util.lazy.UncoordinatedFieldInitializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UncoordinatedReferenceField {
    @ReflectiveAccessOnly
    private String text;

    private static final UncoordinatedFieldInitializer<UncoordinatedReferenceField, Supplier<String>, String> TEXT =
            UncoordinatedFieldInitializer.of(LazyInitializers.ofField(UncoordinatedReferenceField.class,
                    String.class, "text", Supplier.class, (_, supplier) -> supplier.get()));

    private String read(Supplier<String> supplier) {
        return TEXT.getOrComputeUncoordinated(this, supplier);
    }

    @Test
    void reentrantInstallationWins() {
        var receiver = new UncoordinatedReferenceField();
        var outer = receiver.read(() -> {
            assertEquals("inner", receiver.read(() -> "inner"));
            return "outer";
        });
        assertEquals("inner", outer);
        assertSame(outer, receiver.read(null));
    }

    @Test
    void failedOuterComputationPreservesInnerInstallation() {
        var receiver = new UncoordinatedReferenceField();
        var failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> receiver.read(() -> {
            receiver.read(() -> "inner");
            throw failure;
        })));
        assertEquals("inner", receiver.read(null));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void validatesReceiverAndOnlyChecksContextOnMiss() {
        UncoordinatedFieldInitializer raw = TEXT;
        assertThrows(NullPointerException.class, () -> raw.getOrComputeUncoordinated(null, 42));
        assertThrows(ClassCastException.class, () -> raw.getOrComputeUncoordinated(new Object(), 42));
        assertThrows(ClassCastException.class, () -> raw.getOrComputeUncoordinated(this, 42));
        assertEquals("value", read(() -> "value"));
        assertEquals("value", raw.getOrComputeUncoordinated(this, 42));
    }

    @Test
    void orderedHandoffReusesInstallation() throws Exception {
        var receiver = new UncoordinatedReferenceField();
        assertThrows(IllegalArgumentException.class, () -> receiver.read(() -> null));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var installed = pool.submit(() -> receiver.read(() -> new String("worker"))).get();
            assertSame(installed, receiver.read(null));
        }
    }

    value record Tag(int number) {}

    @ReflectiveAccessOnly
    private Tag tag;

    @Test
    void nullableValueClassStorage() {
        UncoordinatedFieldInitializer<UncoordinatedReferenceField, Integer, Tag> init =
                UncoordinatedFieldInitializer.of(LazyInitializers.ofField(UncoordinatedReferenceField.class,
                        Tag.class, "tag", Integer.class, (_, i) -> new Tag(i)));
        assertEquals(new Tag(7), init.getOrComputeUncoordinated(this, 7));
        assertEquals(new Tag(7), init.getOrComputeUncoordinated(this, null));
    }
}
