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
 * @summary Check constant folding of lazy suppliers and collections and loads from caller-owned fields
 * @library /test/lib /
 * @enablePreview
 * @run driver ${test.main.class}
 */

package compiler.stable;

import compiler.lib.ir_framework.*;

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

public class LazyConstantsIrTest {

    public static void main(String[] args) {
        new TestFramework()
                .addTestClassesToBootClassPath()
                .addFlags(
                        "--enable-preview",
                        "-XX:+UnlockExperimentalVMOptions",
                        // Warmup can compile these shared accessors on their own. Keep
                        // their reads visible to C2 when it compiles the test methods.
                        "-XX:CompileCommand=inline,java.util.LazyCollections$IndexedLazyList::get",
                        "-XX:CompileCommand=inline,java.util.LazyCollections$LazySet::contains")
                .addCrossProductScenarios(
                        Set.of("-XX:+TieredCompilation", "-XX:-TieredCompilation"))
                .setDefaultWarmup(5000)
                .start();
    }

    static final int THE_VALUE = 42;

    static final Supplier<Integer> LAZY_SUPPLIER = Lazy.ofSupplier(() -> THE_VALUE);
    static final List<Integer> LAZY_LIST = Lazy.ofList(Lazy.Mode.INITIALIZATION, 1, _ -> THE_VALUE);
    static final Set<Integer> LAZY_SET = Lazy.ofSet(Lazy.Mode.INITIALIZATION, Set.of(THE_VALUE), _ -> true);
    static final Map<Integer, Integer> LAZY_MAP = Lazy.ofMap(Lazy.Mode.INITIALIZATION, Set.of(0), _ -> THE_VALUE);
    static final Supplier<Integer> PLAIN_SUPPLIER = Lazy.ofSupplier(Lazy.Mode.NONE, () -> THE_VALUE);
    static final List<Integer> PUBLISHING_LIST = Lazy.ofList(Lazy.Mode.PUBLICATION, 1, _ -> THE_VALUE);

    // For suppliers and collections:
    //  * Access should be folded.
    //  * No barriers expected for a folded access (as opposed to a non-folded).

    // Lazy supplier

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static int foldLazySupplierGet() {
        return LAZY_SUPPLIER.get();
    }

    // Lazy list

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static int foldLazyListGet() {
        return LAZY_LIST.get(0);
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR})
    static int foldLazyListSize() {
        return LAZY_LIST.size();
    }

    // Lazy map

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static int foldLazyMapGet() {
        return LAZY_MAP.get(0);
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR})
    static int foldLazyMapSize() {
        return LAZY_MAP.size();
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR})
    static int foldLazyMapHashCode() {
        return LAZY_MAP.hashCode();
    }

    // Lazy set

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static boolean foldLazySetContains() {
        return LAZY_SET.contains(THE_VALUE);
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR})
    static int foldLazySetHashCode() {
        return LAZY_SET.hashCode();
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR})
    static int foldLazySetSize() {
        return LAZY_SET.size();
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static int foldPlainSupplierGet() {
        return PLAIN_SUPPLIER.get();
    }

    @Test
    @IR(failOn = { IRNode.LOAD, IRNode.MEMBAR, IRNode.CALL })
    static int foldPublishingListGet() {
        return PUBLISHING_LIST.get(0);
    }

    // A constant receiver and initializer still require a load of the installed field.
    static final class Holder {
        @ReflectiveAccessOnly private Object plainValue;
        @ReflectiveAccessOnly private Object publishedValue;
        @ReflectiveAccessOnly private int executedValue;
    }

    static final Holder HOLDER = new Holder();
    static final Lazy.FieldInitializer<Holder, Object> PLAIN =
            Lazy.ofField(Lazy.Mode.NONE, Holder.class, Object.class, "plainValue", _ -> new Object());
    static final Lazy.FieldInitializer<Holder, Object> PUBLISHED =
            Lazy.ofField(Lazy.Mode.PUBLICATION, Holder.class, Object.class, "publishedValue", _ -> new Object());
    static final Lazy.FieldInitializer<Holder, Integer> EXECUTED =
            Lazy.ofField(Lazy.Mode.EXECUTION, Holder.class, int.class, "executedValue", _ -> THE_VALUE);

    @Test
    @IR(counts = { IRNode.LOAD_OF_FIELD, "plainValue", "> 0" })
    static Object readPlainField() {
        return PLAIN.get(HOLDER);
    }

    @Test
    @IR(counts = { IRNode.LOAD_OF_FIELD, "publishedValue", "> 0" })
    static Object readPublishedField() {
        return PUBLISHED.get(HOLDER);
    }

    @Test
    @IR(counts = { IRNode.LOAD_OF_FIELD, "executedValue", "> 0" })
    static int readExecutedField() {
        return EXECUTED.get(HOLDER);
    }
}
