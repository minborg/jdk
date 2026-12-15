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
 * @summary Field initializers support retrying modes and check each initializer's result token
 * @enablePreview
 * @run junit FieldModes
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.Lazy.Mode;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static java.util.Lazy.Mode.EXECUTION;
import static java.util.Lazy.Mode.INITIALIZATION;
import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.*;

public class FieldModes {
    private value record Tag(int number) {}

    private static class Parent {
        @ReflectiveAccessOnly private Object value;
        @ReflectiveAccessOnly private Object hidden;
        @ReflectiveAccessOnly private String text;
        @ReflectiveAccessOnly private Tag tag;
        @ReflectiveAccessOnly private int count;
        @ReflectiveAccessOnly private long unsupported;
        @ReflectiveAccessOnly private String[] array;
    }

    private static final class Child extends Parent {
        @ReflectiveAccessOnly private Object hidden;
    }

    @Test
    void rejectsInitializationAtFactoryCreation() {
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, Object.class, "value", _ -> "x"));
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, String.class, "value", _ -> "x"));
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, String.class, "text", _ -> "x"));
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, int.class, "count", _ -> 1));
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, long.class, "unsupported", _ -> 1L));
        assertThrows(IllegalArgumentException.class,
                () -> Lazy.ofField(INITIALIZATION, Parent.class, String[].class, "array", _ -> new String[1]));
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void nestedComputationInstallsTheResult(Mode mode) {
        checkReentry(mode, String.class, "text", "inner", "outer");
        checkReentry(mode, int.class, "count", 1, 2);
        checkReentry(mode, Tag.class, "tag", new Tag(1), new Tag(2));
    }

    private static <R> void checkReentry(Mode mode, Class<R> type, String field, R installed, R discarded) {
        class Computation {
            int calls;
            final FieldInitializer<Parent, R> initializer =
                    Lazy.ofField(mode, Parent.class, type, field, this::compute);

            R compute(Parent receiver) {
                assertEquals(mode == EXECUTION, Thread.holdsLock(receiver));
                if (++calls == 1) {
                    assertEquals(installed, initializer.get(receiver));
                    return discarded;
                }
                return installed;
            }
        }
        var receiver = new Parent();
        var computation = new Computation();
        assertEquals(installed, computation.initializer.get(receiver));
        assertEquals(installed, computation.initializer.get(receiver));
        assertEquals(2, computation.calls);
    }

    @Test
    void hidingCreatesAnIndependentField() {
        var parent = Lazy.ofField(PUBLICATION, Parent.class, String.class, "hidden", _ -> "parent");
        var child = Lazy.ofField(EXECUTION, Child.class, String.class, "hidden", _ -> "child");
        var receiver = new Child();
        assertEquals("child", child.get(receiver));
        assertEquals("parent", parent.get(receiver));
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void committedSuccessIsCheckedAgainstEachView(Mode mode) {
        var writer = Lazy.ofField(mode, Parent.class, Integer.class, "value", _ -> 42);
        var wide = Lazy.ofField(mode, Parent.class, Number.class, "value", _ -> fail("Already installed"));
        FieldInitializer<Parent, ?> incompatible =
                Lazy.ofField(mode, Parent.class, String.class, "value", _ -> fail("Already installed"));
        var receiver = new Parent();
        assertEquals(42, writer.get(receiver));
        // No caller-side cast: the initializer must detect the incompatible installed value.
        assertThrows(ClassCastException.class, () -> incompatible.get(receiver));
        assertEquals(42, wide.get(receiver));
        assertEquals(42, writer.get(receiver));
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void losingInitializerChecksTheInstalledValueAgainstItsToken(Mode mode) {
        var winner = Lazy.ofField(PUBLICATION, Parent.class, String.class, "value", _ -> "winner");
        var calls = new AtomicInteger();
        FieldInitializer<Parent, ?> loser = Lazy.ofField(mode, Parent.class, Integer.class, "value", receiver -> {
            calls.incrementAndGet();
            winner.get(receiver);
            return 42;
        });
        var receiver = new Parent();
        assertThrows(ClassCastException.class, () -> loser.get(receiver));
        assertEquals("winner", winner.get(receiver));
        assertThrows(ClassCastException.class, () -> loser.get(receiver));
        assertEquals(1, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    @SuppressWarnings({"rawtypes", "unchecked"}) // An erased computing function returns an illegal candidate.
    void checkLogicalResultBeforeInstallation(Mode mode) {
        var calls = new AtomicInteger();
        Function wrong = ignored -> {
            calls.incrementAndGet();
            return "wrong";
        };
        FieldInitializer<Parent, ?> narrow = Lazy.ofField(mode, Parent.class, Integer.class, "value", wrong);
        var fallback = Lazy.ofField(mode, Parent.class, Object.class, "value", _ -> 7);
        var receiver = new Parent();
        assertThrows(ClassCastException.class, () -> narrow.get(receiver));
        assertEquals(7, fallback.get(receiver));
        assertEquals(7, narrow.get(receiver));
        assertEquals(1, calls.get());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"NONE", "PUBLICATION", "EXECUTION"})
    void nullCandidateCanBeRetried(Mode mode) {
        var calls = new AtomicInteger();
        var initializer = Lazy.ofField(mode, Parent.class, Integer.class, "value",
                _ -> calls.getAndIncrement() == 0 ? null : Integer.valueOf(42));
        var receiver = new Parent();
        assertThrows(NullPointerException.class, () -> initializer.get(receiver));
        assertEquals(42, initializer.get(receiver));
        assertEquals(2, calls.get());
    }
}
