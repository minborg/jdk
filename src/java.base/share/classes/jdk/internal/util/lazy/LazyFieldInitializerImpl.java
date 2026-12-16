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
import java.util.HashMap;
import java.util.Lazy.FieldInitializer;
import java.util.Lazy.Mode;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import jdk.internal.misc.Unsafe;
import jdk.internal.vm.annotation.DontInline;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.Wrapper;

import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkCaller;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.checkName;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.findField;
import static jdk.internal.util.lazy.LazyFieldInitializerUtil.requiresProtectedReceiverCheck;

/** Field selection, computation and publication for java.util.Lazy. */
public final class LazyFieldInitializerImpl {
    static final Unsafe U = Unsafe.getUnsafe();

    private LazyFieldInitializerImpl() {}

    public static <T, R> FieldInitializer<T, R> of(
            Class<?> caller, Mode mode, Class<T> receiverType,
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
        FieldInitializer<T, R> initializer = field.getType().isPrimitive()
                ? primitiveInitializer(field, mode, receiverType, computingFunction)
                : new ReferenceFieldInitializer<>(field, mode, receiverType, resultType, computingFunction);
        if (requiresProtectedReceiverCheck(caller, receiverType, field)) {
            return new ProtectedFieldInitializer<>(caller, initializer);
        }
        return initializer;
    }

    private static <T, R> FieldInitializer<T, R> primitiveInitializer(
            Field field, Mode mode, Class<T> receiverType,
            Function<? super T, ? extends R> computingFunction) {
        Wrapper kind = Wrapper.forPrimitiveType(field.getType());
        if (mode == Mode.NONE) {
            return switch (kind) {
                case BOOLEAN -> new PlainBooleanPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case BYTE    -> new PlainBytePrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case SHORT   -> new PlainShortPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case CHAR    -> new PlainCharPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case INT     -> new PlainIntPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case LONG    -> new PlainLongPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case FLOAT   -> new PlainFloatPrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                case DOUBLE  -> new PlainDoublePrimitiveFieldInitializer<>(field, receiverType, computingFunction);
                default -> throw new AssertionError(kind);
            };
        }
        return switch (kind) {
            case BOOLEAN -> new BooleanFieldInitializer<>(field, mode, receiverType, computingFunction);
            case BYTE    -> new ByteFieldInitializer<>(field, mode, receiverType, computingFunction);
            case SHORT   -> new ShortFieldInitializer<>(field, mode, receiverType, computingFunction);
            case CHAR    -> new CharFieldInitializer<>(field, mode, receiverType, computingFunction);
            case INT     -> new IntFieldInitializer<>(field, mode, receiverType, computingFunction);
            case LONG    -> new LongFieldInitializer<>(field, mode, receiverType, computingFunction);
            case FLOAT   -> new FloatFieldInitializer<>(field, mode, receiverType, computingFunction);
            case DOUBLE  -> new DoubleFieldInitializer<>(field, mode, receiverType, computingFunction);
            default -> throw new AssertionError(kind);
        };
    }

    // Initializers selecting the same flat field share a lock for atomic installation.
    // The association does not keep the declaring class alive.
    private static final class FlatFieldLocks {
        private static final ClassValue<Map<Field, Object>> LOCKS = new ClassValue<>() {
            @Override
            protected Map<Field, Object> computeValue(Class<?> declaringClass) {
                return new HashMap<>();
            }
        };

        static Object forField(Field field) {
            var locks = LOCKS.get(field.getDeclaringClass());
            synchronized (locks) {
                Object lock = locks.get(field);
                if (lock == null) {
                    lock = new Object();
                    locks.put(field, lock);
                }
                return lock;
            }
        }
    }

    /** Enforces the additional receiver constraint for cross-package protected access. */
    @TrustFinalFields
    private static final class ProtectedFieldInitializer<T, R> implements FieldInitializer<T, R> {
        private final Class<?> caller;
        private final FieldInitializer<T, R> delegate;

        ProtectedFieldInitializer(Class<?> caller, FieldInitializer<T, R> delegate) {
            this.caller = caller;
            this.delegate = delegate;
        }

        @Override
        @ForceInline
        public R get(T receiver) {
            // Check the caller constraint even on a cache hit. The delegate checks the owner.
            caller.cast(receiver);
            return delegate.get(receiver);
        }
    }

    @TrustFinalFields
    abstract static class AbstractFieldInitializer<T, R> implements FieldInitializer<T, R> {
        final long offset;
        private final Class<T> receiverType;
        final Function<? super T, ? extends R> computingFunction;

        AbstractFieldInitializer(Field field, Class<T> receiverType,
                                 Function<? super T, ? extends R> computingFunction) {
            this.offset = U.objectFieldOffset(field);
            this.receiverType = receiverType;
            this.computingFunction = computingFunction;
        }

        final T checkedReceiver(T receiver) {
            return receiverType.cast(Objects.requireNonNull(receiver));
        }

        @DontInline
        IllegalArgumentException illegalResult() {
            return new IllegalArgumentException("Cannot install the default value via a field initializer: " + this);
        }
    }

    @TrustFinalFields
    private static final class ReferenceFieldInitializer<T, R> extends AbstractFieldInitializer<T, R> {
        private final Mode mode;
        private final Class<?> storageType;
        private final Class<?> candidateType;
        private final Class<?> readCheck;
        private final int layout;
        private final Object flatFieldLock;

        ReferenceFieldInitializer(Field field, Mode mode, Class<T> receiverType,
                                  Class<? super R> resultType, Function<? super T, ? extends R> compute) {
            super(field, receiverType, compute);
            this.mode = mode;
            this.storageType = field.getType();
            // Both bounds apply to a new value. The field itself guarantees its
            // declared type on a hit, so only a narrower result token needs a cast.
            this.readCheck = resultType.isAssignableFrom(storageType) ? null : resultType;
            this.candidateType = readCheck == null ? storageType : resultType;
            this.layout = U.fieldLayout(field);
            this.flatFieldLock = mode != Mode.NONE && layout != Unsafe.NON_FLAT_LAYOUT
                    ? FlatFieldLocks.forField(field) : null;
        }

        @Override
        @ForceInline
        public R get(T receiver) {
            R observed = read(checkedReceiver(receiver));
            return observed != null ? observed : onMiss(receiver);
        }

        private R onMiss(T receiver) {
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

        private R checkedCandidate(T receiver) {
            R candidate = Objects.requireNonNull(computingFunction.apply(receiver));
            candidateType.cast(candidate);
            return candidate;
        }

        private R install(T receiver, R candidate) {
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

        // Use ordinary plain or acquire loads so the managed field retains its
        // normal constant-folding rules. Return null for uninitialized storage.
        private R read(T receiver) {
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
