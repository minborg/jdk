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

import java.util.function.Function;

import jdk.internal.reflect.CallerSensitive;
import jdk.internal.reflect.Reflection;

/**
 * Plain access to a direct reference field for code that coordinates all
 * access to its storage. The caller must confine the receiver or order its
 * construction and each handoff to another thread using happens-before.
 * This requirement applies to every initializer selecting the same field.
 */
public interface UncoordinatedFieldInitializer<T, R> {
    /**
     * Returns the installed value, computing on a miss. If the computation
     * reenters and installs a value, a normally returning outer computation
     * observes that installation. An exception from the computing function propagates.
     */
    R getOrComputeUncoordinated(T receiver);

    /**
     * Creates a plain-access initializer for a reference instance field.
     * Field selection and validation are shared with the public initializer.
     */
    @CallerSensitive
    static <T, R> UncoordinatedFieldInitializer<T, R> of(
            Class<? super T> receiverType, Class<? super R> fieldType, String name,
            Function<? super T, ? extends R> computingFunction) {
        var access = LazyFieldInitializerImpl.<T, R>of(
                Reflection.getCallerClass(), receiverType, fieldType, name, computingFunction);
        if (access instanceof UncoordinatedFieldInitializer<?, ?> view) {
            // The reference initializer implements both interfaces with the same arguments.
            @SuppressWarnings("unchecked")
            var typed = (UncoordinatedFieldInitializer<T, R>) view;
            return typed;
        }
        throw new IllegalArgumentException("Expected a reference instance field");
    }
}
