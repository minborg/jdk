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

package jdk.internal.util;

import java.util.Lazy.Policy;
import java.util.Lazy.Policy.Concurrency;
import java.util.Lazy.Policy.Failure;
import java.util.Lazy.Policy.Recursion;
import java.util.Objects;

import static jdk.internal.util.StandardPolicies.AT_MOST_ONCE;
import static jdk.internal.util.StandardPolicies.RACE_TO_PUBLISH;

/** The settings of a predefined or custom lazy policy. */
public record CustomPolicy(Concurrency concurrency, Failure failure, Recursion recursion) implements Policy {
    public CustomPolicy {
        Objects.requireNonNull(concurrency);
        Objects.requireNonNull(failure);
        Objects.requireNonNull(recursion);
    }

    public static Policy of(Concurrency concurrency, Failure failure, Recursion recursion) {
        if (AT_MOST_ONCE.matches(concurrency, failure, recursion)) {
            return AT_MOST_ONCE;
        }
        if (RACE_TO_PUBLISH.matches(concurrency, failure, recursion)) {
            return RACE_TO_PUBLISH;
        }
        return new CustomPolicy(concurrency, failure, recursion);
    }

    private boolean matches(Concurrency concurrency, Failure failure, Recursion recursion) {
        return this.concurrency == concurrency && this.failure == failure && this.recursion == recursion;
    }
}
