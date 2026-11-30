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

package java.lang.foreign;

import java.lang.invoke.VarHandle;

import jdk.internal.access.SharedSecrets;
import jdk.internal.foreign.BitAccessImpl;

/**
 * A bit recipe bound to a storage layout for accessing memory segments.
 * The layout determines the byte order, alignment, and number of bytes
 * accessed. Bit zero is the least significant bit of the loaded word.
 * Supported storage carriers are {@code byte}, {@code short}, {@code char},
 * {@code int}, and {@code long}, up to the width of the recipe. Narrower
 * storage is zero-extended regardless of the layout's signedness.
 *
 * <p>The accessor's plain field writes perform a read-modify-write of the
 * containing word. Concurrent updates to different fields of that word require
 * synchronization or use of the atomic operations on {@link #varHandle()}.
 * A codec writes the entire word. Its shuffles may be lossy and need not be
 * inverses.
 *
 * <p>Accesses have the same bounds, alignment, thread, lifetime, and read-only
 * restrictions as a plain {@link MemorySegment} access with the bound layout.
 * Indexed access requires a layout whose alignment is at most its byte size
 * and an index identifying a complete element in the segment.
 *
 * <p>For example, the high five bits of a big-endian RGB565 pixel can be
 * accessed independently of the other two colour channels.
 * {@snippet lang=java :
 * var pixel = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
 * var red = BitAccess.field(pixel, IntBits.Field.of(11, 5));
 * int intensity = red.getAtIndex(segment, i);
 * red.setAtIndex(segment, i, 17);
 * }
 *
 * <p>Passing a null reference argument to any method of this interface or
 * its nested interfaces throws {@link NullPointerException}.
 *
 * @since 28
 */
public sealed interface BitAccess permits BitAccess.OfInt, BitAccess.OfLong {
    /** {@return the storage layout bound to this accessor} */
    ValueLayout layout();

    /**
     * {@return a var handle with coordinates {@code (MemorySegment, long)}
     * for the segment and byte offset, and variable type {@code int} for
     * {@link OfInt} or {@code long} for {@link OfLong}}
     *
     * <p>Plain reads and writes have the same semantics as the accessor's
     * {@code get} and {@code set}. Opaque, acquire, and volatile reads decode
     * the corresponding backing load. Opaque, release, and volatile writes
     * are supported when the backing layout supports them. For a field that
     * occupies only part of its storage, these writes also require atomic
     * compare-and-exchange on the containing word, so that concurrent atomic
     * updates to neighbouring fields are preserved.
     *
     * <p>Fields in naturally aligned or more strictly aligned {@code int}
     * and {@code long} storage also support compare-and-set (including weak
     * variants) and compare-and-exchange. The expected value is compared
     * directly with the extracted field. A successful update stores the low
     * field-width bits of the new value. Compare-and-exchange returns the
     * logical field value witnessed. All other update modes, and all atomic
     * update modes on codecs, are unsupported.
     *
     * @see VarHandle#isAccessModeSupported(VarHandle.AccessMode)
     */
    default VarHandle varHandle() {
        return SharedSecrets.getJavaLangInvokeAccess().bitAccessHandle(this);
    }

    /**
     * Binds an {@code int} field to a storage layout. Reads extract the field
     * into the low bits of the result. Writes replace the field with the low
     * bits of the supplied value, preserving the other bits of the stored word.
     *
     * @param layout the storage layout
     * @param field the field within the stored word
     * @return the bound accessor
     * @throws IllegalArgumentException if the layout is unsupported, is wider
     *         than an {@code int}, or the field's exclusive end exceeds the storage width
     */
    static OfInt field(ValueLayout layout, IntBits.Field field) {
        return new BitAccessImpl.IntField(layout, field);
    }

    /**
     * Binds a {@code long} field to a storage layout. Reads extract the field
     * into the low bits of the result. Writes replace the field with the low
     * bits of the supplied value, preserving the other bits of the stored word.
     *
     * @param layout the storage layout
     * @param field the field within the stored word
     * @return the bound accessor
     * @throws IllegalArgumentException if the layout is unsupported, is wider
     *         than a {@code long}, or the field's exclusive end exceeds the storage width
     */
    static OfLong field(ValueLayout layout, LongBits.Field field) {
        return new BitAccessImpl.LongField(layout, field);
    }

