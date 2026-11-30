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

package jdk.internal.foreign;

import java.lang.foreign.BitAccess;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

public final class BitAccessImpl {
    private BitAccessImpl() {}

    private static void checkLayout(ValueLayout layout, int maxBytes) {
        Objects.requireNonNull(layout);
        if (!(layout instanceof ValueLayout.OfIntegral || layout instanceof ValueLayout.OfChar)
                || layout.byteSize() > maxBytes) {
            throw new IllegalArgumentException("Unsupported bit storage layout: " + layout);
        }
    }

    private static void checkField(ValueLayout layout, int endExclusive) {
        if (endExclusive > layout.byteSize() * Byte.SIZE) {
            throw new IllegalArgumentException("Field ends at " + endExclusive + " outside " + layout);
        }
    }

    public static long offsetAtIndex(ValueLayout layout, MemorySegment segment, long index) {
        Utils.checkElementAlignment(layout, "Layout alignment greater than its size");
        long size = layout.byteSize();
        return Objects.checkIndex(index, segment.byteSize() / size) * size;
    }

    public static long decode(BitAccess access, long bits) {
        return switch (access) {
            case IntField f -> f.field().extract((int) bits);
            case LongField f -> f.field().extract(bits);
            case IntCodec c -> c.decode().rearrange((int) bits);
            case LongCodec c -> c.decode().rearrange(bits);
        };
    }

    public static long encode(BitAccess access, long original, long value) {
        return switch (access) {
            case IntField f -> f.field().replace((int) original, (int) value);
            case LongField f -> f.field().replace(original, value);
            case IntCodec c -> c.encode().rearrange((int) value);
            case LongCodec c -> c.encode().rearrange(value);
        };
    }

    private static long readWord(ValueLayout layout, MemorySegment segment, long offset) {
        return switch (layout) {
            case ValueLayout.OfByte bytes -> Byte.toUnsignedLong(segment.get(bytes, offset));
            case ValueLayout.OfShort shorts -> Short.toUnsignedLong(segment.get(shorts, offset));
            case ValueLayout.OfChar chars -> segment.get(chars, offset);
            case ValueLayout.OfInt ints -> Integer.toUnsignedLong(segment.get(ints, offset));
            case ValueLayout.OfLong longs -> segment.get(longs, offset);
            default -> throw new AssertionError(layout);
        };
    }

    private static void writeWord(ValueLayout layout, MemorySegment segment, long offset, long word) {
        switch (layout) {
            case ValueLayout.OfByte bytes -> segment.set(bytes, offset, (byte) word);
            case ValueLayout.OfShort shorts -> segment.set(shorts, offset, (short) word);
            case ValueLayout.OfChar chars -> segment.set(chars, offset, (char) word);
            case ValueLayout.OfInt ints -> segment.set(ints, offset, (int) word);
            case ValueLayout.OfLong longs -> segment.set(longs, offset, word);
            default -> throw new AssertionError(layout);
        }
    }

    public record IntField(ValueLayout layout, IntBits.Field field) implements BitAccess.OfInt {
        public IntField {
            checkLayout(layout, Integer.BYTES);
            checkField(layout, field.endExclusive());
        }

        @Override
        public int get(MemorySegment segment, long offset) {
            return (int) BitAccessImpl.decode(this, readWord(layout, segment, offset));
        }

        @Override
        public void set(MemorySegment segment, long offset, int value) {
            long word = readWord(layout, segment, offset);
            writeWord(layout, segment, offset, BitAccessImpl.encode(this, word, value));
        }
    }

    public record IntCodec(ValueLayout layout, IntBits.Shuffle decode, IntBits.Shuffle encode)
            implements BitAccess.OfInt {
        public IntCodec {
            checkLayout(layout, Integer.BYTES);
            Objects.requireNonNull(decode);
            Objects.requireNonNull(encode);
        }

        @Override
        public int get(MemorySegment segment, long offset) {
            return (int) BitAccessImpl.decode(this, readWord(layout, segment, offset));
        }

        @Override
        public void set(MemorySegment segment, long offset, int value) {
            writeWord(layout, segment, offset, BitAccessImpl.encode(this, 0, value));
        }
    }

    public record LongField(ValueLayout layout, LongBits.Field field) implements BitAccess.OfLong {
        public LongField {
            checkLayout(layout, Long.BYTES);
            checkField(layout, field.endExclusive());
        }

        @Override
        public long get(MemorySegment segment, long offset) {
            return BitAccessImpl.decode(this, readWord(layout, segment, offset));
        }

        @Override
        public void set(MemorySegment segment, long offset, long value) {
            long word = readWord(layout, segment, offset);
            writeWord(layout, segment, offset, BitAccessImpl.encode(this, word, value));
        }
    }

    public record LongCodec(ValueLayout layout, LongBits.Shuffle decode, LongBits.Shuffle encode)
            implements BitAccess.OfLong {
        public LongCodec {
            checkLayout(layout, Long.BYTES);
            Objects.requireNonNull(decode);
            Objects.requireNonNull(encode);
        }

        @Override
        public long get(MemorySegment segment, long offset) {
            return BitAccessImpl.decode(this, readWord(layout, segment, offset));
        }

        @Override
        public void set(MemorySegment segment, long offset, long value) {
            writeWord(layout, segment, offset, BitAccessImpl.encode(this, 0, value));
        }
    }
}
