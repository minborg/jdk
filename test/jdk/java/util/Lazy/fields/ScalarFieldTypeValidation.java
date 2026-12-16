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
 * @summary Check field result types, primitive specialization, and reentrant installation
 * @enablePreview
 * @compile -Xlint:unchecked -Werror ScalarFieldTypeValidation.java
 * @run junit ScalarFieldTypeValidation
 */

import java.lang.classfile.Attribute;
import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.Lazy.Mode;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static java.util.Lazy.Mode.EXECUTION;
import static java.util.Lazy.Mode.NONE;
import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class ScalarFieldTypeValidation {
    private static class Fields {
        @ReflectiveAccessOnly private boolean flag;
        @ReflectiveAccessOnly private byte octet;
        @ReflectiveAccessOnly private char character;
        @ReflectiveAccessOnly private short small;
        @ReflectiveAccessOnly private int integer;
        @ReflectiveAccessOnly private float single;
        @ReflectiveAccessOnly private double decimal;
        @ReflectiveAccessOnly
        private long value;
        @ReflectiveAccessOnly
        private List<Attribute<?>> attributes;
    }

    @Test
    void incompatiblePrimitiveTokens() {
        for (Class<?> token : List.of(Number.class, Object.class, int.class, Integer.class)) {
            assertThrows(IllegalArgumentException.class, () -> Lazy.ofField(PUBLICATION,
                    Fields.class, token, "value", _ -> unexpectedComputation()),
                    token.getTypeName());
        }
    }

    static Stream<Arguments> primitives() {
        return Stream.of(NONE, PUBLICATION, EXECUTION).flatMap(mode -> Stream.of(
                Arguments.of(mode, boolean.class, "flag", false, true, true),
                Arguments.of(mode, byte.class, "octet", (byte) 0, (byte) -1, (byte) 2),
                Arguments.of(mode, char.class, "character", (char) 0, 'x', 'y'),
                Arguments.of(mode, short.class, "small", (short) 0, (short) -1234, (short) 2),
                Arguments.of(mode, int.class, "integer", 0, Integer.MAX_VALUE, 2),
                Arguments.of(mode, long.class, "value", 0L, Long.MIN_VALUE, 2L),
                Arguments.of(mode, float.class, "single", 0.0f, -0.0f, Float.NaN),
                Arguments.of(mode, double.class, "decimal", 0.0d, -0.0d, Double.NaN)));
    }

    @ParameterizedTest
    @MethodSource("primitives")
    @SuppressWarnings("unchecked") // Exercise runtime candidate checks through an erased result type.
    void primitiveValidationAndRetry(Mode mode, Class<?> type, String field,
                                     Object zero, Object value, Object other) {
        String name = type.getName();
        String suffix = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        String expected = mode == NONE ? "Plain" + suffix + "PrimitiveFieldInitializer"
                                       : suffix + "FieldInitializer";
        for (Class<?> token : List.of(type, value.getClass())) {
            var candidate = new AtomicReference<>();
            var receiver = new Fields();
            var initializer = Lazy.ofField(mode, Fields.class, (Class<Object>) token, field, r -> {
                assertEquals(mode == EXECUTION, Thread.holdsLock(r));
                return candidate.get();
            });
            assertEquals("jdk.internal.util.lazy." + expected, initializer.getClass().getName());
            assertThrows(NullPointerException.class, () -> initializer.get(receiver));
            candidate.set(type == int.class ? Long.valueOf(1) : (Object) Integer.valueOf(1));
            assertThrows(ClassCastException.class, () -> initializer.get(receiver));
            candidate.set(zero);
            assertThrows(IllegalArgumentException.class, () -> initializer.get(receiver));
            candidate.set(value);
            assertEquals(value, initializer.get(receiver));
            candidate.set(other);
            assertEquals(value, initializer.get(receiver));
            var second = new Fields();
            assertEquals(other, initializer.get(second));
            candidate.set(null);
            assertEquals(other, initializer.get(second));
        }
    }

    @ParameterizedTest
    @MethodSource("primitives")
    void nestedInstallationWins(Mode mode, Class<Object> type, String field,
                                Object zero, Object installed, Object discarded) {
        var inner = Lazy.ofField(mode, Fields.class, type, field, _ -> installed);
        var outer = Lazy.ofField(mode, Fields.class, type, field, receiver -> {
            assertEquals(installed, inner.get(receiver));
            return discarded;
        });
        // In particular, a negative zero witness means the exchange lost.
        var receiver = new Fields();
        assertEquals(installed, outer.get(receiver));
        assertEquals(installed, outer.get(receiver));

        // Candidate validation still applies after a nested installation.
        var invalid = Lazy.ofField(mode, Fields.class, type, field, r -> {
            assertEquals(installed, inner.get(r));
            return zero;
        });
        var another = new Fields();
        assertThrows(IllegalArgumentException.class, () -> invalid.get(another));
        assertEquals(installed, invalid.get(another));

        var failure = new RuntimeException();
        var failing = Lazy.ofField(mode, Fields.class, type, field, r -> {
            assertEquals(installed, inner.get(r));
            throw failure;
        });
        var fresh = new Fields();
        assertSame(failure, assertThrows(RuntimeException.class, () -> failing.get(fresh)));
        assertEquals(installed, failing.get(fresh));
    }

    @Test
    void erasedTokenForParameterizedResult() {
        FieldInitializer<Fields, List<Attribute<?>>> instance = Lazy.ofField(PUBLICATION,
                Fields.class, List.class, "attributes", _ -> List.of());
        assertEquals(List.of(), instance.get(new Fields()));
    }

    @Test
    void referenceFieldRejectsPrimitiveOrUnrelatedResultToken() {
        for (Class<?> token : List.of(int.class, String.class)) {
            assertThrows(IllegalArgumentException.class, () -> Lazy.ofField(PUBLICATION,
                    Fields.class, token, "attributes", _ -> unexpectedComputation()),
                    token.getTypeName());
        }
    }

    private static <R> R unexpectedComputation() {
        throw new AssertionError("A factory must not invoke its computing function");
    }
}
