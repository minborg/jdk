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
import java.util.IdentityHashMap;
import java.util.Lazy.FieldInitializer;
import java.util.Lazy.Mode;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import jdk.internal.misc.Unsafe;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.VerifyAccess;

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
        if (mode == Mode.AT_MOST_ONCE) {
            throw new IllegalArgumentException("AT_MOST_ONCE is unsupported for field initializers");
        }
        Field field = findField(caller, receiverType, resultType, name);
        checkFieldNotFinal(field);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        Class<?> storageType = field.getType();
        if (storageType.isPrimitive() && storageType != int.class) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        int layout = U.fieldLayout(field);
        // Ordinary racy initialization uses only the receiver's field and a CAS.
        FieldBinding binding = mode == Mode.SERIALIZED || layout != Unsafe.NON_FLAT_LAYOUT
                ? bindingFor(field) : null;
        if (storageType == int.class) {
            return new IntFieldInitializer<>(field, mode, binding, receiverType,
                    protectedReceiver, computingFunction);
        }
        return new ReferenceFieldInitializer<>(field, layout, mode, binding, receiverType,
                protectedReceiver, resultType, computingFunction);
    }

    static <T, R> UncoordinatedFieldInitializer<T, R> uncoordinated(
            Class<?> caller, Class<? super T> receiverType, Class<? super R> resultType,
            String name, Function<? super T, ? extends R> computingFunction) {
        FieldInitializer<T, R> initializer = of(caller, Mode.RACE_TO_PUBLISH, receiverType,
                resultType, name, computingFunction);
        if (initializer instanceof ReferenceFieldInitializer<T, R> reference) {
            return reference::getOrComputeUncoordinated;
        }
        throw new IllegalArgumentException("Expected a reference instance field");
    }

    // Share coordination for a field even when selected through different receiver classes.
    // The association does not keep the declaring class alive.
    private static final ClassValue<Map<Field, FieldBinding>> BINDINGS = new ClassValue<>() {
        @Override
        protected Map<Field, FieldBinding> computeValue(Class<?> declaringClass) {
            return new HashMap<>();
        }
    };

    private static FieldBinding bindingFor(Field field) {
        var fields = BINDINGS.get(field.getDeclaringClass());
        synchronized (fields) {
            FieldBinding binding = fields.get(field);
            if (binding == null) {
                binding = new FieldBinding();
                fields.put(field, binding);
            }
            return binding;
        }
    }

    private static final class FieldBinding {
        private IdentityHashMap<Object, Boolean> computingReceivers;

        // The receiver's monitor is reentrant. Track which field is being computed
        // so that a nested initializer for a different field can use the same receiver.
        synchronized void beginComputation(Object receiver) {
            if (computingReceivers == null) {
                computingReceivers = new IdentityHashMap<>();
            }
            if (computingReceivers.put(receiver, Boolean.TRUE) != null) {
                throw new IllegalStateException("Recursive lazy field computation");
            }
        }

        synchronized void endComputation(Object receiver) {
            computingReceivers.remove(receiver);
        }
    }

    @TrustFinalFields
    private abstract static class InstanceFieldInitializer<T, R> implements FieldInitializer<T, R> {
        final long offset;
        final FieldBinding binding;
        final Mode mode;
        private final Class<? super T> receiverType;
        private final Class<?> protectedReceiver;
        private final Function<? super T, ? extends R> computingFunction;

        InstanceFieldInitializer(Field field, Mode mode, FieldBinding binding,
                                 Class<? super T> receiverType, Class<?> protectedReceiver,
                                 Function<? super T, ? extends R> computingFunction) {
            this.offset = U.objectFieldOffset(field);
            this.mode = mode;
            this.binding = binding;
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

        // null means that the location has not been initialized.
        abstract R read(T receiver);
        abstract R checkedCandidate(T receiver);
        abstract R install(T receiver, R candidate);

        final R onMiss(T receiver) {
            if (mode == Mode.RACE_TO_PUBLISH) {
                return install(receiver, checkedCandidate(receiver));
            }
            synchronized (receiver) {
                R observed = read(receiver);
                if (observed != null) {
                    return observed;
                }
                binding.beginComputation(receiver);
                try {
                    // A RACE_TO_PUBLISH initializer can also select this field.
                    return install(receiver, checkedCandidate(receiver));
                } finally {
                    binding.endComputation(receiver);
                }
            }
        }
    }

    @TrustFinalFields
    private static final class IntFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        IntFieldInitializer(Field field, Mode mode, FieldBinding binding,
                            Class<? super T> receiverType, Class<?> protectedReceiver,
                            Function<? super T, ? extends R> computingFunction) {
            super(field, mode, binding, receiverType, protectedReceiver, computingFunction);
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
    private static final class ReferenceFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        private final Class<?> storageType;
        private final Class<?> candidateType;
        private final Class<?> readCheck;
        private final int layout;

        ReferenceFieldInitializer(Field field, int layout, Mode mode, FieldBinding binding,
                                  Class<? super T> receiverType, Class<?> protectedReceiver,
                                  Class<? super R> resultType, Function<? super T, ? extends R> compute) {
            super(field, mode, binding, receiverType, protectedReceiver, compute);
            this.storageType = field.getType();
            // Both bounds apply to a new value. The field itself guarantees its
            // declared type on a hit, so only a narrower result token needs a cast.
            this.readCheck = resultType.isAssignableFrom(storageType) ? null : resultType;
            this.candidateType = readCheck == null ? storageType : resultType;
            this.layout = layout;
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
            if (layout != Unsafe.NON_FLAT_LAYOUT) {
                // Publication is atomic across all initializers selecting this field.
                synchronized (binding) {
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

        @ForceInline
        R getOrComputeUncoordinated(T receiver) {
            R observed = readPlain(checkedReceiver(receiver));
            return observed != null ? observed : computeAndInstallPlain(receiver);
        }

        private R computeAndInstallPlain(T receiver) {
            R candidate = checkedCandidate(receiver);
            // The user's computation may have reentered and filled this field.
            R installed = readPlain(receiver);
            if (installed != null) {
                return installed;
            }
            if (layout == Unsafe.NON_FLAT_LAYOUT) {
                U.putReference(receiver, offset, candidate);
            } else {
                U.putFlatValue(receiver, offset, layout, storageType, candidate);
            }
            return candidate;
        }

        private R readPlain(T receiver) {
            return checkedResult(layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReference(receiver, offset)
                    : U.getFlatValue(receiver, offset, layout, storageType));
        }
    }
}
