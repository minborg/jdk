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
 * @summary Lazy field initializer factories accept standard functions and initialize whole fields
 * @enablePreview
 * @run junit AccessorShapes
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;
import java.util.Lazy.FieldInitializer;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.PUBLICATION;
import static org.junit.jupiter.api.Assertions.*;

public class AccessorShapes {
    private static class Fields {
        private final String input;

        Fields(String input) {
            this.input = input;
        }

        @ReflectiveAccessOnly
        private String value;

        @ReflectiveAccessOnly
        private int[] array;

        String compute() {
            return input;
        }
    }

    @Test
    void instanceFactoryUsesReceiverAndSharesStorage() {
        Function<Fields, String> computingFunction = Fields::compute;
        var initializer = Lazy.ofField(Fields.class, String.class, "value", computingFunction);
        var other = Lazy.ofField(PUBLICATION,
                Fields.class, String.class, "value", receiver -> fail("Already installed"));

        Fields first = new Fields("first");
        assertEquals("first", initializer.get(first));
        assertEquals("first", other.get(first));
        assertEquals("second", initializer.get(new Fields("second")));
    }

    @Test
    void instanceArrayFieldInstallsArrayReference() {
        var initializer = Lazy.ofField(PUBLICATION, Fields.class, int[].class, "array", receiver -> new int[2]);
        var receiver = new Fields("unused");

        int[] array = initializer.get(receiver);
        array[1] = 42;
        int[] installed = initializer.get(receiver);
        assertSame(array, installed);
        assertEquals(42, installed[1]);
    }

    @Test
    void publicShape() throws ReflectiveOperationException {
        assertEquals(FieldInitializer.class, Lazy.class.getMethod("ofField",
                Class.class, Class.class, String.class, Function.class).getReturnType());
        assertEquals(FieldInitializer.class, Lazy.class.getMethod("ofField", Lazy.Mode.class,
                Class.class, Class.class, String.class, Function.class).getReturnType());
        assertFalse(Function.class.isAssignableFrom(FieldInitializer.class));
    }
}
