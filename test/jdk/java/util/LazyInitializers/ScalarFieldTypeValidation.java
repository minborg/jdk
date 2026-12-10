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
import java.util.LazyInitializers;
import java.util.LazyInitializers.OfScalar;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ScalarFieldTypeValidation {
    private static class Fields {
        @ReflectiveAccessOnly
        private long value;
        @ReflectiveAccessOnly
        private static long staticValue;
        @ReflectiveAccessOnly
        private List<Attribute<?>> attributes;
        @ReflectiveAccessOnly
        private static List<Attribute<?>> staticAttributes;
        @ReflectiveAccessOnly
        private static String text;
    }

    @Test
    void exactPrimitiveAndWrapperTokens() {
        for (Class<?> token : List.of(long.class, Long.class)) {
            checkPrimitiveFields(token, UnsupportedOperationException.class);
        }
    }

    @Test
    void incompatiblePrimitiveTokens() {
        for (Class<?> token : List.of(Number.class, Object.class, int.class, Integer.class)) {
            checkPrimitiveFields(token, IllegalArgumentException.class);
        }
    }

    private static void checkPrimitiveFields(Class<?> token, Class<? extends Exception> expected) {
        assertThrows(expected, () -> LazyInitializers.ofField(
                Fields.class, token, "value", Void.class, (_, _) -> unexpectedComputation()),
                token.getTypeName());
        assertThrows(expected, () -> LazyInitializers.ofStaticField(
                Fields.class, token, "staticValue", Void.class, (_, _) -> unexpectedComputation()),
                token.getTypeName());
    }

    @Test
    void erasedTokenForParameterizedResult() {
        OfScalar<Fields, Void, List<Attribute<?>>> instance = LazyInitializers.ofField(
                Fields.class, List.class, "attributes", Void.class, (_, _) -> List.of());
        assertEquals(List.of(), instance.getOrCompute(new Fields(), null));
        OfScalar<Void, Void, List<Attribute<?>>> initializer = LazyInitializers.ofStaticField(
                Fields.class, List.class, "staticAttributes", Void.class, (_, _) -> List.of());
        assertEquals(List.of(), initializer.getOrCompute(null));
        assertEquals(List.of(), initializer.get(null).orElseThrow());
    }

    @Test
    void staticReferenceCandidatesUseDeclaredFieldType() {
        OfScalar<Void, Object, Object> initializer = LazyInitializers.ofStaticField(
                Fields.class, Object.class, "text", Object.class, (_, candidate) -> candidate);
        assertThrows(ClassCastException.class, () -> initializer.getOrCompute(null, 42));
        assertThrows(IllegalArgumentException.class, () -> initializer.getOrCompute(null));
        assertTrue(initializer.get(null).isEmpty());
        assertEquals("valid", initializer.getOrCompute(null, "valid"));
        assertEquals("valid", initializer.get(null).orElseThrow());
    }

    private static <R> R unexpectedComputation() {
        throw new AssertionError("A factory must not invoke its computing function");
    }
}
