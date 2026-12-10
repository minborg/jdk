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
import java.util.LazyInitializers.ArrayElements;
import java.util.LazyInitializers.ElementComputer;
import java.util.LazyInitializers.OfArray;
import java.util.LazyInitializers.OfScalar;
import java.util.Objects;
import java.util.Optional;

import jdk.internal.misc.Unsafe;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.TrustFinalFields;
import sun.invoke.util.VerifyAccess;

import static jdk.internal.util.lazy.LazyInitializersUtil.*;

/** Implementation of the field and array initializer factories and operations. */
public final class LazyInitializersImpl {
    private LazyInitializersImpl() {}

    public static <C, R> OfScalar<Void, C, R> ofStaticField(
            Class<?> caller, Class<?> owner,
            Class<? super R> fieldType,
            String name,
            Class<? super C> contextType,
            OfScalar.Computer<? super Void, ? super C, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(fieldType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, owner, fieldType, name, true);
        checkFieldFinalState(field, false);
        boolean fieldAndElements = checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        if (field.getType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new StaticReferenceFieldInitializer<>(field, fieldAndElements, contextType, computingFunction);
    }

    public static <T, C, R> OfScalar<T, C, R> ofField(
            Class<?> caller, Class<? super T> receiverType,
            Class<? super R> fieldType,
            String name,
            Class<? super C> contextType,
            OfScalar.Computer<? super T, ? super C, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(fieldType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, receiverType, fieldType, name, false);
        checkFieldFinalState(field, false);
        boolean fieldAndElements = checkFieldReflectiveAccessOnly(field);
        checkFieldNotNullRestricted(field);
        final Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        if (field.getType() == int.class) {
            return new IntFieldInitializer<>(field, receiverType, protectedReceiver,
                    contextType, computingFunction);
        }
        if (field.getType().isPrimitive()) {
            throw new UnsupportedOperationException("Unsupported field layout: " + field);
        }
        return new ReferenceFieldInitializer<>(field, receiverType, protectedReceiver,
                contextType, computingFunction, fieldAndElements);
    }

    public static <C, R> OfArray<Void, C, R> ofStaticArrayField(
            Class<?> caller, Class<?> owner,
            Class<? super R> arrayComponentType,
            String name,
            Class<? super C> contextType,
            OfArray.Computer<? super Void, ? super C, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(arrayComponentType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, owner, Object.class, name, true);
        checkFieldFinalState(field, true);
        checkArrayTypes(caller, field.getType(), arrayComponentType);
        checkArrayFieldReflectiveAccessOnly(field);
        var location = new StaticFieldLocation(field);
        return new IndexedInitializer<Void, C, R>(field.getType(), contextType, computingFunction) {
            @Override
            Object array(Void receiver) {
                return Unsafe.getUnsafe().getReference(location.base(receiver), location.offset);
            }
        };
    }

    public static <T, C, R> OfArray<T, C, R> ofArrayField(
            Class<?> caller, Class<? super T> receiverType,
            Class<? super R> arrayComponentType,
            String name,
            Class<? super C> contextType,
            OfArray.Computer<? super T, ? super C, ? extends R> computingFunction) {
        checkCaller(caller);
        Objects.requireNonNull(receiverType);
        Objects.requireNonNull(arrayComponentType);
        checkName(name);
        checkContextType(contextType);
        Objects.requireNonNull(computingFunction);
        final Field field = findField(caller, receiverType, Object.class, name, false);
        checkFieldFinalState(field, true);
        checkArrayTypes(caller, field.getType(), arrayComponentType);
        checkArrayFieldReflectiveAccessOnly(field);
        final Class<?> protectedReceiver = Modifier.isProtected(field.getModifiers())
                && !VerifyAccess.isSamePackage(caller, field.getDeclaringClass())
                ? caller : null;
        var location = new InstanceFieldLocation<T>(field, receiverType, protectedReceiver);
        return new IndexedInitializer<T, C, R>(field.getType(), contextType, computingFunction) {
            @Override
            Object array(T receiver) {
                return Unsafe.getUnsafe().getReference(location.checkedReceiver(receiver), location.offset);
            }
        };
    }

    public static <A, C, E> ArrayElements<A, C, E> ofArrayElements(
            Class<?> caller, Class<A> arrayType, Class<? super E> elementType, Class<? super C> contextType,
            ElementComputer<? super C, ? extends E> computer) {
        checkCaller(caller);
        Objects.requireNonNull(computer);
        checkContextType(contextType);
        checkArrayTypes(caller, arrayType, elementType);
        OfArray<A, C, E> stage = new IndexedInitializer<A, C, E>(
                arrayType, contextType, (_, index, context) -> computer.compute(index, context)) {
            @Override
            Object array(A receiver) {
                return arrayType.cast(receiver);
            }
        };
        return new ArrayElementsImpl<>(arrayType, stage);
    }

    public static <T, C, R> R getOrComputeSerialized(
            OfScalar<T, C, R> initializer, Object monitor, T receiver, C context) {
        Optional<R> observed = initializer.get(receiver);
        if (observed.isPresent()) {
            return observed.get();
        }

        synchronized (monitor) {
            // Rechecks the location before computing.
            // Any successful candidate is published before unlocking.
            return initializer.getOrCompute(receiver, context);
        }
    }

    public static <T, C, R> R getOrComputeSerialized(
            OfArray<T, C, R> initializer, Object monitor, T receiver, int index, C context) {
        Optional<R> observed = initializer.get(receiver, index);
        if (observed.isPresent()) {
            return observed.get();
        }

        synchronized (monitor) {
            // Rechecks the location before computing.
            // Any successful candidate is published before unlocking.
            return initializer.getOrCompute(receiver, index, context);
        }
    }

    public static <T, C, R, V> OfScalar<T, C, V> andThen(
            OfScalar<T, ? super C, R> first, OfScalar<? super R, ? super C, ? extends V> next) {
        Objects.requireNonNull(next);
        return new ScalarImpl<>() {
            @Override
            public Class<?> managedArrayType() {
                return ((ScalarImpl<?, ?, ?>) next).managedArrayType();
            }

            @Override
            public Optional<V> get(T receiver) {
                return first.get(receiver).flatMap(next::get);
            }

            @Override
            public V getOrCompute(T receiver, C context) {
                R intermediate = first.getOrCompute(receiver, context);
                return next.getOrCompute(intermediate, context);
            }
        };
    }

    public static <T, C, R, V> OfArray<T, C, V> andThen(
            OfScalar<T, ? super C, R> first, OfArray<? super R, ? super C, ? extends V> next) {
        Objects.requireNonNull(next);
        return new ArrayImpl<>() {
            @Override
            public Optional<V> get(T receiver, int index) {
                return first.get(receiver).flatMap(value -> next.get(value, index));
            }

            @Override
            public V getOrCompute(T receiver, int index, C context) {
                R intermediate = first.getOrCompute(receiver, context);
                return next.getOrCompute(intermediate, index, context);
            }
        };
    }

    public static <T, A, C, V> OfArray<T, C, V> andThen(
            OfScalar<T, ? super C, ? extends A> storage, ArrayElements<A, ? super C, ? extends V> elements) {
        Objects.requireNonNull(elements);
        var descriptor = (ArrayElementsImpl<A, ? super C, ? extends V>) elements;
        Class<?> declaredType = ((ScalarImpl<?, ?, ?>) storage).managedArrayType();
        if (declaredType == null) {
            throw new IllegalArgumentException("The terminal field must reserve both the field and its elements");
        }
        if (declaredType.componentType().isArray() || !descriptor.arrayType.isAssignableFrom(declaredType)) {
            throw new IllegalArgumentException("Cannot bind " + descriptor.arrayType.getTypeName()
                    + " elements to a field declared as " + declaredType.getTypeName());
        }
        return storage.andThen(descriptor.stage);
    }

    public static <T, C, R, V> OfArray<T, C, V> andThen(
            OfArray<T, ? super C, R> first, OfScalar<? super R, ? super C, ? extends V> next) {
        Objects.requireNonNull(next);
        return new ArrayImpl<>() {
            @Override
            public Optional<V> get(T receiver, int index) {
                return first.get(receiver, index).flatMap(next::get);
            }

            @Override
            public V getOrCompute(T receiver, int index, C context) {
                R intermediate = first.getOrCompute(receiver, index, context);
                return next.getOrCompute(intermediate, context);
            }
        };
    }

    public non-sealed interface ScalarImpl<T, C, R> extends OfScalar<T, C, R> {
        // Declared type of the terminal field if it reserves both field and elements.
        default Class<?> managedArrayType() { return null; }
    }

    public non-sealed interface ArrayImpl<T, C, R> extends OfArray<T, C, R> {}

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
    private abstract static class InstanceFieldInitializer<T, C, R> extends InstanceFieldLocation<T>
            implements ScalarImpl<T, C, R> {
        private final Class<? super C> contextType;
        private final OfScalar.Computer<? super T, ? super C, ? extends R> computer;

        InstanceFieldInitializer(Field field, Class<? super T> receiverType,
                                 Class<?> protectedReceiver, Class<? super C> contextType,
                                 OfScalar.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver);
            this.contextType = contextType;
            this.computer = computer;
        }

        final R compute(T receiver, C context) {
            contextType.cast(context);
            return computer.compute(receiver, context);
        }
    }

