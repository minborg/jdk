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
import java.util.LazyFieldInitializer;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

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

/** Implementation of the lazy field initializer factories and storage access. */
public final class LazyFieldInitializerImpl {
    private LazyFieldInitializerImpl() {}

    public static <R> LazyFieldAccess<Void, R> ofStatic(
            Class<?> caller, Class<?> owner,
            Class<? super R> fieldType,
            String name,
            Supplier<? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(fieldType);
        checkName(name);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, owner, fieldType, name, true);
        checkFieldNotFinal(field);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        if (field.getType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new StaticReferenceFieldInitializer<>(field, computingFunction);
    }

    public static <T, R> LazyFieldAccess<T, R> of(
            Class<?> caller, Class<? super T> receiverType,
            Class<? super R> fieldType,
            String name,
            Function<? super T, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(fieldType);
        checkName(name);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, receiverType, fieldType, name, false);
        checkFieldNotFinal(field);
        checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        final Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        if (field.getType() == int.class) {
            return new IntFieldInitializer<>(field, receiverType, protectedReceiver, computingFunction);
        }
        if (field.getType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new ReferenceFieldInitializer<>(field, receiverType, protectedReceiver, computingFunction);
    }

    public static <T, R, V> LazyFieldInitializer<T, V> andThen(
            LazyFieldInitializer<T, R> first,
            LazyFieldInitializer<? super R, ? extends V> next) {
        return new ComposedInitializer<>(first, Objects.requireNonNull(next));
    }

    public sealed interface LazyFieldAccess<T, R> extends LazyFieldInitializer<T, R>
            permits InstanceFieldInitializer, StaticReferenceFieldInitializer, ComposedInitializer {}

    @TrustFinalFields
    private static final class ComposedInitializer<T, R, V> implements LazyFieldAccess<T, V> {
        private final LazyFieldInitializer<T, R> first;
        private final LazyFieldInitializer<? super R, ? extends V> next;

        ComposedInitializer(LazyFieldInitializer<T, R> first,
                            LazyFieldInitializer<? super R, ? extends V> next) {
            this.first = first;
            this.next = next;
        }

        @Override
        public Optional<V> get(T receiver) {
            return first.get(receiver).flatMap(next::get);
        }

        @Override
        public V getOrCompute(T receiver) {
            return next.getOrCompute(first.getOrCompute(receiver));
        }
    }

    @TrustFinalFields
    private static class InstanceFieldLocation<T> {
        static final Unsafe U = Unsafe.getUnsafe();
        final long offset;
        private final Class<? super T> receiverType;
        private final Class<?> protectedReceiver;

        InstanceFieldLocation(Field field, Class<? super T> receiverType, Class<?> protectedReceiver) {
            this.offset = U.objectFieldOffset(field);
            this.receiverType = receiverType;
            this.protectedReceiver = protectedReceiver;
        }

        final T checkedReceiver(T receiver) {
            receiverType.cast(Objects.requireNonNull(receiver));
            if (protectedReceiver != null) {
                protectedReceiver.cast(receiver);
            }
            return receiver;
        }
    }

    @TrustFinalFields
    private abstract static sealed class InstanceFieldInitializer<T, R> extends InstanceFieldLocation<T>
            implements LazyFieldAccess<T, R> permits IntFieldInitializer, ReferenceFieldInitializer {
        private final Function<? super T, ? extends R> computingFunction;

        InstanceFieldInitializer(Field field, Class<? super T> receiverType,
                                 Class<?> protectedReceiver,
                                 Function<? super T, ? extends R> computingFunction) {
            super(field, receiverType, protectedReceiver);
            this.computingFunction = computingFunction;
        }

        final R compute(T receiver) {
            return computingFunction.apply(receiver);
        }
    }

    private static final class IntFieldInitializer<T, R> extends InstanceFieldInitializer<T, R> {
        IntFieldInitializer(Field field, Class<? super T> receiverType,
                            Class<?> protectedReceiver,
                            Function<? super T, ? extends R> computingFunction) {
            super(field, receiverType, protectedReceiver, computingFunction);
        }

        @Override
        public Optional<R> get(T receiver) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return value == 0 ? Optional.empty() : Optional.of(box(value));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return box(value == 0 ? computeAndInstall(receiver) : value);
        }

        private int computeAndInstall(T receiver) {
            int candidate = (Integer) compute(receiver);
            if (candidate == 0) {
                throw new IllegalArgumentException("Cannot install zero in an int field");
            }
            if (U.compareAndExchangeIntRelease(receiver, offset, 0, candidate) == 0) {
                return candidate;
            }
            // Acquire the winning installation before returning it.
            return U.getIntAcquire(receiver, offset);
        }

