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

package jdk.internal.lang;

import java.util.Arrays;

import jdk.internal.vm.annotation.Stable;
import jdk.internal.vm.annotation.TrustFinalFields;

/**
 * The source mapping and the precomputed moves for an int or long shuffle.
 */
@TrustFinalFields
final class BitShuffle {
    private static final int ZERO = IntBits.ShuffleMapping.ZERO;
    private static final int ONE = IntBits.ShuffleMapping.ONE;

    private final int[] sourceBits;
    private final long ones;
    @Stable
    private final long[] moveMasks;
    @Stable
    private final int[] encodedShifts;

    static int[] compressorSources(int wordSize, long mask) {
        int[] sources = new int[wordSize];
        int packed = 0;
        for (int bit = 0; bit < wordSize; bit++) {
            if ((mask & (1L << bit)) != 0) {
                sources[packed++] = bit;
            }
        }
        Arrays.fill(sources, packed, wordSize, ZERO);
        return sources;
    }

    static int[] expanderSources(int wordSize, long mask) {
        int[] sources = new int[wordSize];
        int packed = 0;
        for (int bit = 0; bit < wordSize; bit++) {
            sources[bit] = (mask & (1L << bit)) != 0 ? packed++ : ZERO;
        }
        return sources;
    }

    /** Mutable source map used only while building a shuffle. */
    abstract static class Wiring {
        final int[] sources;
        // Distinguishes explicitly assigned zeros from unassigned outputs.
        private long assigned;

        Wiring(int wordSize) {
            sources = new int[wordSize];
            Arrays.fill(sources, ZERO);
        }

        private void checkBit(int bit) {
            if (bit < 0 || bit >= sources.length) {
                throw new IllegalArgumentException("Bit index out of range: " + bit);
            }
        }

        final long outputMask(int output) {
            checkBit(output);
            return 1L << output;
        }

        final long outputMask(int[] outputs) {
            long mask = 0;
            for (int output : outputs) {
                long bit = outputMask(output);
                if ((mask & bit) != 0) {
                    throw new IllegalArgumentException("Duplicate output bit: " + output);
                }
                mask |= bit;
            }
            return mask;
        }

        final void connect(long outputs, int input, boolean second) {
            checkBit(input);
            assign(outputs, second ? sources.length + input : input);
        }

        final void setConstant(long outputs, int value) {
            if (value != 0 && value != 1) {
                throw new IllegalArgumentException("Expected a literal zero or one: " + value);
            }
            assign(outputs, value == 0 ? ZERO : ONE);
        }

        private void assign(long outputs, int source) {
            long overlap = assigned & outputs;
            if (overlap != 0) {
                throw new IllegalStateException("Output bit already assigned: " + Long.numberOfTrailingZeros(overlap));
            }
            for (long remaining = outputs; remaining != 0; remaining &= remaining - 1) {
                sources[Long.numberOfTrailingZeros(remaining)] = source;
            }
            assigned |= outputs;
        }
    }

    static BitShuffle ofBits(int wordSize, int[] sourceBits) {
        checkLength(sourceBits.length, wordSize, "bits");
        return new BitShuffle(sourceBits.clone());
    }

    static BitShuffle ofBytes(int wordSize, int[] sourceBytes) {
        return new BitShuffle(expandBytes(wordSize, 1, sourceBytes));
    }

    static BitShuffle reverseLowBytes(int wordSize, int byteCount) {
        int wordBytes = wordSize / Byte.SIZE;
        if (byteCount < 0 || byteCount > wordBytes) {
            throw new IllegalArgumentException("Invalid byte count: " + byteCount);
        }
        int[] sources = new int[wordBytes];
        for (int i = 0; i < byteCount; i++) {
            sources[i] = byteCount - 1 - i;
        }
        Arrays.fill(sources, byteCount, wordBytes, ZERO);
        return ofBytes(wordSize, sources);
    }

    private static void checkLength(int length, int expected, String unit) {
        if (length != expected) {
            throw new IllegalArgumentException("Expected " + expected + " source " + unit);
        }
    }

    private static int[] expandBytes(int wordSize, int inputCount, int[] sourceBytes) {
        int byteCount = wordSize / Byte.SIZE;
        checkLength(sourceBytes.length, byteCount, "bytes");
        int[] bits = new int[wordSize];
        for (int i = 0; i < byteCount; i++) {
            int source = sourceBytes[i];
            int destinationBit = i * Byte.SIZE;
            if (source == ZERO || source == ONE) {
                Arrays.fill(bits, destinationBit, destinationBit + Byte.SIZE, source);
            } else {
                if (source < 0 || source >= inputCount * byteCount) {
                    throw new IllegalArgumentException("Invalid source byte: " + source);
                }
                appendField(bits, destinationBit, source * Byte.SIZE, Byte.SIZE);
            }
        }
        return bits;
    }

    static int appendField(int[] sourceBits, int destination, int source, int width) {
        checkRemainingWidth(sourceBits, destination, width);
        for (int i = 0; i < width; i++) {
            sourceBits[destination + i] = source + i;
        }
        return destination + width;
    }

    static int appendRepeatedField(int[] sourceBits, int destination, int fieldEnd, int fieldWidth, int width) {
        checkRemainingWidth(sourceBits, destination, width);
        int end = destination + width;
        for (int i = 0; i < width; i++) {
            sourceBits[end - 1 - i] = fieldEnd - 1 - (i % fieldWidth);
        }
        return end;
    }

