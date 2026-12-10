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
 * @summary Lazy initializer factories return the sealed OfScalar and OfArray interfaces
 * @enablePreview
 * @run junit AccessorShapes
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.util.LazyInitializers;
import java.util.LazyInitializers.OfArray;
import java.util.LazyInitializers.OfScalar;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class AccessorShapes {
    private static class Fields {
        @ReflectiveAccessOnly
        private String value;
        @ReflectiveAccessOnly
        private static String staticValue;
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        private final String[] array = new String[3];
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        private static final String[] staticArray = new String[3];
    }

    @Test
    void instanceFieldShapes() {
        Fields receiver = new Fields();
        OfScalar<Fields, Void, String> noContext = LazyInitializers.ofField(
                Fields.class, String.class, "value", Void.class, (_, _) -> "first");
        OfScalar<Fields, Integer, String> withContext = LazyInitializers.ofField(
                Fields.class, String.class, "value", Integer.class,
                (Fields _, Integer n) -> n == null ? "default" : n.toString());
        assertEquals("first", noContext.getOrCompute(receiver));
        assertEquals("first", withContext.getOrCompute(receiver, 42));
        Fields other = new Fields();
        assertEquals("default", withContext.getOrCompute(other));
        assertEquals("default", withContext.getOrCompute(other, 42));
        Fields explicit = new Fields();
        assertEquals("42", withContext.getOrCompute(explicit, 42));
        assertEquals("42", withContext.getOrCompute(explicit));
    }

    @Test
    void staticFieldShapes() {
        OfScalar<Void, Integer, String> withContext = LazyInitializers.ofStaticField(
                Fields.class, String.class, "staticValue", Integer.class, (_, n) -> n.toString());
        OfScalar<Void, Void, String> noContext = LazyInitializers.ofStaticField(
                Fields.class, String.class, "staticValue", Void.class, (_, _) -> fail("Already installed"));
        assertEquals("42", withContext.getOrCompute(null, 42));
        assertEquals("42", noContext.get(null).orElseThrow());
        assertEquals("42", noContext.getOrCompute(null));
    }

    @Test
    void instanceArrayShapes() {
        Fields receiver = new Fields();
        OfArray<Fields, Void, String> noContext = LazyInitializers.ofArrayField(
                Fields.class, String.class, "array", Void.class, (_, i, _) -> "first" + i);
        OfArray<Fields, Integer, String> withContext = LazyInitializers.ofArrayField(
                Fields.class, String.class, "array", Integer.class,
                (Fields _, int i, Integer n) -> n == null ? "default" + i : Integer.toString(n + i));
        assertEquals("first0", noContext.getOrCompute(receiver, 0));
        assertEquals("first0", withContext.getOrCompute(receiver, 0, 42));
        assertEquals("43", withContext.getOrCompute(receiver, 1, 42));
        assertEquals("43", withContext.getOrCompute(receiver, 1));
        assertEquals("default2", withContext.getOrCompute(receiver, 2));
        assertEquals("default2", withContext.getOrCompute(receiver, 2, 42));
    }

    @Test
    void staticArrayShapes() {
        OfArray<Void, Void, String> noContext = LazyInitializers.ofStaticArrayField(
                Fields.class, String.class, "staticArray", Void.class, (_, i, _) -> "first" + i);
        OfArray<Void, Integer, String> withContext = LazyInitializers.ofStaticArrayField(
                Fields.class, String.class, "staticArray", Integer.class, (_, i, n) -> Integer.toString(n + i));
        assertEquals("first0", noContext.getOrCompute(null, 0));
        assertEquals("first0", withContext.getOrCompute(null, 0, 42));
        assertEquals("43", withContext.getOrCompute(null, 1, 42));
    }

    @Test
    void sealedInitializerInterfaces() throws ReflectiveOperationException {
        var shapes = Set.of(OfScalar.class, OfArray.class, LazyInitializers.ArrayElements.class);
        assertEquals(Set.of(OfScalar.class, OfArray.class, LazyInitializers.ArrayElements.class,
                LazyInitializers.ElementComputer.class), Set.of(LazyInitializers.class.getClasses()));
        for (Class<?> shape : shapes) {
            assertTrue(shape.isInterface());
            assertTrue(shape.isSealed());
        }
        assertEquals(Set.of(OfScalar.Computer.class), Set.of(OfScalar.class.getClasses()));
        assertEquals(Set.of(OfArray.Computer.class), Set.of(OfArray.class.getClasses()));
        assertEquals(Object.class,
                OfScalar.Computer.class.getMethod("compute", Object.class, Object.class).getReturnType());
        assertEquals(Object.class,
                OfArray.Computer.class.getMethod("compute", Object.class, int.class, Object.class).getReturnType());
    }

    // These methods check the invocation signatures at compile time.
    private static <T, C, R> void fieldInvocations(OfScalar<T, C, R> accessor,
                                                   T receiver, C context) {
        Optional<R> observed = accessor.get(receiver);
        R computed = accessor.getOrCompute(receiver, context);
    }

    private static <T, C, R> void arrayInvocations(OfArray<T, C, R> accessor,
                                                   T receiver, int index, C context) {
        Optional<R> observed = accessor.get(receiver, index);
        R computed = accessor.getOrCompute(receiver, index, context);
    }
}
