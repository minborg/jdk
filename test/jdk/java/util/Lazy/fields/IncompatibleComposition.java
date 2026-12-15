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
 * @summary Field initializer composition rejects incompatible stage types and ordinary functions
 * @enablePreview
 * @compile/fail/ref=IncompatibleComposition.out -XDrawDiagnostics IncompatibleComposition.java
 */

import java.util.Lazy.FieldInitializer;
import java.util.function.Function;

class IncompatibleComposition {
    static void compose(FieldInitializer<Object, String> first,
                        FieldInitializer<Integer, Number> wrongReceiver,
                        FieldInitializer<CharSequence, Number> next,
                        Function<CharSequence, Number> function) {
        first.andThen(wrongReceiver);
        FieldInitializer<Object, Integer> narrowed = first.andThen(next);
        first.andThen(function);
        Function<Object, Number> asFunction = first.andThen(next);
    }
}
