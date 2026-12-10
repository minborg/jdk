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

import java.lang.reflect.Array;
import java.util.Objects;

import jdk.internal.misc.Unsafe;
import jdk.internal.value.ValueClass;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.Wrapper;

/** Element operations shared by field-based and composed array initializers. */
abstract class LazyArrayElementAccess<E> {
    static final Unsafe U = Unsafe.getUnsafe();

    @SuppressWarnings("unchecked") // Both implementations check candidates against the storage type.
    static <E> LazyArrayElementAccess<E> of(Class<?> arrayType) {
        return (LazyArrayElementAccess<E>) (arrayType.componentType().isPrimitive()
                ? new Primitive(arrayType) : Reference.INSTANCE);
    }

    /** Checks the index and reads with acquire semantics. Null represents the reserved default. */
    abstract E read(Object array, int index);

    /** Called after read has checked this same array and index. Acquires any competing installation. */
    abstract E install(Object array, int index, E candidate);

    private static final class Reference extends LazyArrayElementAccess<Object> {
        static final Reference INSTANCE = new Reference();

        private static long referenceOffset(int index) {
            return Unsafe.ARRAY_OBJECT_BASE_OFFSET + (long) index * Unsafe.ARRAY_OBJECT_INDEX_SCALE;
        }

        private static long flatOffset(Object[] array, int index) {
            return U.arrayInstanceBaseOffset(array) + (long) index * U.arrayInstanceIndexScale(array);
        }

        @Override
        Object read(Object array, int index) {
            Object[] refs = (Object[]) array;
            Objects.checkIndex(index, refs.length);
            if (ValueClass.isNullRestrictedArray(refs)) {
                throw new IllegalArgumentException("Array elements must be nullable");
            }
            if (ValueClass.isFlatArray(refs)) {
                return U.getFlatValueAcquire(refs, flatOffset(refs, index),
                        U.arrayLayout(refs), refs.getClass().componentType());
            }
            return U.getReferenceAcquire(refs, referenceOffset(index));
        }

        @Override
        Object install(Object array, int index, Object candidate) {
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference array");
            }
            Object[] refs = (Object[]) array;
            Class<?> component = refs.getClass().componentType();
            if (!component.isInstance(candidate)) {
                throw new ArrayStoreException(candidate.getClass().getTypeName());
            }
            if (ValueClass.isFlatArray(refs)) {
                // Initializers bound to different fields can alias the same array.
                synchronized (LazyInitializersImpl.FlatPublicationLocks.BY_CLASS.get(refs.getClass())) {
                    Object winner = read(refs, index);
                    if (winner != null) {
                        return winner;
                    }
                    U.putFlatValueRelease(refs, flatOffset(refs, index), U.arrayLayout(refs), component, candidate);
                    return candidate;
                }
            }
            return U.compareAndExchangeReferenceRelease(refs, referenceOffset(index), null, candidate) == null
                    ? candidate : read(refs, index);
        }
    }

    @TrustFinalFields
    private static final class Primitive extends LazyArrayElementAccess<Object> {
        private final Wrapper kind;
        private final Object zero;
        private final long base;
        private final int scale;

        Primitive(Class<?> arrayType) {
            kind = Wrapper.forPrimitiveType(arrayType.componentType());
            zero = kind.zero();
            base = U.arrayBaseOffset(arrayType);
            scale = U.arrayIndexScale(arrayType);
        }

        @Override
        Object read(Object array, int index) {
            Objects.checkIndex(index, Array.getLength(array));
            long offset = base + (long) index * scale;
            Object value = switch (kind) {
                case BOOLEAN -> U.getBooleanAcquire(array, offset);
                case BYTE -> U.getByteAcquire(array, offset);
                case SHORT -> U.getShortAcquire(array, offset);
                case CHAR -> U.getCharAcquire(array, offset);
                case INT -> U.getIntAcquire(array, offset);
                case LONG -> U.getLongAcquire(array, offset);
                case FLOAT -> U.getFloatAcquire(array, offset);
                case DOUBLE -> U.getDoubleAcquire(array, offset);
                default -> throw new AssertionError(kind);
            };
            // Wrapper equality distinguishes negative zero from the reserved positive zero.
            return zero.equals(value) ? null : value;
        }

        @Override
        Object install(Object array, int index, Object candidate) {
            kind.wrapperType().cast(Objects.requireNonNull(candidate));
            if (zero.equals(candidate)) {
                throw new IllegalArgumentException("Cannot install the default value of " + kind.primitiveType());
            }
            long offset = base + (long) index * scale;
            Object witness = switch (kind) {
                case BOOLEAN -> U.compareAndExchangeBooleanRelease(array, offset, false, (Boolean) candidate);
                case BYTE -> U.compareAndExchangeByteRelease(array, offset, (byte) 0, (Byte) candidate);
                case SHORT -> U.compareAndExchangeShortRelease(array, offset, (short) 0, (Short) candidate);
                case CHAR -> U.compareAndExchangeCharRelease(array, offset, (char) 0, (Character) candidate);
                case INT -> U.compareAndExchangeIntRelease(array, offset, 0, (Integer) candidate);
                case LONG -> U.compareAndExchangeLongRelease(array, offset, 0L, (Long) candidate);
                case FLOAT -> U.compareAndExchangeFloatRelease(array, offset, 0.0f, (Float) candidate);
                case DOUBLE -> U.compareAndExchangeDoubleRelease(array, offset, 0.0d, (Double) candidate);
                default -> throw new AssertionError(kind);
            };
            // The release exchange has a plain-read witness. Acquire the winner separately.
            return zero.equals(witness) ? candidate : read(array, index);
        }
    }
}
