/*
 * Copyright (c) 2025, 2026, Oracle and/or its affiliates. All rights reserved.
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

package java.util;

import jdk.internal.misc.Unsafe;
import jdk.internal.vm.annotation.AOTSafeClassInitializer;
import jdk.internal.vm.annotation.DontInline;
import jdk.internal.vm.annotation.ForceInline;
import jdk.internal.vm.annotation.Stable;

import java.util.function.Supplier;

/**
 * A lazy supplier for {@link Lazy.Mode#INITIALIZATION}.
 *
 * @param <T> type of the result
 * @implNote This implementation can be used early in the boot sequence as it does not
 * rely on reflection, MethodHandles, Streams etc.
 */
@AOTSafeClassInitializer
final class AtMostOnceSupplier<T> implements Supplier<T> {

    // Unsafe allows lazy suppliers to be used early in the boot sequence
    private static final Unsafe UNSAFE = Unsafe.getUnsafe();

    // Unsafe offset for access of the `constant` field
    private static final long CONSTANT_OFFSET =
            UNSAFE.objectFieldOffset(AtMostOnceSupplier.class, "constant");

    // Generally, fields annotated with `@Stable` are accessed by the JVM using special
    // memory semantics rules (see `parse.hpp` and `parse(1|2|3).cpp`).
    //
    // This field is used reflectively via Unsafe using explicit memory semantics.
    //
    // | Value           | Meaning        |
    // | --------------- | -------------- |
    // | `null`          | Unset          |
    // | `other`         | Set to `other` |
    //
    @Stable
    private T constant;

    private final Object mutex = new Object();

    // Underlying computing function to be used to compute the `constant` field.
    // The field needs to be `volatile` as a lazy supplier can be
    // created by one thread and computed by another thread.
    // After the function is successfully invoked, the field is set to
    // `null` to allow the function to be collected. If the function fails, the field is
    // set to the fully qualified name of the exception class. We are not storing the
    // exception class as that would have pinned the class loader of the exception.
    private volatile Object computingFunctionOrExceptionType;

    AtMostOnceSupplier(Supplier<? extends T> computingFunction) {
        this.computingFunctionOrExceptionType = computingFunction;
    }

    @ForceInline
    @Override
    public T get() {
        final T t = getAcquire();
        return (t != null) ? t : getSlowPath();
    }

    @DontInline
    private T getSlowPath() {
        preventReentry();
        synchronized (mutex) {
            T t = getAcquire();
            if (t == null) {
                final Object cf = computingFunctionOrExceptionType;
                // Don't use switch pattern matching here in order to improve startup time.
                if (cf instanceof Supplier<?> computingFunction) {
                    try {
                        @SuppressWarnings("unchecked")
                        final T newT = (T) computingFunction.get();
                        t = newT;
                        Objects.requireNonNull(t);
                        setRelease(t);
                        // Allow the underlying supplier to be collected after
                        // a successful initialization
                        computingFunctionOrExceptionType = null;
                    } catch (Throwable ex) {
                        // Release the original computing function and replace it with
                        // an exception marker
                        final String exceptionType = ex.getClass().getName().intern();
                        computingFunctionOrExceptionType = exceptionType;
                        throw unableToAccessConstant(exceptionType, ex);
                    }
                } else if (cf instanceof String exceptionType) {
                    throw unableToAccessConstant(exceptionType, null);
                } else {
                    throw new InternalError("Cannot reach here");
                }
            }
            return t;
        }
    }

    private static NoSuchElementException unableToAccessConstant(String exceptionType, Throwable cause) {
        return new NoSuchElementException("Unable to access the lazy supplier because " +
                exceptionType + " was thrown at initial computation", cause);
    }

    @Override
    public String toString() {
        return super.toString() + "[" + toStringSuffix() + "]";
    }

    private String toStringSuffix() {
        final T t = getAcquire();
        if (t == this) {
            return "(this supplier)";
        } else if (t != null) {
            return t.toString();
        } else {
            // Volatile read
            final Object cf = computingFunctionOrExceptionType;
            // There could be a race here
            if (cf != null) {
                return (cf instanceof Supplier<?> supplier)
                        ? "computing function=" + isolateToString(supplier)
                        : "failed with=" + cf;
            }
            // As we know `computingFunction` is `null` or via a volatile read, we
            // can now be sure that this lazy supplier is initialized
            return getAcquire().toString();
        }
    }


    // The acquire read pairs with publication of the computed result.
    @SuppressWarnings("unchecked")
    @ForceInline
    private T getAcquire() {
        return (T) UNSAFE.getReferenceAcquire(this, CONSTANT_OFFSET);
    }

    private void setRelease(T newValue) {
        UNSAFE.putReferenceRelease(this, CONSTANT_OFFSET, newValue);
    }

    private void preventReentry() {
        if (Thread.holdsLock(mutex)) {
            throw new IllegalStateException("Recursive invocation of a lazy supplier's computing function: " + isolateToString(computingFunctionOrExceptionType));
        }
    }

    private static String isolateToString(Object input) {
        // Protect against user-controlled `input.toString` methods that might throw or recurse.
        try {
            return input.toString();
        } catch (Throwable t) {
            return Objects.toIdentityString(input);
        }
    }
}
