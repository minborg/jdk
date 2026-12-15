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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Lazy.FieldInitializer;
import java.util.Lazy.Mode;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import jdk.internal.misc.Unsafe;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.VerifyAccess;
import sun.invoke.util.Wrapper;

import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkCaller;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkFieldNotFinal;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkFieldNotNullRestricted;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkFieldReflectiveAccessOnly;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkName;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.findField;

/** Field selection, computation and publication for java.util.Lazy. */
public final class LazyFieldInitializerImpl {
    private static final Unsafe U = Unsafe.getUnsafe();

    private LazyFieldInitializerImpl() {}

    public static <T, R> FieldInitializer<T, R> of(
            Class<?> caller, Mode mode, Class<? super T> receiverType,
            Class<? super R> resultType, String name,
            Function<? super T, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(resultType);
        checkName(name);
        Objects.requireNonNull(computingFunction);
        if (mode == Mode.INITIALIZATION) {
            throw new IllegalArgumentException("INITIALIZATION is unsupported for field initializers");
        }
        Field field = findField(caller, receiverType, resultType, name);
        checkFieldNotFinal(field);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        Class<?> storageType = field.getType();
        Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        if (storageType.isPrimitive()) {
            if (mode == Mode.NONE) {
                return new PlainPrimitiveFieldInitializer<>(field, receiverType, protectedReceiver, computingFunction);
            }
            if (storageType == int.class) {
                return new IntFieldInitializer<>(field, mode, receiverType,
                        protectedReceiver, computingFunction);
            }
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new ReferenceFieldInitializer<>(field, mode, receiverType,
                protectedReceiver, resultType, computingFunction);
    }

    static <T, R> UncoordinatedFieldInitializer<T, R> uncoordinated(
            Class<?> caller, Class<? super T> receiverType, Class<? super R> resultType,
            String name, Function<? super T, ? extends R> computingFunction) {
        FieldInitializer<T, R> initializer = of(caller, Mode.NONE, receiverType,
                resultType, name, computingFunction);
        if (initializer instanceof ReferenceFieldInitializer<T, R> reference) {
            return reference::get;
        }
        throw new IllegalArgumentException("Expected a reference instance field");
    }

    // Initializers selecting the same flat field share a lock for atomic installation.
    // The association does not keep the declaring class alive.
    private static final ClassValue<Map<Field, Object>> FLAT_FIELD_LOCKS = new ClassValue<>() {
        @Override
        protected Map<Field, Object> computeValue(Class<?> declaringClass) {
            return new HashMap<>();
        }
    };

    private static Object flatFieldLock(Field field) {
        var locks = FLAT_FIELD_LOCKS.get(field.getDeclaringClass());
        synchronized (locks) {
            Object lock = locks.get(field);
            if (lock == null) {
                lock = new Object();
                locks.put(field, lock);
            }
            return lock;
        }
    }

    @TrustFinalFields
    private abstract static class InstanceFieldInitializer<T, R> implements FieldInitializer<T, R> {
        final long offset;
        final Mode mode;
        private final Class<? super T> receiverType;
        private final Class<?> protectedReceiver;
        private final Function<? super T, ? extends R> computingFunction;

        InstanceFieldInitializer(Field field, Mode mode,
                                 Class<? super T> receiverType, Class<?> protectedReceiver,
                                 Function<? super T, ? extends R> computingFunction) {
            this.offset = U.objectFieldOffset(field);
            this.mode = mode;
            this.receiverType = receiverType;
            this.protectedReceiver = protectedReceiver;
            this.computingFunction = computingFunction;
        }

        final T checkedReceiver(T receiver) {
            receiverType.cast(Objects.requireNonNull(receiver));
            if (protectedReceiver != null) {
                protectedReceiver.cast(receiver);
            }
            return receiver;
        }

        final R compute(T receiver) {
            return Objects.requireNonNull(computingFunction.apply(receiver));
        }

        // Use ordinary plain or acquire loads so the managed field retains its
        // normal constant-folding rules. Return null for uninitialized storage.
        abstract R read(T receiver);
        abstract R checkedCandidate(T receiver);
        abstract R install(T receiver, R candidate);

        final R onMiss(T receiver) {
            if (mode == Mode.NONE) {
                R candidate = checkedCandidate(receiver);
                // A nested computation on this thread may have installed a value.
                R observed = read(receiver);
                if (observed != null) {
                    return observed;
                }
                return install(receiver, candidate);
            }
            if (mode == Mode.PUBLICATION) {
                return install(receiver, checkedCandidate(receiver));
            }
            synchronized (receiver) {
                R observed = read(receiver);
                if (observed != null) {
                    return observed;
                }
                // A nested computation or a PUBLICATION initializer may install the value first.
                return install(receiver, checkedCandidate(receiver));
            }
        }
    }

    @TrustFinalFields
    private static final class IntFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        IntFieldInitializer(Field field, Mode mode,
                            Class<? super T> receiverType, Class<?> protectedReceiver,
                            Function<? super T, ? extends R> computingFunction) {
            super(field, mode, receiverType, protectedReceiver, computingFunction);
        }

        @Override
        @ForceInline
        public R get(T receiver) {
            R value = read(checkedReceiver(receiver));
            return value != null ? value : onMiss(receiver);
        }

        @Override
        R checkedCandidate(T receiver) {
            R candidate = compute(receiver);
            if ((Integer) candidate == 0) {
                throw new IllegalArgumentException("Cannot install zero in an int field");
            }
            return candidate;
        }

        @Override
        R install(T receiver, R candidate) {
            if (U.compareAndExchangeIntRelease(receiver, offset, 0, (Integer) candidate) == 0) {
                return candidate;
            }
            return read(receiver);
        }

        @Override
        @SuppressWarnings("unchecked") // Both accepted result tokens represent Integer.
        R read(T receiver) {
            int value = U.getIntAcquire(receiver, offset);
            return value == 0 ? null : (R) Integer.valueOf(value);
        }
    }

