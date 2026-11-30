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

import java.util.ArrayDeque;

/** Parses Verilog wiring directly into a shuffle's source-bit mapping. */
final class VerilogShuffleParser extends VerilogParser {
    private final int[] bits;
    // A null second name denotes an inferred, single input.
    private final String secondName;
    private String firstName;
    // Verilog lists the most significant bits first. Fill the mapping from the end.
    private int remaining;

    private VerilogShuffleParser(int size, String expression, String firstName, String secondName) {
        super(expression);
        this.firstName = firstName;
        this.secondName = secondName;
        this.bits = new int[size];
        this.remaining = size;
    }

    static BitShuffle parse(int size, String expression) {
        return new BitShuffle(new VerilogShuffleParser(size, expression, null, null).parse());
    }

    static BitShuffle.Pair parse(int size, String expression, String firstName, String secondName) {
        VerilogExpression.checkSignalName(firstName);
        VerilogExpression.checkSignalName(secondName);
        if (firstName.equals(secondName)) {
            throw new IllegalArgumentException("Expected two distinct input names");
        }
        return new BitShuffle.Pair(new VerilogShuffleParser(size, expression, firstName, secondName).parse());
    }

    // copies is positive only for a replication, which has an additional closing brace.
    private record Group(char close, int end, int copies) {}

    private int[] parse() {
        var groups = new ArrayDeque<Group>();
        while (true) {
            if (take('{')) {
                groups.push(new Group('}', remaining, replicationCount()));
                continue;
            }
            if (take('(')) {
                groups.push(new Group(')', remaining, 0));
                continue;
            }
            if (isDecimal(peek())) {
                literal();
            } else {
                signal();
            }

            while (!groups.isEmpty()) {
                Group group = groups.peek();
                if (group.close == '}' && take(',')) {
                    break;
                }
                require(group.close);
                groups.pop();
                if (group.copies > 0) {
                    require('}');
                    int width = group.end - remaining;
                    if (group.copies - 1 > remaining / width) {
                        throw error("Replication exceeds the word width");
                    }
                    for (int i = 1; i < group.copies; i++) {
                        int source = remaining;
                        System.arraycopy(bits, source, bits, reserve(width), width);
                    }
                }
            }
            if (groups.isEmpty()) {
                requireEnd();
                if (remaining != 0) {
                    throw error("Expected " + bits.length + " result bits, got " + (bits.length - remaining));
                }
                return bits;
            }
        }
    }

    private int replicationCount() {
        skipSpace();
        if (isDecimal(peek())) {
            int start = position;
            int n = number();
            if (take('{')) {
                if (n == 0) {
                    throw error("Expected a positive replication count");
                }
                return n;
            }
            // A sized literal can also be the first part of a concatenation.
            position = start;
        }
        return 0;
    }

    private void signal() {
        String name = identifier();
        if (firstName == null) {
            firstName = name;
        }
        int sourceBase = 0;
        if (!name.equals(firstName)) {
            if (!name.equals(secondName)) {
                throw error("Unbound input signal: " + name);
            }
            sourceBase = bits.length;
        }
        int high = bits.length - 1;
        int low = 0;
        if (take('[')) {
            high = bitIndex();
            low = take(':') ? bitIndex() : high;
            require(']');
            if (low > high) {
                throw error("Invalid bit selection");
            }
        }
        int width = high - low + 1;
        BitShuffle.appendField(bits, reserve(width), sourceBase + low, width);
    }

    private void literal() {
        int width = number();
        if (width == 0) {
            throw error("Expected a positive literal width");
        }
        require('\'');
        int radix = switch (peek()) {
            case 'b', 'B' -> 2;
            case 'o', 'O' -> 8;
            case 'd', 'D' -> 10;
            case 'h', 'H' -> 16;
            default -> throw error("Expected a literal base");
        };
        position++;
        skipSpace();
        int digit = digit(radix);
        if (digit < 0) {
            throw error("Expected a base-" + radix + " digit");
        }
        long value = 0;
        do {
            // Only the low width bits of a Verilog sized literal contribute.
            value = value * radix + digit;
            position++;
            while (peek() == '_') {
                position++;
            }
            digit = digit(radix);
        } while (digit >= 0);
        BitShuffle.appendLiteral(bits, reserve(width), value, width);
    }

    private int bitIndex() {
        int radix = 10;
        if (take('\'')) {
            if (peek() != 'h' && peek() != 'H') {
                throw error("Expected a hexadecimal index");
            }
            position++;
            radix = 16;
        }
        return (int) unsignedNumber(radix, bits.length - 1);
    }

    private int number() {
        return (int) decimal(bits.length);
    }

    private int reserve(int width) {
        if (width > remaining) {
            throw error("Result exceeds " + bits.length + " bits");
        }
        remaining -= width;
        return remaining;
    }
}
