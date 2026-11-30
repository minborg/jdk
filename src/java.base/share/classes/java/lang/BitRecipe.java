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

package java.lang;

/**
 * A bit manipulation recipe whose operations can be rendered as Verilog expressions.
 *
 * @see IntBits
 * @see LongBits
 * @since 28
 */
public interface BitRecipe {
    /**
     * Returns a Verilog-2005 expression describing the result bits of an
     * instance operation on this descriptor. Operands are packed vectors
     * numbered down to bit zero, with the width of the declared Java
     * parameter. The result has the width of the Java return type.
     *
     * <p>A field supports {@code extract}, {@code extractSigned}, {@code replace},
     * {@code offset}, {@code width}, {@code endExclusive}, and {@code mask}.
     * An indexed field supports {@code extract}, {@code extractSigned}, and
     * {@code replace}. For an out-of-range index the expression yields unknown
     * bits ({@code x}). A selection supports {@code compress}, {@code expand},
     * {@code replace}, and {@code blend}. Lanes support {@code equalToMask},
     * {@code differentMask}, and {@code firstTrue}. Both shuffle types support
     * {@code rearrange}.
     *
     * <p>Names are substituted in declaration order. Omitted trailing names
     * retain their declared Java spelling. Each supplied name denotes one
     * signal and is escaped if required by Verilog.
     *
     * @apiNote For example, {@code IntBits.Field.of(11, 5).toVerilogExpression("extract", "pixel")}
     * describes the zero-extended slice {@code {27'b0, pixel[15:11]}}.
     *
     * @param methodName the Java name of the operation
     * @param parameterNames zero or more signal names, each consisting of
     *        one or more printable, non-whitespace ASCII characters
     * @return the expression
     * @throws IllegalArgumentException if the operation is unsupported by this
     *         descriptor, too many names are supplied, or a name is invalid
     * @throws NullPointerException if the method name, array, or any name is null
     */
    String toVerilogExpression(String methodName, String... parameterNames);
}
