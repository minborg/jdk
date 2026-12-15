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
 * @summary Stable field factories reject null-restricted fields
 * @enablePreview
 * @modules java.base/jdk.internal.value
 *          java.base/jdk.internal.vm.annotation
 * @requires (vm.opt.PreloadClasses == null | vm.opt.PreloadClasses == "true")
 * @run junit/othervm NullRestrictedFieldValidation
 */

import java.lang.invoke.ReflectiveAccessOnly;
import java.util.Lazy;

import jdk.internal.value.ValueClass;
import jdk.internal.vm.annotation.NullRestricted;

import org.junit.jupiter.api.Test;

import static java.util.Lazy.Mode.RACE_TO_PUBLISH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NullRestrictedFieldValidation {
    private static value class Value { }

    private static class Fields {
        @ReflectiveAccessOnly
        @NullRestricted
        private Value instanceRestricted;
        @ReflectiveAccessOnly
        private Value instanceNullable;

        Fields() {
            instanceRestricted = new Value();
            super();
        }
    }

    @Test
    void nullRestrictedInstanceFieldsAreRejected() throws ReflectiveOperationException {
        assertTrue(ValueClass.isNullRestrictedField(Fields.class.getDeclaredField("instanceRestricted")));
        assertThrows(IllegalArgumentException.class, () ->
                Lazy.ofField(RACE_TO_PUBLISH, Fields.class, Value.class, "instanceRestricted",
                        _ -> unexpectedComputation()));
    }

    @Test
    void nullableInstanceField() throws ReflectiveOperationException {
        var field = Fields.class.getDeclaredField("instanceNullable");
        assertFalse(ValueClass.isNullRestrictedField(field));
        var initializer = Lazy.ofField(RACE_TO_PUBLISH, Fields.class, Value.class, field.getName(),
                _ -> new Value());
        var receiver = new Fields();
        assertEquals(new Value(), initializer.get(receiver));
        assertEquals(new Value(), initializer.get(receiver));
    }

    private static Value unexpectedComputation() {
        throw new AssertionError("A factory must not invoke its computing function");
    }
}
