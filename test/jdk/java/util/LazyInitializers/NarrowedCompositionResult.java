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
 * @summary None of the andThen overloads can narrow the final stage's result from Number to Integer
 * @enablePreview
 * @compile/fail/ref=NarrowedCompositionResult.out -XDrawDiagnostics NarrowedCompositionResult.java
 */

import java.util.LazyInitializers.ArrayElements;
import java.util.LazyInitializers.OfArray;
import java.util.LazyInitializers.OfScalar;

class NarrowedCompositionResult {
    static <T, U> void rejectNarrowing(OfScalar<T, Void, U> scalar,
                                       OfArray<T, Void, U> array,
                                       OfScalar<U, Void, Number> finalScalar,
                                       OfArray<U, Void, Number> finalArray,
                                       ArrayElements<U, Void, Number> elements) {
        OfScalar<T, Void, Integer> scalarThenScalar = scalar.andThen(finalScalar);
        OfArray<T, Void, Integer> scalarThenArray = scalar.andThen(finalArray);
        OfArray<T, Void, Integer> scalarThenElements = scalar.andThen(elements);
        OfArray<T, Void, Integer> arrayThenScalar = array.andThen(finalScalar);
    }
}
