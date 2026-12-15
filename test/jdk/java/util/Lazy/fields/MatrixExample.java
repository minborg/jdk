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
 * @summary Concurrent accesses in the Lazy matrix example return the installed cell for each coordinate
 * @library /test/lib
 * @enablePreview
 * @run junit MatrixExample
 */

import java.lang.invoke.MethodHandles;
import java.lang.invoke.ReflectiveAccessOnly;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Lazy;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jdk.test.lib.Utils;
import org.junit.jupiter.api.Test;

import static java.lang.invoke.ReflectiveAccessOnly.Scope.DECLARATION_AND_ELEMENTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MatrixExample {
    // The Matrix example in java.util.Lazy, with latches to make all readers
    // observe the empty slots before any reader can install a row or a cell.
    private static class Matrix {
        record Cell(int row, int column) {}
        private static final int ROWS = 4;
        private static final int COLUMNS = 8;

        @ReflectiveAccessOnly(DECLARATION_AND_ELEMENTS)
        private Cell[][] table;

        private static final Lazy.FieldInitializer<Matrix, Cell[][]> TABLE = Lazy.ofField(
                Lazy.Mode.RACE_TO_PUBLISH, Matrix.class, Cell[][].class, "table",
                _ -> new Cell[ROWS][]);
        private static final VarHandle ROW = MethodHandles.arrayElementVarHandle(Cell[][].class);
        private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(Cell[].class);

        private final CountDownLatch rowReaders;
        private final CountDownLatch cellReaders;

        Matrix(int readers) {
            rowReaders = new CountDownLatch(readers);
            cellReaders = new CountDownLatch(readers);
        }

        Cell get(int row, int column) throws InterruptedException {
            Objects.checkIndex(row, ROWS);
            Objects.checkIndex(column, COLUMNS);
            Cell[][] rows = TABLE.get(this);
            var cells = (Cell[]) ROW.getStableAcquire(rows, row);
            if (cells == null) {
                awaitReaders(rowReaders);
                var candidate = new Cell[COLUMNS];
                var witness = (Cell[]) ROW.compareAndExchange(rows, row, null, candidate);
                cells = witness == null ? candidate : witness;
            }
            var cell = (Cell) CELL.getStableAcquire(cells, column);
            if (cell != null) {
                return cell;
            }
            awaitReaders(cellReaders);
            var candidate = new Cell(row, column);
            var witness = (Cell) CELL.compareAndExchange(cells, column, null, candidate);
            return witness == null ? candidate : witness;
        }

        private static void awaitReaders(CountDownLatch readers) throws InterruptedException {
            readers.countDown();
            assertTrue(readers.await(Utils.adjustTimeout(10_000), TimeUnit.MILLISECONDS),
                    "Timed out waiting for concurrent matrix readers");
        }
    }

    @Test
    void concurrentReadsReturnInstalledCellForEachCoordinate() throws Exception {
        int row = 2;
        var columns = List.of(1, 6, 1, 6);
        var matrix = new Matrix(columns.size());
        var reads = new ArrayList<Callable<Matrix.Cell>>();
        for (int column : columns) {
            reads.add(() -> matrix.get(row, column));
        }

        try (var pool = Executors.newFixedThreadPool(columns.size())) {
            var results = pool.invokeAll(reads);
            var installedRow = (Matrix.Cell[]) Matrix.ROW.getStableAcquire(Matrix.TABLE.get(matrix), row);
            for (int i = 0; i < columns.size(); i++) {
                int column = columns.get(i);
                var cell = results.get(i).get();
                var installed = (Matrix.Cell) Matrix.CELL.getStableAcquire(installedRow, column);
                assertEquals(row, cell.row());
                assertEquals(column, cell.column());
                assertSame(installed, cell);
                assertSame(installed, matrix.get(row, column));
            }
        }
    }
}
