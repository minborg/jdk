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
 * @summary Reflective access scopes on methods, array results, and record accessors
 * @enablePreview
 * @run junit ReflectiveAccessOnlyTest
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReflectiveAccessOnlyTest {
    interface Source {
        int size();
    }

    static class Methods implements Source {
        @Override
        @ReflectiveAccessOnly
        public int size() { return 2; }

        @ReflectiveAccessOnly(Scope.DECLARATION)
        static String[] names() { return new String[] { "one" }; }

        @ReflectiveAccessOnly(Scope.ELEMENTS)
        static int[] indices() { return new int[] { 7 }; }

        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS)
        static String[][] rows() { return new String[][] { { "row" } }; }
    }

    @Test
    void invocationRestrictionBelongsToTheSelectedDeclaration() throws ReflectiveOperationException {
        Method size = Methods.class.getDeclaredMethod("size");
        assertEquals(Scope.DECLARATION, size.getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertNull(Source.class.getDeclaredMethod("size").getDeclaredAnnotation(ReflectiveAccessOnly.class));

        Source source = new Methods();
        assertEquals(2, source.size());
        assertEquals(2, size.invoke(source));
    }

    @Test
    void scopesOnArrayReturningMethods() throws ReflectiveOperationException {
        Method names = Methods.class.getDeclaredMethod("names");
        assertEquals(Scope.DECLARATION, names.getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        String[] result = (String[]) names.invoke(null);
        assertEquals("one", result[0]);

        Method indices = Methods.class.getDeclaredMethod("indices");
        assertEquals(Scope.ELEMENTS, indices.getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        Supplier<int[]> supplier = Methods::indices;
        assertEquals(7, Array.getInt(supplier.get(), 0));

        Method rows = Methods.class.getDeclaredMethod("rows");
        assertEquals(Scope.DECLARATION_AND_ELEMENTS, rows.getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        String[] row = (String[]) Array.get(rows.invoke(null), 0);
        assertEquals("row", row[0]);
    }

    record Cache(@ReflectiveAccessOnly String name,
                 @ReflectiveAccessOnly(Scope.ELEMENTS) int[] entries,
                 @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS) String[] labels) {}

    @Test
    void componentsPropagateToFieldsAndImplicitAccessors() throws ReflectiveOperationException {
        checkRecordScope("name", Scope.DECLARATION);
        checkRecordScope("entries", Scope.ELEMENTS);
        checkRecordScope("labels", Scope.DECLARATION_AND_ELEMENTS);
        var cache = new Cache("first", new int[2], new String[1]);
        assertEquals(2, cache.entries().length);
    }

    private static void checkRecordScope(String name, Scope expected) throws ReflectiveOperationException {
        assertEquals(expected, Cache.class.getDeclaredField(name)
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertEquals(expected, Cache.class.getDeclaredMethod(name)
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
    }

    record ExplicitAccessor(@ReflectiveAccessOnly(Scope.ELEMENTS) int[] entries) {
        @Override
        public int[] entries() { return entries; }
    }

    @Test
    void componentAnnotationDoesNotPropagateToExplicitAccessor() throws ReflectiveOperationException {
        assertEquals(Scope.ELEMENTS, ExplicitAccessor.class.getDeclaredField("entries")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class).value());
        assertNull(ExplicitAccessor.class.getDeclaredMethod("entries")
                .getDeclaredAnnotation(ReflectiveAccessOnly.class));
    }
}
