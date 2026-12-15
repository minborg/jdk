/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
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

package java.lang.invoke;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Lazy;
import java.util.function.Function;

import jdk.internal.javac.PreviewFeature;

/**
 * Indicates that a field, a method, or the elements of an array stored in the
 * field or returned by the method are intended for reflective or other indirect
 * access. For example, a {@link MethodHandle} can invoke a method, a
 * {@link VarHandle} can access a field or array element, and a
 * {@linkplain Lazy.FieldInitializer field initializer} returned by
 * {@link Lazy#ofField(Lazy.Mode, Class, Class, String, Function) Lazy.ofField}
 * can initialize a field.
 * <p>
 * The default {@linkplain #value() scope}, {@link Scope#DECLARATION}, restricts
 * direct access to the annotated field or method. Client code must not read or
 * write the field directly, or invoke the method directly or use a method
 * reference to it. For an invocation or method reference, the declaration
 * selected at compile time determines which restrictions the method imposes,
 * including on the elements of a returned array. An overriding declaration
 * can specify its own scope.
 * <p>
 * An array field or a method with a declared array return type can restrict
 * direct access to the {@linkplain Scope#ELEMENTS elements alone}, or to
 * {@linkplain Scope#DECLARATION_AND_ELEMENTS both the declaration and the elements}.
 * When elements are restricted, client code must access them indirectly,
 * including through aliases that the compiler cannot identify. Reading the
 * array's {@code length} is permitted, provided the array itself was obtained
 * in accordance with the declaration's scope. For a multidimensional array,
 * the restriction covers the elements of the outermost array.
 * <p>
 * On a record component, this annotation propagates to the backing field and
 * the implicitly declared accessor. An explicitly declared accessor has its own
 * annotations. For example, given
 * {@code record Cache(@ReflectiveAccessOnly(Scope.ELEMENTS) int[] entries) {}},
 * a client may call {@code cache.entries()} and read its {@code length}.
 * Reading or writing an element of the returned array requires indirect access.
 * <p>
 * The annotation does not change access-control rules for reflective or indirect
 * access. It does not itself provide synchronization or memory-ordering effects.
 * Indirect access alone does not establish that a field or array element is
 * stable. Callers using a {@linkplain VarHandle##stable-reads stable read}
 * must ensure that, once a non-default value is installed, no further writes
 * are made to that location, even through a {@code VarHandle}.
 *
 * @implNote With {@code -Xlint:reflective-access-only}, {@code javac} warns about
 * direct uses of a restricted declaration and about indexing a restricted array
 * directly through a field or method invocation, including through parentheses
 * and casts. For example, with the {@code Cache} declaration above,
 * {@code cache.entries()[0]} produces a warning. Assigning {@code cache.entries()}
 * to a local variable and then indexing that variable is subject to the same
 * restriction, although the compiler does not track the alias. The warning can
 * be suppressed with {@code @SuppressWarnings("reflective-access-only")}.
 * @jls 8.10.3 Record Members
 * @since 29
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@PreviewFeature(feature = PreviewFeature.Feature.LAZY_CONSTANTS)
public @interface ReflectiveAccessOnly {
    /**
     * {@return the scope of the access restriction}
     * The default is {@link Scope#DECLARATION}.
     */
    Scope value() default Scope.DECLARATION;

    /**
     * The part of a field or method to which a {@link ReflectiveAccessOnly}
     * access restriction applies.
     * @since 29
     */
    enum Scope {
        /** Restricts direct access to the annotated field or method. */
        DECLARATION,

        /**
         * Restricts direct access to the elements of arrays stored in the
         * annotated field or returned by the annotated method. The field type or
         * method return type must be an array type. The field or method may be
         * accessed normally.
         */
        ELEMENTS,

        /**
         * Restricts direct access to the annotated field or method and to the
         * elements of arrays stored in the field or returned by the method.
         * The field type or method return type must be an array type.
         */
        DECLARATION_AND_ELEMENTS
    }
}
