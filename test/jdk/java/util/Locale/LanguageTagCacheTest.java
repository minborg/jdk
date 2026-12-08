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
 * @summary Language tags survive cloning and serialization before and after the cache is populated
 * @library /test/lib
 * @run junit LanguageTagCacheTest
 */

import java.util.Locale;

import jdk.test.lib.util.SerializationUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

class LanguageTagCacheTest {
    private static final String TAG = "ja-JP-u-ca-japanese-x-lvariant-JP";

    @SuppressWarnings("deprecation") // Start each test with a fresh locale and a cold cache.
    private static Locale freshLocale() {
        return new Locale("ja", "JP", "JP");
    }

    @Test
    void cloneBeforeAndAfterFirstRead() {
        Locale source = freshLocale();
        Locale coldCopy = (Locale) source.clone();
        assertNotSame(source, coldCopy);
        assertEquals(source, coldCopy);
        assertEquals(TAG, coldCopy.toLanguageTag());
        assertEquals(TAG, source.toLanguageTag());

        Locale warmCopy = (Locale) source.clone();
        assertNotSame(source, warmCopy);
        assertEquals(source, warmCopy);
        assertEquals(TAG, warmCopy.toLanguageTag());
    }

    @Test
    void serializeBeforeAndAfterFirstRead() throws Exception {
        Locale source = freshLocale();
        byte[] cold = SerializationUtils.serialize(source);
        assertEquals(TAG, source.toLanguageTag());
        byte[] warm = SerializationUtils.serialize(source);
        assertArrayEquals(cold, warm);

        Locale restored = (Locale) SerializationUtils.deserialize(cold);
        assertEquals(source, restored);
        assertEquals(TAG, restored.toLanguageTag());
    }
}
