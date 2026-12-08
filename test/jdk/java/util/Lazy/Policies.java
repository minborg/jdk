/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.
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

/*
 * @test
 * @summary Verify predefined and custom lazy policies and the policy-taking factories
 * @enablePreview
 * @run junit Policies
 */

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Lazy;
import java.util.Lazy.Policy;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Policies {
    @Test
    void standardPolicies() {
        assertSame(Policy.atMostOnce(),
                Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY, Policy.Recursion.DETECT));
        assertSame(Policy.raceToPublish(),
                Policy.of(Policy.Concurrency.PUBLISH, Policy.Failure.RETRY, Policy.Recursion.UNCHECKED));
    }

    @Test
    void predefinedAndCustomPoliciesShareImplementation() {
        var custom = Policy.of(Policy.Concurrency.CONFINED, Policy.Failure.RETRY, Policy.Recursion.DETECT);
        var implementation = custom.getClass();
        assertArrayEquals(new Class<?>[] { implementation }, Policy.class.getPermittedSubclasses());
        assertSame(implementation, Policy.atMostOnce().getClass());
        assertSame(implementation, Policy.raceToPublish().getClass());
    }

    @Test
    void allCombinations() {
        Set<Policy> policies = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var concurrency : Policy.Concurrency.values()) {
            for (var failure : Policy.Failure.values()) {
                for (var recursion : Policy.Recursion.values()) {
                    Policy policy = Policy.of(concurrency, failure, recursion);
                    assertNotNull(policy);
                    assertTrue(policies.add(policy),
                            () -> "Reused a policy for " + concurrency + ", " + failure + ", " + recursion);
                }
            }
        }
    }

    @Test
    void nullSettings() {
        assertThrows(NullPointerException.class,
                () -> Policy.of(null, Policy.Failure.RETRY, Policy.Recursion.DETECT));
        assertThrows(NullPointerException.class,
                () -> Policy.of(Policy.Concurrency.SERIALIZED, null, Policy.Recursion.DETECT));
        assertThrows(NullPointerException.class,
                () -> Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.RETRY, null));
    }

    @Test
    void atMostOnceFactories() {
        Policy policy = Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY, Policy.Recursion.DETECT);
        assertEquals("value", Lazy.ofSupplier(policy, () -> "value").get());
        assertEquals("element", Lazy.ofList(policy, 1, _ -> "element").get(0));
        assertEquals("value", Lazy.ofMap(policy, Set.of("key"), _ -> "value").get("key"));
        assertEquals(Set.of("member"), Lazy.ofSet(policy, Set.of("member"), _ -> true));
    }

    @Test
    void atMostOnceRecordsFailure() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException();
        var policy = Policy.of(Policy.Concurrency.SERIALIZED, Policy.Failure.STICKY, Policy.Recursion.DETECT);
        var supplier = Lazy.ofSupplier(policy, () -> {
            calls.incrementAndGet();
            throw failure;
        });

        assertSame(failure, assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertNull(assertThrows(NoSuchElementException.class, supplier::get).getCause());
        assertEquals(1, calls.get());
    }

    @Test
    void nullPolicy() {
        assertThrows(NullPointerException.class, () -> Lazy.ofSupplier(null, () -> "value"));
        assertThrows(NullPointerException.class, () -> Lazy.ofList(null, 0, i -> i));
        assertThrows(NullPointerException.class, () -> Lazy.ofMap(null, Set.of(), k -> k));
        assertThrows(NullPointerException.class, () -> Lazy.ofSet(null, Set.of(), _ -> true));
    }
}
