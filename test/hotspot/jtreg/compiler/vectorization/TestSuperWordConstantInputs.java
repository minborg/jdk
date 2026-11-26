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
 * @summary SuperWord should match operations with the same constant across unrolled iterations
 * @requires vm.compiler2.enabled
 * @library /test/lib /
 * @run driver compiler.vectorization.TestSuperWordConstantInputs
 */

package compiler.vectorization;

import java.util.SplittableRandom;

import compiler.lib.ir_framework.ForceInline;
import compiler.lib.ir_framework.IR;
import compiler.lib.ir_framework.IRNode;
import compiler.lib.ir_framework.Run;
import compiler.lib.ir_framework.Test;
import compiler.lib.ir_framework.TestFramework;

public class TestSuperWordConstantInputs {
    private static final int LENGTH = 4096;
    private int[] inputs = new SplittableRandom(565).ints(LENGTH).toArray();
    private int[] outputs = new int[LENGTH];
    // A runtime mask keeps the shifts visible to SuperWord after scalar IGVN.
    private int redMask = 0xf800;

    public static void main(String[] args) {
        TestFramework.runWithFlags("-XX:-UseOnStackReplacement", "-XX:MaxVectorSize=16");
    }

    @Test
    @IR(applyIf = {"UseSuperWord", "true"}, applyIfCPUFeature = {"asimd", "true"},
        counts = {IRNode.LSHIFT_VI, IRNode.VECTOR_SIZE_4, "> 0",
                  IRNode.LOAD_VECTOR_I, IRNode.VECTOR_SIZE_4, "> 0"})
    public int[] quantize() {
        int[] src = inputs;
        int[] dst = outputs;
        int mask = redMask;
        for (int i = 0; i < LENGTH; i++) {
            dst[i] = quantizePixel(src[i], mask);
        }
        return dst;
    }

    @ForceInline
    private static int quantizePixel(int argb, int redMask) {
        int p = ((argb >> 8) & redMask) | ((argb >> 5) & 0x07e0) | ((argb >> 3) & 0x001f);
        int r = (p >> 11) & 0x1f;
        int g = (p >> 5) & 0x3f;
        int b = p & 0x1f;
        r = (r << 3) | (r >> 2);
        g = (g << 2) | (g >> 4);
        b = (b << 3) | (b >> 2);
        // C2 can see the red and green shifts in either order at their OR.
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    @Run(test = "quantize")
    public void verify() {
        int[] result = quantize();
        for (int i = 0; i < LENGTH; i++) {
            int x = inputs[i];
            int expected = 0xff000000 | (x & 0x00f8fcf8)
                    | ((x >>> 5) & 0x00070007) | ((x >>> 6) & 0x00000300);
            if (result[i] != expected) {
                throw new AssertionError("Incorrect quantization at index " + i);
            }
        }
    }
}
