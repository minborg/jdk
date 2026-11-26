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

/** Reduces a Verilog indexed part-select to the arguments of IndexedField.of. */
final class VerilogPartSelectParser extends VerilogParser {
    record Layout(int firstBit, int width, int stride) {}
    private record Affine(long offset, long stride) {}

    private VerilogPartSelectParser(String expression) {
        super(expression);
    }

    static Layout parse(String expression, int size) {
        var parser = new VerilogPartSelectParser(expression);
        try {
            return parser.partSelect(size);
        } catch (ArithmeticException ex) {
            throw parser.error("Part-select arithmetic overflow");
        }
    }

    private Layout partSelect(int size) {
        String word = identifier();
        require('[');
        Affine base = base(word);
        boolean descending = peek() == '-';
        position += 2; // base() stopped at +: or -:.
        int width = (int) decimal(size);
        if (width == 0) {
            throw error("Expected a positive part-select width");
        }
        require(']');
        requireEnd();
        long low = descending ? Math.subtractExact(base.offset, width - 1) : base.offset;
        return new Layout(Math.toIntExact(low), width, Math.toIntExact(base.stride));
    }

    private Affine base(String word) {
        var values = new ArrayDeque<Affine>();
        var operators = new ArrayDeque<Character>();
        String index = null;
        boolean expectOperand = true;
        while (true) {
            skipSpace();
            if (expectOperand) {
                if (take('(')) {
                    operators.push('(');
                    continue;
                }
                if (take('-')) {
                    operators.push('~'); // unary minus
                    continue;
                }
                if (take('+')) {
                    continue;
                }
                if (isDecimal(peek())) {
                    values.push(new Affine(decimal(Long.MAX_VALUE), 0));
                } else {
                    String name = identifier();
                    if (name.equals(word) || index != null && !index.equals(name)) {
                        throw error("Expected one index distinct from the input word");
                    }
                    index = name;
                    values.push(new Affine(0, 1));
                }
                expectOperand = false;
            } else if (take(')')) {
                while (!operators.isEmpty() && operators.peek() != '(') {
                    reduce(values, operators.pop());
                }
                if (operators.isEmpty()) {
                    throw error("Unexpected closing parenthesis");
                }
                operators.pop();
            } else if (atPartSelectOperator()) {
                break;
            } else {
                char op = peek();
                if (op != '+' && op != '-' && op != '*') {
                    throw error("Expected an arithmetic operator or an indexed part-select");
                }
                position++;
                while (!operators.isEmpty() && precedence(operators.peek()) >= precedence(op)) {
                    reduce(values, operators.pop());
                }
                operators.push(op);
                expectOperand = true;
            }
        }
        while (!operators.isEmpty()) {
            char op = operators.pop();
            if (op == '(') {
                throw error("Unclosed parenthesis");
            }
            reduce(values, op);
        }
        return values.pop();
    }

    private static int precedence(char op) {
        return switch (op) {
            case '(' -> 0;
            case '+', '-' -> 1;
            case '*' -> 2;
            case '~' -> 3;
            default -> throw new AssertionError(op);
        };
    }

    private void reduce(ArrayDeque<Affine> values, char op) {
        Affine right = values.pop();
        if (op == '~') {
            values.push(new Affine(Math.negateExact(right.offset), Math.negateExact(right.stride)));
            return;
        }
        Affine left = values.pop();
        values.push(switch (op) {
            case '+' -> new Affine(Math.addExact(left.offset, right.offset), Math.addExact(left.stride, right.stride));
            case '-' -> new Affine(Math.subtractExact(left.offset, right.offset),
                    Math.subtractExact(left.stride, right.stride));
            case '*' -> {
                if (left.stride != 0 && right.stride != 0) {
                    throw error("Nonlinear index expression");
                }
                // At least one operand is constant, so the product is still affine.
                long stride = left.stride == 0 ? Math.multiplyExact(left.offset, right.stride)
                                               : Math.multiplyExact(left.stride, right.offset);
                yield new Affine(Math.multiplyExact(left.offset, right.offset), stride);
            }
            default -> throw new AssertionError(op);
        });
    }
}
