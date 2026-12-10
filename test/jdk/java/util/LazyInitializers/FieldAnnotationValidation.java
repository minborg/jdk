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
 * @summary Scalar initializer factories require the ReflectiveAccessOnly annotation to reserve the field
 * @enablePreview
 * @run junit FieldAnnotationValidation
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.util.LazyInitializers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FieldAnnotationValidation {
    private static class Fields {
        @ReflectiveAccessOnly
        private String instanceMarked;
        @ReflectiveAccessOnly(Scope.DECLARATION)
        private static String staticMarked;
        private String instanceUnmarked;
        private static String staticUnmarked;
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        private String[] instanceElementsOnly;
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        private static String[] staticElementsOnly;
    }

    private static class Parent {
        @ReflectiveAccessOnly
        private String inheritedMarked;
        @ReflectiveAccessOnly
        private static String inheritedStaticMarked;
        @ReflectiveAccessOnly
        private String hiddenUnmarked;
        private String hiddenMarked;
    }

    private static class Child extends Parent {
        private String hiddenUnmarked;
        @ReflectiveAccessOnly
        private String hiddenMarked;
    }

    @Test
    void annotatedFieldsPassValidation() {
        acceptsInstance(Fields.class, String.class, "instanceMarked");
        acceptsStatic(Fields.class, "staticMarked");
    }

    @Test
    void unannotatedFieldsAreRejected() {
        rejectsInstance(Fields.class, String.class, "instanceUnmarked");
        rejectsStatic(Fields.class, String.class, "staticUnmarked");
    }

    @Test
    void elementsScopeDoesNotReserveTheField() {
        rejectsInstance(Fields.class, String[].class, "instanceElementsOnly");
        rejectsStatic(Fields.class, String[].class, "staticElementsOnly");
    }

    @Test
    void annotationIsCheckedOnTheResolvedField() {
        acceptsInstance(Child.class, String.class, "inheritedMarked");
        acceptsStatic(Child.class, "inheritedStaticMarked");
        rejectsInstance(Child.class, String.class, "hiddenUnmarked");
        acceptsInstance(Child.class, String.class, "hiddenMarked");
    }

    private static <T> void acceptsInstance(Class<T> owner, Class<?> type, String name) {
        LazyInitializers.ofField(owner, type, name, Void.class, (_, _) -> unexpectedComputation());
    }

    private static void acceptsStatic(Class<?> owner, String name) {
        var initializer = LazyInitializers.ofStaticField(owner, String.class, name,
                Void.class, (_, _) -> "Some value");
        assertTrue(initializer.get(null).isEmpty());
        String installed = initializer.getOrCompute(null);
        assertEquals("Some value", installed);
        assertSame(installed, initializer.get(null).orElseThrow());
    }

    private static <T> void rejectsInstance(Class<T> owner, Class<?> type, String name) {
        assertThrows(IllegalArgumentException.class, () ->
                LazyInitializers.ofField(owner, type, name, Void.class,
                        (_, _) -> unexpectedComputation()));
    }

    private static <V> void rejectsStatic(Class<?> owner, Class<V> type, String name) {
        assertThrows(IllegalArgumentException.class, () ->
                LazyInitializers.ofStaticField(owner, type, name, Void.class,
                        (_, _) -> unexpectedComputation()));
    }

    private static <V> V unexpectedComputation() {
        throw new AssertionError("A factory must not invoke its computing function");
    }
}
