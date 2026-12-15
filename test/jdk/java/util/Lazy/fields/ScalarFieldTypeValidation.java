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
 * @summary Lazy scalar field initializers check the result token against the declared field type
 * @enablePreview
 * @compile -Xlint:unchecked -Werror ScalarFieldTypeValidation.java
 * @run junit ScalarFieldTypeValidation
 */

import java.lang.classfile.Attribute;
import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.NONE;
import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void exactPrimitiveAndWrapperTokens() {
        for (Class<?> token : List.of(long.class, Long.class)) {
            checkPrimitiveField(token, UnsupportedOperationException.class);
        }
    }

    @Test
    void incompatiblePrimitiveTokens() {
        for (Class<?> token : List.of(Number.class, Object.class, int.class, Integer.class)) {
            checkPrimitiveField(token, IllegalArgumentException.class);
        }
    }

    @Test
    void plainInitializationOfEveryPrimitive() {
        checkPlainPrimitive(boolean.class, "flag", false, true);
        checkPlainPrimitive(byte.class, "octet", (byte) 0, (byte) -1);
        checkPlainPrimitive(char.class, "character", (char) 0, 'x');
        checkPlainPrimitive(short.class, "small", (short) 0, (short) -1234);
        checkPlainPrimitive(int.class, "integer", 0, Integer.MAX_VALUE);
        checkPlainPrimitive(long.class, "value", 0L, Long.MIN_VALUE);
        checkPlainPrimitive(float.class, "single", 0.0f, -0.0f);
        checkPlainPrimitive(double.class, "decimal", 0.0d, -0.0d);
    }

    @SuppressWarnings("unchecked") // Pass candidates through an erased result type to exercise the runtime checks.
    private static void checkPlainPrimitive(Class<?> type, String field, Object zero, Object value) {
        for (Class<?> token : List.of(type, value.getClass())) {
            var candidate = new AtomicReference<>();
            var receiver = new Fields();
            var initializer = Lazy.ofField(NONE, Fields.class, (Class<Object>) token, field, _ -> candidate.get());
            assertThrows(NullPointerException.class, () -> initializer.get(receiver));
            candidate.set(type == int.class ? Long.valueOf(1) : (Object) Integer.valueOf(1));
            assertThrows(ClassCastException.class, () -> initializer.get(receiver));
            candidate.set(zero);
            assertThrows(IllegalArgumentException.class, () -> initializer.get(receiver));
            candidate.set(value);
            assertEquals(value, initializer.get(receiver));
            candidate.set(null);
            assertEquals(value, initializer.get(receiver));
        }
    }

    private static void checkPrimitiveField(Class<?> token, Class<? extends Exception> expected) {
        assertThrows(expected, () -> Lazy.ofField(PUBLICATION,
                Fields.class, token, "value", _ -> unexpectedComputation()),
                token.getTypeName());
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
