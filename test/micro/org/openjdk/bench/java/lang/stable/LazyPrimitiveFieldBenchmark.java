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

package org.openjdk.bench.java.lang.stable;

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Scan initialized primitive fields on distinct receivers. Use -prof gc to
 * check whether the compiler eliminates boxing when the caller unboxes.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 3, jvmArgsAppend = "--enable-preview")
@State(Scope.Thread)
@OperationsPerInvocation(LazyPrimitiveFieldBenchmark.SIZE)
public class LazyPrimitiveFieldBenchmark {
    static final int SIZE = 2048;

    private static final class Cell {
        final int input;
        @ReflectiveAccessOnly private int value;

        Cell(int input) {
            this.input = input;
        }
    }

    private static final Lazy.FieldInitializer<Cell, Integer> PUBLICATION =
            Lazy.ofField(Lazy.Mode.PUBLICATION, Cell.class, int.class, "value", c -> c.input);
    private static final Lazy.FieldInitializer<Cell, Integer> EXECUTION =
            Lazy.ofField(Lazy.Mode.EXECUTION, Cell.class, int.class, "value", c -> c.input);

    private final Cell[] published = new Cell[SIZE];
    private final Cell[] executed = new Cell[SIZE];

    @Setup
    public void setup() {
        for (int i = 0; i < SIZE; i++) {
            // Keep the values outside the default Integer cache.
            published[i] = new Cell(1024 + i);
            executed[i] = new Cell(1024 + i);
            PUBLICATION.get(published[i]);
            EXECUTION.get(executed[i]);
        }
    }

    @Benchmark
    public long publication() {
        long sum = 0;
        for (Cell cell : published) {
            sum += PUBLICATION.get(cell);
        }
        return sum;
    }

    @Benchmark
    public long execution() {
        long sum = 0;
        for (Cell cell : executed) {
            sum += EXECUTION.get(cell);
        }
        return sum;
    }
}