    /**
     * Binds two {@code int} shuffles to a storage layout. Reads apply
     * {@code decode} to the stored word. Writes apply {@code encode} to the
     * supplied value and store the low layout-sized bits of the result.
     *
     * @param layout the storage layout
     * @param decode the shuffle from stored bits to a logical value
     * @param encode the shuffle from a logical value to stored bits
     * @return the bound accessor
     * @throws IllegalArgumentException if the layout is unsupported or wider than an {@code int}
     */
    static OfInt codec(ValueLayout layout, IntBits.Shuffle decode, IntBits.Shuffle encode) {
        return new BitAccessImpl.IntCodec(layout, decode, encode);
    }

    /**
     * Binds two {@code long} shuffles to a storage layout. Reads apply
     * {@code decode} to the stored word. Writes apply {@code encode} to the
     * supplied value and store the low layout-sized bits of the result.
     *
     * @param layout the storage layout
     * @param decode the shuffle from stored bits to a logical value
     * @param encode the shuffle from a logical value to stored bits
     * @return the bound accessor
     * @throws IllegalArgumentException if the layout is unsupported or wider than a {@code long}
     */
    static OfLong codec(ValueLayout layout, LongBits.Shuffle decode, LongBits.Shuffle encode) {
        return new BitAccessImpl.LongCodec(layout, decode, encode);
    }

    /**
     * A bit accessor with {@code int} values.
     * @since 28
     */
    sealed interface OfInt extends BitAccess permits BitAccessImpl.IntField, BitAccessImpl.IntCodec {
        /**
         * Reads a value at the given byte offset.
         * @param segment the segment to read
         * @param offset the offset in bytes
         * @return the decoded value
         */
        int get(MemorySegment segment, long offset);

        /**
         * Writes a value at the given byte offset.
         * @param segment the segment to write
         * @param offset the offset in bytes
         * @param value the logical value to write
         */
        void set(MemorySegment segment, long offset, int value);

        /**
         * Reads a value at an element index, scaled by the storage layout's byte size.
         * @param segment the segment to read
         * @param index the zero-based element index
         * @return the decoded value
         */
        default int getAtIndex(MemorySegment segment, long index) {
            return get(segment, BitAccessImpl.offsetAtIndex(layout(), segment, index));
        }

        /**
         * Writes a value at an element index, scaled by the storage layout's byte size.
         * @param segment the segment to write
         * @param index the zero-based element index
         * @param value the logical value to write
         */
        default void setAtIndex(MemorySegment segment, long index, int value) {
            set(segment, BitAccessImpl.offsetAtIndex(layout(), segment, index), value);
        }
    }

    /**
     * A bit accessor with {@code long} values.
     * @since 28
     */
    sealed interface OfLong extends BitAccess permits BitAccessImpl.LongField, BitAccessImpl.LongCodec {
        /**
         * Reads a value at the given byte offset.
         * @param segment the segment to read
         * @param offset the offset in bytes
         * @return the decoded value
         */
        long get(MemorySegment segment, long offset);

        /**
         * Writes a value at the given byte offset.
         * @param segment the segment to write
         * @param offset the offset in bytes
         * @param value the logical value to write
         */
        void set(MemorySegment segment, long offset, long value);

        /**
         * Reads a value at an element index, scaled by the storage layout's byte size.
         * @param segment the segment to read
         * @param index the zero-based element index
         * @return the decoded value
         */
        default long getAtIndex(MemorySegment segment, long index) {
            return get(segment, BitAccessImpl.offsetAtIndex(layout(), segment, index));
        }

        /**
         * Writes a value at an element index, scaled by the storage layout's byte size.
         * @param segment the segment to write
         * @param index the zero-based element index
         * @param value the logical value to write
         */
        default void setAtIndex(MemorySegment segment, long index, long value) {
            set(segment, BitAccessImpl.offsetAtIndex(layout(), segment, index), value);
        }
    }
}
