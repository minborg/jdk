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

package jdk.internal.util.lazy;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.ReflectiveAccessOnly.Scope;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import jdk.internal.value.ValueClass;
import sun.invoke.util.VerifyAccess;
import sun.invoke.util.Wrapper;

/** Field selection, ownership, and type checks for lazy initializer factories. */
final class LazyInitializersUtil {

    private static final int CALLER_ACCESS_MODES = MethodHandles.Lookup.PUBLIC
            | MethodHandles.Lookup.PRIVATE | MethodHandles.Lookup.PROTECTED
            | MethodHandles.Lookup.PACKAGE | MethodHandles.Lookup.MODULE;

    private LazyInitializersUtil() {}

    static void checkName(String name) {
        // Implicit null checking
        if (name.isEmpty() || name.indexOf('.') >= 0) {
            throw new IllegalArgumentException("Expected a simple field name: " + name);
        }
    }

    static void checkCaller(Class<?> caller) {
        if (caller == null) {
            throw new IllegalCallerException("No caller frame");
        }
    }

    static void checkContextType(Class<?> contextType) {
        // Implicit null checking
        if (contextType.isPrimitive()) {
            throw new IllegalArgumentException("Expected a reference context type: " + contextType);
        }
    }

    static void checkArrayTypes(Class<?> caller, Class<?> arrayType,
                                       Class<?> arrayComponentType) {
        if (!arrayType.isArray() || arrayType.getComponentType().isArray()) {
            throw new IllegalArgumentException("Unsupported array type: " + arrayType);
        }
        if (arrayComponentType == void.class || arrayComponentType.isArray()) {
            throw new IllegalArgumentException("Unsupported array component type: " + arrayComponentType);
        }
        Class<?> componentType = arrayType.getComponentType();
        Class<?> valueType = Wrapper.asWrapperType(arrayComponentType);
        checkClassAccess(caller, Wrapper.asWrapperType(componentType));
        checkClassAccess(caller, valueType);
        if (!isCompatibleType(componentType, valueType)) {
            throw new IllegalArgumentException("Array component type " + componentType.getTypeName()
                    + " is incompatible with type token " + arrayComponentType.getTypeName());
        }
    }

    private static boolean isCompatibleType(Class<?> declaredType, Class<?> token) {
        if (declaredType.isPrimitive()) {
            return token == declaredType || token == Wrapper.asWrapperType(declaredType);
        }
        return token.isAssignableFrom(declaredType);
    }

    static void checkFieldFinalState(Field field, boolean isFinal) {
        if (Modifier.isFinal(field.getModifiers()) != isFinal) {
            throw new IllegalArgumentException("Field " + field.getName() + " is " + (isFinal ? "not " : "") + "final");
        }
    }

    static void checkFieldNotNullRestricted(Field field) {
        if (ValueClass.isNullRestrictedField(field)) {
            throw new IllegalArgumentException("Field " + field.getName() + " is null-restricted");
        }
    }

    /** Checks scalar ownership and returns whether the declaration also reserves the array elements. */
    static boolean checkFieldReflectiveAccessOnly(Field field) {
        ReflectiveAccessOnly annotation = field.getDeclaredAnnotation(ReflectiveAccessOnly.class);
        if (annotation == null || annotation.value() == Scope.ELEMENTS) {
            throw new IllegalArgumentException("@ReflectiveAccessOnly must reserve the field " + field.getName());
        }
        boolean reservesElements = annotation.value() == Scope.DECLARATION_AND_ELEMENTS;
        if (reservesElements && !field.getType().isArray()) {
            throw new IllegalArgumentException("Expected an array field: " + field);
        }
        return reservesElements;
    }

    static void checkArrayFieldReflectiveAccessOnly(Field field) {
        ReflectiveAccessOnly annotation = field.getDeclaredAnnotation(ReflectiveAccessOnly.class);
        if (annotation == null || annotation.value() != Scope.ELEMENTS) {
            throw new IllegalArgumentException("Field " + field.getName()
                    + " must be annotated with @ReflectiveAccessOnly(Scope.ELEMENTS)");
        }
    }

    private static void checkClassAccess(Class<?> caller, Class<?> type) {
        if (!VerifyAccess.isClassAccessible(type, caller, null, CALLER_ACCESS_MODES)) {
            throw new IllegalArgumentException("Access not allowed to type " + type.getName()
                    + " from " + caller.getName());
        }
    }

    static Field findField(Class<?> caller,
                                  Class<?> owner,
                                  Class<?> fieldType,
                                  String name,
                                  boolean isStatic) {
        checkClassAccess(caller, owner);
        NoSuchFieldException missing = null;
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try {
                final Field field = type.getDeclaredField(name);
                final int modifiers = field.getModifiers();
                // Private access depends on the declaring nest; the owner was checked above.
                final Class<?> refc = Modifier.isPrivate(modifiers)
                        ? field.getDeclaringClass() : owner;
                final boolean allowed = VerifyAccess.isMemberAccessible(
                        refc, field.getDeclaringClass(), modifiers,
                        caller, null, CALLER_ACCESS_MODES);
                if (!allowed) {
                    throw new IllegalArgumentException("Access not allowed to field " + name + " from " + caller.getName());
                }
                final Class<?> actualFieldType = field.getType();
                if (!isCompatibleType(actualFieldType, fieldType)) {
                    throw new IllegalArgumentException("Field type " + actualFieldType.getTypeName()
                            + " of " + name + " is incompatible with type token " + fieldType.getTypeName());
                }
                if (Modifier.isStatic(modifiers) != isStatic) {
                    throw new IllegalArgumentException("Field " + name
                            + (isStatic ? " is not static" : " is static"));
                }
                return field;
            } catch (NoSuchFieldException e) {
                missing = e;
            }
        }
        throw new IllegalArgumentException("No such field: " + name, missing);
    }
}