    private static final class IntFieldInitializer<T, C, R> extends InstanceFieldInitializer<T, C, R> {
        IntFieldInitializer(Field field, Class<? super T> receiverType,
                            Class<?> protectedReceiver, Class<? super C> contextType,
                            OfScalar.Computer<? super T, ? super C, ? extends R> computer) {
            super(field, receiverType, protectedReceiver, contextType, computer);
        }

        @Override
        public Optional<R> get(T receiver) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return value == 0 ? Optional.empty() : Optional.of(box(value));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, C context) {
            int value = U.getIntAcquire(checkedReceiver(receiver), offset);
            return box(value == 0 ? computeAndInstall(receiver, context) : value);
        }

        private int computeAndInstall(T receiver, C context) {
            int candidate = (Integer) compute(receiver, context);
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
    private static final class ReferenceFieldInitializer<T, C, R> extends InstanceFieldInitializer<T, C, R>
            implements UncoordinatedFieldInitializer<T, C, R> {
        private final Class<?> storageType;
        private final int layout;
        private final Object flatPublicationLock;
        private final boolean fieldAndElements;

        ReferenceFieldInitializer(Field field, Class<? super T> receiverType,
                                  Class<?> protectedReceiver, Class<? super C> contextType,
                                  OfScalar.Computer<? super T, ? super C, ? extends R> computer,
                                  boolean fieldAndElements) {
            super(field, receiverType, protectedReceiver, contextType, computer);
            this.fieldAndElements = fieldAndElements;
            this.storageType = field.getType();
            this.layout = U.fieldLayout(field);
            this.flatPublicationLock = layout == Unsafe.NON_FLAT_LAYOUT ? null
                    : FlatPublicationLocks.BY_CLASS.get(field.getDeclaringClass());
        }

        @Override
        public Class<?> managedArrayType() {
            return fieldAndElements ? storageType : null;
        }

        @Override
        public Optional<R> get(T receiver) {
            return Optional.ofNullable(readValue(checkedReceiver(receiver)));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, C context) {
            R observed = readValue(checkedReceiver(receiver));
            if (observed != null) {
                return observed;
            }
            return computeAndInstall(receiver, context);
        }

        @Override
        @ForceInline
        public R getOrComputeUncoordinated(T receiver, C context) {
            R observed = readPlain(checkedReceiver(receiver));
            return observed != null ? observed : computeAndInstallPlain(receiver, context);
        }

        @SuppressWarnings("unchecked") // As for readValue, the caller guarantees the result type.
        private R readPlain(T receiver) {
            return (R) (layout == Unsafe.NON_FLAT_LAYOUT
                    ? U.getReference(receiver, offset)
                    : U.getFlatValue(receiver, offset, layout, storageType));
        }

        private R computeAndInstallPlain(T receiver, C context) {
            R candidate = checkedCandidate(receiver, context);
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

        private R checkedCandidate(T receiver, C context) {
            R candidate = compute(receiver, context);
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference field");
            }
            storageType.cast(candidate);
            return candidate;
        }

        private R computeAndInstall(T receiver, C context) {
            R candidate = checkedCandidate(receiver, context);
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

    static final class FlatPublicationLocks {
        static final ClassValue<Object> BY_CLASS = new ClassValue<>() {
            @Override
            protected Object computeValue(Class<?> type) {
                return new Object();
            }
        };
    }

    @TrustFinalFields
    private abstract static class IndexedInitializer<T, C, R> implements ArrayImpl<T, C, R> {
        private final LazyArrayElementAccess<R> access;
        private final Class<? super C> contextType;
        private final OfArray.Computer<? super T, ? super C, ? extends R> computer;

        IndexedInitializer(Class<?> arrayType, Class<? super C> contextType,
                           OfArray.Computer<? super T, ? super C, ? extends R> computer) {
            this.access = LazyArrayElementAccess.of(arrayType);
            this.contextType = contextType;
            this.computer = computer;
        }

        abstract Object array(T receiver);

        @Override
        public Optional<R> get(T receiver, int index) {
            return Optional.ofNullable(access.read(array(receiver), index));
        }

        @Override
        @ForceInline
        public R getOrCompute(T receiver, int index, C context) {
            Object array = array(receiver);
            R observed = access.read(array, index);
            if (observed != null) {
                return observed;
            }
            contextType.cast(context);
            return access.install(array, index, computer.compute(receiver, index, context));
        }
    }

    public static final class ArrayElementsImpl<A, C, E> implements ArrayElements<A, C, E> {
        private final Class<A> arrayType;
        private final OfArray<A, C, E> stage;

        private ArrayElementsImpl(Class<A> arrayType, OfArray<A, C, E> stage) {
            this.arrayType = arrayType;
            this.stage = stage;
        }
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
    private static final class StaticReferenceFieldInitializer<C, R> implements ScalarImpl<Void, C, R> {
        private static final Unsafe U = Unsafe.getUnsafe();
        private final StaticFieldLocation location;
        private final Class<?> storageType;
        private final boolean fieldAndElements;
        private final Class<? super C> contextType;
        private final OfScalar.Computer<? super Void, ? super C, ? extends R> computer;

        StaticReferenceFieldInitializer(Field field, boolean fieldAndElements, Class<? super C> contextType,
                                        OfScalar.Computer<? super Void, ? super C, ? extends R> computer) {
            assert U.fieldLayout(field) == Unsafe.NON_FLAT_LAYOUT : field;
            location = new StaticFieldLocation(field);
            storageType = field.getType();
            this.fieldAndElements = fieldAndElements;
            this.contextType = contextType;
            this.computer = computer;
        }

        @Override
        public Class<?> managedArrayType() {
            return fieldAndElements ? storageType : null;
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
        public R getOrCompute(Void receiver, C context) {
            Object base = location.base(receiver);
            R observed = read(base);
            if (observed != null) {
                return observed;
            }
            contextType.cast(context);
            R candidate = computer.compute(receiver, context);
            if (candidate == null) {
                throw new IllegalArgumentException("Cannot install null in a reference field");
            }
            storageType.cast(candidate);
            return U.compareAndExchangeReferenceRelease(base, location.offset, null, candidate) == null
                    ? candidate : read(base);
        }
    }
}
