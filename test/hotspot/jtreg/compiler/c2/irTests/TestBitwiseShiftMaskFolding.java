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
 * @summary Fold constant shifts and masks through packed integer intermediates
 * @requires vm.compiler2.enabled
 * @library /test/lib /
 * @run driver compiler.c2.irTests.TestBitwiseShiftMaskFolding
 */

package compiler.c2.irTests;

import compiler.lib.ir_framework.IR;
import compiler.lib.ir_framework.IRNode;
import compiler.lib.ir_framework.Run;
import compiler.lib.ir_framework.RunInfo;
import compiler.lib.ir_framework.Test;
import compiler.lib.ir_framework.TestFramework;
import jdk.test.lib.Asserts;

public class TestBitwiseShiftMaskFolding {
    public static void main(String[] args) {
        TestFramework.run();
    }

    @Test
    @IR(failOn = {IRNode.LSHIFT, IRNode.URSHIFT, IRNode.RSHIFT, IRNode.OR})
    static int roundTripInt(int x) {
        int packed = ((x >> 20) & 0xff) | ((x & 0xff) << 8);
        return ((packed & 0xff) << 20) | ((packed >>> 8) & 0xff);
    }

    @Test
    @IR(failOn = {IRNode.LSHIFT, IRNode.URSHIFT, IRNode.RSHIFT, IRNode.OR})
    static long roundTripLong(long x) {
        long packed = (x >>> -8) | ((x & 0xffL) << 76);
        return ((packed & 0xffL) << 56) | ((packed >> 12) & 0xffL);
    }

    @Test
    static long signedAndVariable(long x, long y, int distance) {
        return ((x >> 63) & 0xff00L) | ((x >>> distance) & 0xf0L) | ((y << 60) >>> 60);
    }

    @Test
    static int overlapping(int x) {
        // Bit 31 contributes to two output bits. Two different source bits
        // also reach bit zero, and the constant forces bit 5 to one.
        return ((x >> 31) & 0x81) | ((x >>> 28) & 1) | ((x << 1) & 0x70) | 0x20;
    }

    @Run(test = {"roundTripInt", "roundTripLong", "signedAndVariable", "overlapping"})
    static void verify() {
        long random = RunInfo.getRandom().nextLong();
        check(random, ~random, (int)random);
        for (int bit = 0; bit < Long.SIZE; bit++) {
            long one = 1L << bit;
            check(one, ~one, bit);
            check(~one, one, -bit);
        }
        check(0L, -1L, Integer.MIN_VALUE);
        check(-1L, 0L, Integer.MAX_VALUE);
    }

    private static void check(long x, long y, int distance) {
        int i = (int)x;
        Asserts.assertEQ(roundTripInt(i), i & 0x0ff000ff);
        Asserts.assertEQ(roundTripLong(x), x & 0xff000000000000ffL);
        Asserts.assertEQ(signedAndVariable(x, y, distance),
                (x < 0 ? 0xff00L : 0L) | ((x >>> distance) & 0xf0L) | (y & 0xfL));
        int expected = (i < 0 ? 0x81 : 0) | ((i & (1 << 28)) != 0 ? 1 : 0)
                | ((i & 0x28) << 1) | 0x20;
        Asserts.assertEQ(overlapping(i), expected);
    }
}
