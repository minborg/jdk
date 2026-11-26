/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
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

package build.tools.tzdb;

/** The subset of IntBits used when compiling the time-zone sources on the boot JDK. */
final class IntBits {
    private IntBits() {}

    record Field(int offset, int mask) {
        static Field endingAt(int end, int width) {
            if (end > Integer.SIZE || width < 0 || width > end) {
                throw new IllegalArgumentException("Invalid field end " + end + " and width " + width);
            }
            return new Field(end - width, (int) ((1L << width) - 1));
        }

        int extract(int word) {
            return (word >>> offset) & mask;
        }

        int replace(int word, int value) {
            return (word & ~(mask << offset)) | ((value & mask) << offset);
        }
    }
}
