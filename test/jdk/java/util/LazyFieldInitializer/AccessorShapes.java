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
 * @summary Lazy field initializer factories accept standard functions and initialize whole fields
 * @enablePreview
 * @run junit AccessorShapes
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.reflect.Modifier;
import java.util.LazyFieldInitializer;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class AccessorShapes {
    private static class Fields {
        private final String input;

        Fields(String input) {
            this.input = input;
        }

        @ReflectiveAccessOnly
        private String value;

        @ReflectiveAccessOnly
        private int[] array;

        String compute() {
            return input;
        }
    }

    private static boolean initialized;

    private static class StaticFields {
        @ReflectiveAccessOnly
        private static String[][] array;

        static {
            initialized = true;
        }
    }

    @Test
    void instanceFactoryUsesReceiverAndSharesStorage() {
        Function<Fields, String> computingFunction = Fields::compute;
        var initializer = LazyFieldInitializer.of(Fields.class, String.class, "value", computingFunction);
        var other = LazyFieldInitializer.of(
                Fields.class, String.class, "value", receiver -> fail("Already installed"));

        Fields first = new Fields("first");
        assertTrue(initializer.get(first).isEmpty());
        assertEquals("first", initializer.getOrCompute(first));
        assertEquals("first", other.getOrCompute(first));
        assertEquals("second", initializer.getOrCompute(new Fields("second")));
    }

    @Test
    void instanceArrayFieldInstallsArrayReference() {
        var initializer = LazyFieldInitializer.of(Fields.class, int[].class, "array", receiver -> new int[2]);
        var receiver = new Fields("unused");
        assertTrue(initializer.get(receiver).isEmpty());

        int[] array = initializer.getOrCompute(receiver);
        array[1] = 42;
        assertSame(array, initializer.get(receiver).orElseThrow());
        assertEquals(42, initializer.getOrCompute(receiver)[1]);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void staticFactoryDefersClassInitializationAndInstallsArrayReference() {
        assertFalse(initialized);
        Supplier<String[][]> computingFunction = () -> new String[1][1];
        var initializer = LazyFieldInitializer.ofStatic(
                StaticFields.class, String[][].class, "array", computingFunction);
        assertFalse(initialized);

        LazyFieldInitializer raw = initializer;
        assertThrows(ClassCastException.class, () -> raw.get(new Object()));
        assertFalse(initialized);

        assertTrue(initializer.get(null).isEmpty());
        assertTrue(initialized);
        String[][] array = initializer.getOrComputeSerialized(this, null);
        array[0][0] = "installed";
        assertSame(array, initializer.get(null).orElseThrow());
        assertEquals("installed", initializer.getOrCompute(null)[0][0]);
    }

    @Test
    void publicShape() throws ReflectiveOperationException {
        Class<?> type = LazyFieldInitializer.class;
        assertTrue(type.isInterface());
        assertTrue(type.isSealed());
        assertEquals(0, type.getConstructors().length);
        assertEquals(Set.of(), Set.of(type.getClasses()));
        assertEquals(6, java.util.Arrays.stream(type.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers())).count());
        assertEquals(type, type.getMethod("of", Class.class, Class.class, String.class, Function.class)
                .getReturnType());
        assertEquals(type, type.getMethod("ofStatic", Class.class, Class.class, String.class, Supplier.class)
                .getReturnType());
    }
}
