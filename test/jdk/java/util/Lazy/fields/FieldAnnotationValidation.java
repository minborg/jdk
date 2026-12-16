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
import java.util.Lazy;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class FieldAnnotationValidation {
    private static class Fields {
        @ReflectiveAccessOnly
        private String instanceMarked;
        @ReflectiveAccessOnly(Scope.DECLARATION_AND_ELEMENTS)
        private String[] array;
        @ReflectiveAccessOnly(Scope.DECLARATION)
        private static String staticMarked;
        private String instanceUnmarked;
        @ReflectiveAccessOnly(Scope.ELEMENTS)
        private String[] instanceElementsOnly;
    }

    private static class Parent {
        @ReflectiveAccessOnly
        private String inheritedMarked;
        @ReflectiveAccessOnly
        private String hiddenUnmarked;
        @ReflectiveAccessOnly
        private String hiddenFinal;
        private String hiddenMarked;
    }

    private static class Child extends Parent {
        private String hiddenUnmarked;
        @ReflectiveAccessOnly
        private final String hiddenFinal = null;
        @ReflectiveAccessOnly
        private String hiddenMarked;
    }

    @Test
    void annotatedFieldsPassValidation() {
        acceptsInstance(Fields.class, String.class, "instanceMarked");
        var f = Lazy.ofField(PUBLICATION, Fields.class, String[].class, "array",
                _ -> new String[] { "value" });
        assertEquals("value", f.get(new Fields())[0]);
    }

    @Test
    void unannotatedFieldsAreRejected() {
        rejectsInstance(Fields.class, String.class, "instanceUnmarked");
    }

    @Test
    void elementsScopeDoesNotReserveTheField() {
        rejectsInstance(Fields.class, String[].class, "instanceElementsOnly");
    }

    @Test
    void staticFieldRejected() {
        rejectsInstance(Fields.class, String.class, "staticMarked");
    }

    @Test
    void finalFieldDoesNotFallBackToMutableParentField() {
        acceptsInstance(Parent.class, String.class, "hiddenFinal");
        rejectsInstance(Child.class, String.class, "hiddenFinal");
    }

    @Test
    void annotationIsCheckedOnTheResolvedField() {
        acceptsInstance(Child.class, String.class, "inheritedMarked");
        rejectsInstance(Child.class, String.class, "hiddenUnmarked");
        acceptsInstance(Child.class, String.class, "hiddenMarked");
    }

    private static <T> void acceptsInstance(Class<T> owner, Class<?> type, String name) {
        Lazy.ofField(PUBLICATION, owner, type, name, _ -> unexpectedComputation());
    }

    private static <T> void rejectsInstance(Class<T> owner, Class<?> type, String name) {
        assertThrows(IllegalArgumentException.class, () ->
                Lazy.ofField(PUBLICATION, owner, type, name,
                        _ -> unexpectedComputation()));
    }

    private static <V> V unexpectedComputation() {
        throw new AssertionError("A factory must not invoke its computing function");
    }
}
