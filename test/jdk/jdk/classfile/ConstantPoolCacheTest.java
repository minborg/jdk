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
 * @summary Typed and untyped constant-pool lookups share entries and preserve failed lookup semantics
 * @run junit ConstantPoolCacheTest
 */

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ConstantPoolBuilder;
import java.lang.classfile.constantpool.ConstantPoolException;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.constant.ClassDesc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConstantPoolCacheTest {
    @Test
    void coldAndCachedLookups() {
        var builder = ConstantPoolBuilder.of();
        var text = builder.stringEntry("payload");
        int wide = builder.longEntry(123).index();
        var file = ClassFile.of();
        var bytes = file.build(builder.classEntry(ClassDesc.of("Example")), builder, _ -> {});
        var model = file.parse(bytes);
        var pool = model.constantPool();

        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(text.index(), Utf8Entry.class));
        var entry = pool.entryByIndex(text.index(), StringEntry.class);
        assertSame(entry, pool.entryByIndex(text.index()));
        assertSame(entry.utf8(), pool.entryByIndex(text.utf8().index(), Utf8Entry.class));
        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(text.index(), Utf8Entry.class));

        // Reusing an inflated string does not require inflating the long or its reserved slot.
        assertEquals(text.index(), ConstantPoolBuilder.of(model).stringEntry("payload").index());
        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(wide + 1));
        assertEquals(2, pool.entryByIndex(wide).width());
        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(wide + 1));
        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(0));
        assertThrows(ConstantPoolException.class, () -> pool.entryByIndex(pool.size()));
    }
}