        @SuppressWarnings("unchecked") // The factory accepts only int.class or Integer.class here.
        private R box(int value) {
            return (R) Integer.valueOf(value);
        }
    }

    @TrustFinalFields
    private static final class ReferenceFieldInitializer<T, R> extends InstanceFieldInitializer<T, R>
            implements UncoordinatedFieldInitializer<T, R> {
        private final Class<?> storageType;
        private final int layout;
        private final Object flatPublicationLock;

        ReferenceFieldInitializer(Field field, Class<? super T> receiverType,
                                  Class<?> protectedReceiver,
                                  Function<? super T, ? extends R> computingFunction) {
            super(field, receiverType, protectedReceiver, computingFunction);
            this.storageType = field.getType();
            this.layout = U.fieldLayout(field);
            this.flatPublicationLock = layout == Unsafe.NON_FLAT_LAYOUT ? null
                    : FlatPublicationLocks.BY_CLASS.get(field.getDeclaringClass());
        }

        @Override
        public Optional<R> get(T receiver) {
            return Optional.ofNullable(readValue(checkedReceiver(receiver)));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver) {
            R observed = readValue(checkedReceiver(receiver));
            if (observed != null) {
                return observed;
            }
            return computeAndInstall(receiver);
        }

        @Override
        @ForceInline
        public R getOrComputeUncoordinated(T receiver) {
            R observed = readPlain(checkedReceiver(receiver));
            return observed != null ? observed : computeAndInstallPlain(receiver);
        }

        @SuppressWarnings("unchecked") // As for readValue, the caller guarantees the result type.
        private R readPlain(T receiver) {
            return (R) (layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReference(receiver, offset)
                    : U.getFlatValue(receiver, offset, layout, storageType));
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

        private R checkedCandidate(T receiver) {
            R candidate = compute(receiver);
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference field");
            }
            storageType.cast(candidate);
            return candidate;
        }

        private R computeAndInstall(T receiver) {
            R candidate = checkedCandidate(receiver);
            if (layout != Unsafe.NON_FLAT_LAYOUT) {
                // Multiple initializers can select this field. Coordinate just the
                // installation, leaving the user's computation outside the lock.
                synchronized (flatPublicationLock) {
                    R winner = readValue(receiver);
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
            return readValue(receiver);
        }

        @SuppressWarnings("unchecked") // The caller guarantees that installed values are usable as R.
        private R readValue(T receiver) {
            // A mutable nullable flat field supports atomic reads of the whole value.
            return (R) (layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReferenceAcquire(receiver, offset)
                    : U.getFlatValueAcquire(receiver, offset, layout, storageType));
        }
    }

    private static final class FlatPublicationLocks {
        static final ClassValue<Object> BY_CLASS = new ClassValue<>() {
            @Override
            protected Object computeValue(Class<?> type) {
                return new Object();
            }
        };
    }

    @TrustFinalFields
    private static final class StaticFieldLocation {
        private static final Unsafe U = Unsafe.getUnsafe();
        private final Class<?> owner;
        private final Object base;
        final long offset;

        StaticFieldLocation(Field field) {
            owner = field.getDeclaringClass();
            base = U.staticFieldBase(field);
            offset = U.staticFieldOffset(field);
        }

        Object base(Void receiver) {
            if (receiver != null) {
                throw new ClassCastException("Expected a null receiver for a static field");
            }
            U.ensureClassInitialized(owner);
            return base;
        }
    }

    @TrustFinalFields
    private static final class StaticReferenceFieldInitializer<R> implements LazyFieldAccess<Void, R> {
        private static final Unsafe U = Unsafe.getUnsafe();
        private final StaticFieldLocation location;
        private final Class<?> storageType;
        private final Supplier<? extends R> computingFunction;

        StaticReferenceFieldInitializer(Field field, Supplier<? extends R> computingFunction) {
            assert U.fieldLayout(field) == Unsafe.NON_FLAT_LAYOUT : field;
            location = new StaticFieldLocation(field);
            storageType = field.getType();
            this.computingFunction = computingFunction;
        }

        @SuppressWarnings("unchecked") // The caller guarantees that installed values are usable as R.
        private R read(Object base) {
            return (R) U.getReferenceAcquire(base, location.offset);
        }

        @Override
        public Optional<R> get(Void receiver) {
            return Optional.ofNullable(read(location.base(receiver)));
        }

        @Override
        public R getOrCompute(Void receiver) {
            Object base = location.base(receiver);
            R observed = read(base);
            if (observed != null) {
                return observed;
            }
            R candidate = computingFunction.get();
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference field");
            }
            storageType.cast(candidate);
            return U.compareAndExchangeReferenceRelease(base, location.offset, null, candidate) == null
                    ? candidate : read(base);
        }
    }
}