    @TrustFinalFields
    private static final class PlainPrimitiveFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        private final Wrapper kind;
        private final Object defaultValue;

        PlainPrimitiveFieldInitializer(Field field, Class<? super T> receiverType, Class<?> protectedReceiver,
                                       Function<? super T, ? extends R> computingFunction) {
            super(field, Mode.NONE, receiverType, protectedReceiver, computingFunction);
            kind = Wrapper.forPrimitiveType(field.getType());
            defaultValue = kind.zero();
        }

        @Override
        @ForceInline
        public R get(T receiver) {
            R value = read(checkedReceiver(receiver));
            return value != null ? value : onMiss(receiver);
        }

        @Override
        R checkedCandidate(T receiver) {
            R candidate = compute(receiver);
            kind.wrapperType().cast(candidate);
            // Wrapper equality distinguishes positive and negative floating-point zero.
            if (defaultValue.equals(candidate)) {
                throw new IllegalArgumentException("Cannot install the default value in a "
                        + kind.primitiveType().getTypeName() + " field");
            }
            return candidate;
        }

        @Override
        @SuppressWarnings("unchecked") // Each branch boxes the declared field type.
        R read(T receiver) {
            Object value = switch (kind) {
                case BOOLEAN -> U.getBoolean(receiver, offset);
                case BYTE    -> U.getByte(receiver, offset);
                case SHORT   -> U.getShort(receiver, offset);
                case CHAR    -> U.getChar(receiver, offset);
                case INT     -> U.getInt(receiver, offset);
                case LONG    -> U.getLong(receiver, offset);
                case FLOAT   -> U.getFloat(receiver, offset);
                case DOUBLE  -> U.getDouble(receiver, offset);
                default      -> throw new AssertionError(kind);
            };
            return defaultValue.equals(value) ? null : (R) value;
        }

        @Override
        R install(T receiver, R candidate) {
            switch (kind) {
                case BOOLEAN -> U.putBoolean(receiver, offset, (Boolean) candidate);
                case BYTE    -> U.putByte(receiver, offset, (Byte) candidate);
                case SHORT   -> U.putShort(receiver, offset, (Short) candidate);
                case CHAR    -> U.putChar(receiver, offset, (Character) candidate);
                case INT     -> U.putInt(receiver, offset, (Integer) candidate);
                case LONG    -> U.putLong(receiver, offset, (Long) candidate);
                case FLOAT   -> U.putFloat(receiver, offset, (Float) candidate);
                case DOUBLE  -> U.putDouble(receiver, offset, (Double) candidate);
                default      -> throw new AssertionError(kind);
            }
            return candidate;
        }
    }

    @TrustFinalFields
    private static final class ReferenceFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        private final Class<?> storageType;
        private final Class<?> candidateType;
        private final Class<?> readCheck;
        private final int layout;
        private final Object flatFieldLock;

        ReferenceFieldInitializer(Field field, Mode mode,
                                  Class<? super T> receiverType, Class<?> protectedReceiver,
                                  Class<? super R> resultType, Function<? super T, ? extends R> compute) {
            super(field, mode, receiverType, protectedReceiver, compute);
            this.storageType = field.getType();
            // Both bounds apply to a new value. The field itself guarantees its
            // declared type on a hit, so only a narrower result token needs a cast.
            this.readCheck = resultType.isAssignableFrom(storageType) ? null : resultType;
            this.candidateType = readCheck == null ? storageType : resultType;
            this.layout = U.fieldLayout(field);
            this.flatFieldLock = mode != Mode.NONE && layout != Unsafe.NON_FLAT_LAYOUT
                    ? flatFieldLock(field) : null;
        }

        @Override
        @ForceInline
        public R get(T receiver) {
            R observed = read(checkedReceiver(receiver));
            return observed != null ? observed : onMiss(receiver);
        }

        @Override
        R checkedCandidate(T receiver) {
            R candidate = compute(receiver);
            candidateType.cast(candidate);
            return candidate;
        }

        @Override
        R install(T receiver, R candidate) {
            if (mode == Mode.NONE) {
                if (layout == Unsafe.NON_FLAT_LAYOUT) {
                    U.putReference(receiver, offset, candidate);
                } else {
                    U.putFlatValue(receiver, offset, layout, storageType, candidate);
                }
                return candidate;
            }
            if (layout != Unsafe.NON_FLAT_LAYOUT) {
                // Publication is atomic across all initializers selecting this field.
                synchronized (flatFieldLock) {
                    R winner = read(receiver);
                    if (winner != null) {
                        return winner;
                    }
                    U.putFlatValueRelease(receiver, offset, layout, storageType, candidate);
                    return candidate;
                }
            }
            if (U.compareAndExchangeReferenceRelease(receiver, offset, null, candidate) == null) {
                return candidate;
            }
            // The release exchange's witness has only plain-read effects.
            return read(receiver);
        }

        @Override
        R read(T receiver) {
            if (mode == Mode.NONE) {
                return checkedResult(layout == Unsafe.NON_FLAT_LAYOUT
                        ? U.getReference(receiver, offset)
                        : U.getFlatValue(receiver, offset, layout, storageType));
            }
            Object value = layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReferenceAcquire(receiver, offset)
                    : U.getFlatValueAcquire(receiver, offset, layout, storageType);
            return checkedResult(value);
        }

        // R can be parameterized; only its supplied run-time token is reifiable.
        @SuppressWarnings("unchecked")
        private R checkedResult(Object value) {
            return (R) (readCheck == null ? value : readCheck.cast(value));
        }
    }
}