    static int appendLiteral(int[] sourceBits, int destination, long value, int width) {
        checkRemainingWidth(sourceBits, destination, width);
        for (int i = 0; i < width; i++) {
            sourceBits[destination + i] = ((value >>> i) & 1) == 0 ? ZERO : ONE;
        }
        return destination + width;
    }

    private static void checkRemainingWidth(int[] sourceBits, int destination, int width) {
        if (width > sourceBits.length - destination) {
            throw new IllegalArgumentException("Total width exceeds " + sourceBits.length);
        }
    }

    // The factories supply a private array.
    BitShuffle(int[] sourceBits) {
        int wordSize = sourceBits.length;
        long[] masksByShift = new long[2 * wordSize - 1];
        long constantOnes = 0;
        for (int destination = 0; destination < wordSize; destination++) {
            int source = sourceBits[destination];
            if (source == ONE) {
                constantOnes |= 1L << destination;
            } else if (source != ZERO) {
                if (source < 0 || source >= wordSize) {
                    throw new IllegalArgumentException("Invalid source bit: " + source);
                }
                // Bits that move by the same distance share one mask and shift.
                int shiftIndex = destination - source + wordSize - 1;
                masksByShift[shiftIndex] |= 1L << source;
            }
        }

        int moveCount = 0;
        for (long mask : masksByShift) {
            if (mask != 0) {
                moveCount++;
            }
        }

        long[] masks = new long[moveCount];
        int[] shifts = new int[moveCount];
        int move = 0;
        for (int i = 0; i < masksByShift.length; i++) {
            long mask = masksByShift[i];
            if (mask != 0) {
                masks[move] = mask;
                // Encode the shift as shift + wordSize to keep stable entries nonzero.
                shifts[move++] = i + 1;
            }
        }
        this.sourceBits = sourceBits;
        this.ones = constantOnes;
        this.moveMasks = masks;
        this.encodedShifts = shifts;
    }

    int rearrange(int word) {
        int result = (int) ones;
        for (int i = 0; i < moveMasks.length; i++) {
            int shift = encodedShifts[i] - Integer.SIZE;
            int bits = word & (int) moveMasks[i];
            result |= shift < 0 ? bits >>> -shift : bits << shift;
        }
        return result;
    }

    long rearrange(long word) {
        long result = ones;
        for (int i = 0; i < moveMasks.length; i++) {
            int shift = encodedShifts[i] - Long.SIZE;
            long bits = word & moveMasks[i];
            result |= shift < 0 ? bits >>> -shift : bits << shift;
        }
        return result;
    }

    String toVerilogExpression(String methodName, String[] parameterNames) {
        return VerilogExpression.shuffle(sourceBits, methodName, parameterNames);
    }

    BitShuffle andThen(BitShuffle after) {
        return new BitShuffle(compose(sourceBits, after));
    }

    private static int[] compose(int[] before, BitShuffle after) {
        int[] result = new int[before.length];
        for (int i = 0; i < result.length; i++) {
            int source = after.sourceBits[i];
            result[i] = source < 0 ? source : before[source];
        }
        return result;
    }

    /** Two disjoint output mappings whose results can be combined with OR. */
    @TrustFinalFields
    static final class Pair {
        final BitShuffle first;
        final BitShuffle second;

        static Pair ofBits(int wordSize, int[] sourceBits) {
            checkLength(sourceBits.length, wordSize, "bits");
            return new Pair(sourceBits);
        }

        static Pair ofBytes(int wordSize, int[] sourceBytes) {
            return new Pair(expandBytes(wordSize, 2, sourceBytes));
        }

        Pair(int[] sources) {
            int size = sources.length;
            int[] left = new int[size];
            int[] right = new int[size];
            for (int i = 0; i < size; i++) {
                int source = sources[i];
                if (source < ONE || source >= 2 * size) {
                    throw new IllegalArgumentException("Invalid source bit: " + source);
                }
                // The first mapping also supplies the literal bits.
                left[i] = source < size ? source : ZERO;
                right[i] = source < size ? ZERO : source - size;
            }
            first = new BitShuffle(left);
            second = new BitShuffle(right);
        }

        String toVerilogExpression(String methodName, String[] parameterNames) {
            return VerilogExpression.biShuffle(sourceBits(), methodName, parameterNames);
        }

        Pair andThen(BitShuffle after) {
            return new Pair(compose(sourceBits(), after));
        }

        private int[] sourceBits() {
            int[] sources = first.sourceBits.clone();
            for (int i = 0; i < sources.length; i++) {
                int bit = second.sourceBits[i];
                if (bit != ZERO) {
                    sources[i] = sources.length + bit;
                }
            }
            return sources;
        }
    }

    BitShuffle inverse() {
        int[] inverse = new int[sourceBits.length];
        long seen = 0;
        for (int destination = 0; destination < sourceBits.length; destination++) {
            int source = sourceBits[destination];
            if (source < 0 || (seen & (1L << source)) != 0) {
                throw new IllegalStateException("Shuffle is not a permutation");
            }
            seen |= 1L << source;
            inverse[source] = destination;
        }
        return new BitShuffle(inverse);
    }
}
