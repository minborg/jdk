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

import java.util.regex.Matcher;

/** Lexical rules shared by the bit-recipe Verilog parsers. */
abstract class VerilogParser {
    private final String expression;
    private final Matcher identifier;
    int position;

    VerilogParser(String expression) {
        this.expression = expression;
        this.identifier = VerilogExpression.SIMPLE_IDENTIFIER.matcher(expression);
    }

    final String identifier() {
        String name;
        if (take('\\')) {
            int start = position;
            while (peek() >= '!' && peek() <= '~') {
                position++;
            }
            if (position == start || !isSpace(peek())) {
                throw error("Expected a whitespace-terminated escaped identifier");
            }
            name = expression.substring(start, position);
        } else {
            identifier.region(position, expression.length());
            if (!identifier.lookingAt() || VerilogExpression.isKeyword(identifier.group())) {
                throw error("Expected an identifier");
            }
            name = identifier.group();
            position = identifier.end();
        }
        return name;
    }

    final long decimal(long limit) {
        return unsignedNumber(10, limit);
    }

    final int digit(int radix) {
        char c = peek();
        return c < 128 ? Character.digit(c, radix) : -1;
    }

    final long unsignedNumber(int radix, long limit) {
        skipSpace();
        int digit = digit(radix);
        if (digit < 0) {
            throw error("Expected a base-" + radix + " digit");
        }
        long value = 0;
        do {
            if (value > limit / radix || value == limit / radix && digit > limit % radix) {
                throw error("Number exceeds " + limit);
            }
            value = radix * value + digit;
            position++;
            while (peek() == '_') {
                position++;
            }
            digit = digit(radix);
        } while (digit >= 0);
        return value;
    }

    final boolean atPartSelectOperator() {
        skipSpace();
        return expression.startsWith("+:", position) || expression.startsWith("-:", position);
    }

    final void requireEnd() {
        skipSpace();
        if (position != expression.length()) {
            throw error("Unexpected trailing input");
        }
    }

    final char peek() {
        return position < expression.length() ? expression.charAt(position) : '\0';
    }

    static boolean isDecimal(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    final void skipSpace() {
        while (isSpace(peek())) {
            position++;
        }
    }

    final boolean take(char c) {
        skipSpace();
        if (peek() != c) {
            return false;
        }
        position++;
        return true;
    }

    final void require(char c) {
        if (!take(c)) {
            throw error("Expected '" + c + "'");
        }
    }

    final IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " at index " + position);
    }
}
