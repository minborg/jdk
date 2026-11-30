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

import jdk.internal.lang.LongBitsImpl;

/**
 * Defines descriptors for extracting, comparing, moving, and replacing bits in {@code long} values.
 * Bit positions are numbered from zero, starting with the least significant bit.
 * Descriptors are immutable and can be reused across values.
 *
 * @see BitRecipe
 * @since 28
 */
public final class LongBits {
    private LongBits() {}

    /**
     * A contiguous range of bits in a {@code long}.
     *
     * @since 28
     */
    public sealed interface Field extends BitRecipe, Shuffle.Part permits LongBitsImpl.Field {
        /**
         * Creates a field with the given offset and width.
         *
         * @param offset the position of the least significant bit of the field
         * @param width the number of bits in the field
         * @return the field
         * @throws IllegalArgumentException if the offset or width is negative,
         *         or their sum exceeds {@link Long#SIZE}
         */
        static Field of(int offset, int width) {
            return LongBitsImpl.ofField(offset, width);
        }

        /**
         * Creates a field with the given exclusive end and width. The offset
         * is {@code endExclusive - width}. A width of zero yields an empty
         * field at the given end.
         *
         * @param endExclusive the exclusive end of the field
         * @param width the number of bits in the field
         * @return the field
         * @throws IllegalArgumentException if {@code width < 0},
         *         {@code width > endExclusive}, or
         *         {@code endExclusive > Long.SIZE}
         */
        static Field endingAt(int endExclusive, int width) {
            if (width < 0 || width > endExclusive || endExclusive > Long.SIZE) {
                throw new IllegalArgumentException("Invalid bit field end " + endExclusive + " and width " + width);
            }
            return of(endExclusive - width, width);
        }

        /**
         * Creates a field containing the bits from {@code fromInclusive},
         * inclusive, to {@code toExclusive}, exclusive. Equal endpoints yield
         * an empty field at that position.
         *
         * @param fromInclusive the inclusive start of the range
         * @param toExclusive the exclusive end of the range
         * @return the field
         * @throws IllegalArgumentException if {@code fromInclusive < 0},
         *         {@code fromInclusive > toExclusive}, or {@code toExclusive > Long.SIZE}
         */
        static Field ofRange(int fromInclusive, int toExclusive) {
            return LongBitsImpl.fieldOfRange(fromInclusive, toExclusive);
        }

        /**
         * Creates a field containing all bits from {@code firstBit} through
         * {@code lastBit}, inclusive.
         *
         * @param firstBit the position of the least significant bit
         * @param lastBit the position of the most significant bit
         * @return the field
         * @throws IllegalArgumentException if {@code firstBit < 0},
         *         {@code firstBit > lastBit}, or {@code lastBit >= Long.SIZE}
         */
        static Field ofClosedRange(int firstBit, int lastBit) {
            return LongBitsImpl.fieldOfClosedRange(firstBit, lastBit);
        }

        /**
         * Creates a field from a mask with a contiguous run of set bits.
         * A zero mask yields a field of width zero at offset zero.
         *
         * @param mask the bits included in the field
         * @return the field
         * @throws IllegalArgumentException if the set bits are not contiguous
         */
        static Field fromMask(long mask) {
            return LongBitsImpl.fieldFromMask(mask);
        }

        /** {@return the offset of this field} */
        int offset();

        /** {@return the number of bits in this field} */
        @Override
        int width();

        /**
         * {@return the exclusive end of this field}
         * This is the sum of its {@linkplain #offset() offset} and
         * {@linkplain #width() width}. An empty field ends at its offset.
         * The exclusive end can be as large as {@link Long#SIZE}.
         */
        default int endExclusive() {
            return offset() + width();
        }

        /** {@return the mask of this field in its original position} */
        long mask();

        /**
         * Extracts this field into the low bits of the result, with other bits
         * set to zero.
         *
         * @param word the word containing the field
         * @return the extracted bits, or zero for an empty field
         */
        long extract(long word);

        /**
         * Extracts this field and sign-extends its most significant bit.
         *
         * @param word the word containing the field
         * @return the sign-extended field, or zero for an empty field
         */
        long extractSigned(long word);

        /**
         * Replaces this field with the low {@linkplain #width() width} bits of
         * {@code value}, preserving the other bits of {@code word}.
         *
         * @param word the word containing the field
         * @param value the replacement value
         * @return the updated word, or the original word for an empty field
         */
        long replace(long word, long value);
    }

    /**
     * Equally spaced fields of the same width in a {@code long}.
     * The field at index {@code i} has offset {@code firstBit + i * strideBits}.
     *
     * @since 28
     */
    public sealed interface IndexedField extends BitRecipe permits LongBitsImpl.IndexedField {
        /**
         * Creates an indexed field descriptor. The stride can be negative or
         * zero, and consecutive fields may overlap.
         *
         * @param firstBit the offset of the field at index zero
         * @param width the number of bits in each field
         * @param strideBits the difference in offset between successive fields
         * @param count the number of fields
         * @return the indexed field descriptor
         * @throws IllegalArgumentException if the count is not positive, the
         *         width is negative, or any field falls outside the word
         */
        static IndexedField of(int firstBit, int width, int strideBits, int count) {
            return LongBitsImpl.ofIndexedField(firstBit, width, strideBits, count);
        }

        /**
         * Creates equally spaced fields from a Verilog indexed part-select of the
         * form {@code word[base +: width]} or {@code word[base -: width]}.
         * The base names the low bit for {@code +:} and the high bit for {@code -:}.
         * The width is a positive decimal constant. The base may use decimal
         * constants, one index identifier distinct from the word, parentheses,
         * addition, subtraction, and multiplication by constants. It must describe
         * an offset plus a constant stride times the index. A constant base gives
         * a stride of zero.
         *
         * <p>For example, {@code fromVerilogExpression("word[28 - i * 4 +: 4]", 8)}
         * is equivalent to {@code of(28, 4, -4, 8)}.
         *
         * @param partSelect the indexed part-select
         * @param count the number of valid indices, starting at zero
         * @return the indexed field descriptor
         * @throws IllegalArgumentException if the syntax or layout is invalid,
         *         the offset or stride cannot be represented as an {@code int},
         *         the count is not positive, or any field falls outside the word
         * @throws NullPointerException if the part-select is null
         */
        static IndexedField fromVerilogExpression(String partSelect, int count) {
            return LongBitsImpl.indexedFieldFromVerilogExpression(partSelect, count);
        }

        /**
         * Creates a selection of all bits in the indexed fields. A bit
         * belonging to more than one field is selected once.
         *
         * @return the selection, which is empty if the field width is zero
         */
        Selection asSelection();

        /**
         * Extracts the indexed field into the low bits of the result, with
         * other bits set to zero.
         *
         * @param word the word containing the fields
         * @param index the index of the field
         * @return the extracted bits, or zero for a field of width zero
         * @throws IndexOutOfBoundsException if the index is out of range
         */
        long extract(long word, int index);

        /**
         * Extracts the indexed field and sign-extends its most significant bit.
         *
         * @param word the word containing the fields
         * @param index the index of the field
         * @return the sign-extended field, or zero for a field of width zero
         * @throws IndexOutOfBoundsException if the index is out of range
         */
        long extractSigned(long word, int index);

        /**
         * Replaces the indexed field with the low bits of {@code value},
         * preserving the other bits of {@code word}.
         *
         * @param word the word containing the fields
         * @param index the index of the field
         * @param value the replacement value
         * @return the updated word, or the original word for a field of width zero
         * @throws IndexOutOfBoundsException if the index is out of range
         */
        long replace(long word, int index, long value);
    }

    /**
     * Equal-width, nonoverlapping lanes covering one {@code long} word.
     * Lane zero occupies the least significant bits. A lane mask has one
     * bit per lane, with bit zero corresponding to lane zero.
     * For example, {@code Lanes.ofWidth(8).equalToMask(0x1122_0033_4400_5566L, 0)}
     * returns {@code 0x24}.
     *
     * @since 28
     */
    public sealed interface Lanes extends BitRecipe permits LongBitsImpl.Lanes {
        /**
         * Creates a layout of lanes of the given bit width.
         *
         * @param width the number of bits in each lane
         * @return the lane layout
         * @throws IllegalArgumentException if the width is not a positive divisor of {@link Long#SIZE}
         */
        static Lanes ofWidth(int width) {
            return new LongBitsImpl.Lanes(width);
        }

        /**
         * Compares each lane with the low lane-width bits of {@code value}.
         *
         * @param word the packed lanes
         * @param value the value to match in every lane
         * @return a mask with exactly the matching lanes set
         */
        long equalToMask(long word, long value);

        /**
         * Compares corresponding lanes in two words.
         *
         * @param first the first packed word
         * @param second the second packed word
         * @return a mask with exactly the differing lanes set
         */
        long differentMask(long first, long second);

        /**
         * Finds the lowest numbered lane selected by a mask. Bits above
         * the last lane are ignored.
         *
         * @param mask the lane mask
         * @return the index of the first selected lane, or the lane count if none is selected
         */
        int firstTrue(long mask);
    }

    /**
     * A mask selecting any subset of the bits in a {@code long}.
     *
     * @since 28
     */
    public sealed interface Selection extends BitRecipe permits LongBitsImpl.Selection {
        /**
         * Creates a builder that selects bits starting at the most significant
         * bit of a {@code long} and proceeds toward the least significant bit.
         *
         * @return a new builder with all {@link Long#SIZE} bits remaining
         */
        static Builder highToLow() {
            return highToLow(Long.SIZE);
        }

        /**
         * Creates a builder that selects from the low {@code width} bits of
         * a word, starting at bit {@code width - 1} and proceeding toward bit
         * zero. Higher bits are unselected. A width of zero creates a builder
         * with no bits remaining.
         *
         * @param width the number of low bits available to the builder
         * @return a new builder with {@code width} bits remaining
         * @throws IllegalArgumentException if {@code width} is negative or
         *         greater than {@link Long#SIZE}
         */
        static Builder highToLow(int width) {
            return new LongBitsImpl.SelectionBuilder(width);
        }

        /**
         * A mutable builder that consumes consecutive groups of bits from
         * most to least significant. Each step advances past the whole group.
         * A step with invalid widths throws before changing the builder.
         *
         * @since 28
         */
        sealed interface Builder permits LongBitsImpl.SelectionBuilder {
            /**
             * Selects the next {@code width} bits and advances past them.
             *
             * @param width the number of bits to select
             * @return this builder
             * @throws IllegalArgumentException if the width is negative or
             *         exceeds the number of remaining bits
             */
            default Builder take(int width) {
                return takeHigh(width, width);
            }

            /**
             * Advances past the next {@code width} bits, leaving them unselected.
             *
             * @param width the number of bits to skip
             * @return this builder
             * @throws IllegalArgumentException if the width is negative or
             *         exceeds the number of remaining bits
             */
            default Builder skip(int width) {
                return takeHigh(width, 0);
            }

            /**
             * Selects the highest {@code width} bits of the next group and
             * advances past all {@code groupWidth} bits. For example,
             * {@code takeHigh(8, 5)} takes the next five bits and skips three.
             *
             * @param groupWidth the number of bits to consume
             * @param width the number of high bits to select within the group
             * @return this builder
             * @throws IllegalArgumentException if the group width is negative or
             *         exceeds the number of remaining bits, or if {@code width}
             *         is outside the range from zero through {@code groupWidth}
             */
            Builder takeHigh(int groupWidth, int width);

            /**
             * Builds a selection from the bits taken so far. Any remaining
             * low bits are unselected. The builder may continue from its
             * current position independently of the returned selection.
             *
             * @return the selection
             */
            Selection build();
        }

        /**
         * Creates a selection of the set bits in the mask.
         *
         * @param mask the bits to select
         * @return the selection
         */
        static Selection ofMask(long mask) {
            return LongBitsImpl.selectionOfMask(mask);
        }

        /**
         * Creates a selection of all bits in the given fields. Field order
         * does not affect the selection, and a bit belonging to more than one
         * field is selected once.
         *
         * @param fields the fields whose bits are selected
         * @return the selection, which is empty if no bits are selected
         * @throws NullPointerException if the array or any field is null
         */
        static Selection ofFields(Field... fields) {
            return LongBitsImpl.selectionOfFields(fields);
        }

        /**
         * Gathers the selected bits into the low bits of the result in order
         * from least to most significant, as in {@link Long#compress(long, long)}.
         *
         * @param word the source word
         * @return the compressed bits
         */
        long compress(long word);

        /**
         * Returns a shuffle whose {@link Shuffle#rearrange(long) rearrange} operation
         * is equivalent to {@link #compress(long)}. The shuffle gathers the selected bits in order
         * into the low bits of its result and fills the remaining bits with zeros.
         *
         * @return the compression shuffle
         */
        Shuffle compressor();

        /**
         * Deposits the low bits of {@code value} into the selected positions,
         * setting other bits to zero, as in {@link Long#expand(long, long)}.
         *
         * @param value the packed bits to deposit
         * @return the expanded bits
         */
        long expand(long value);

        /**
         * Returns a shuffle whose {@link Shuffle#rearrange(long) rearrange} operation
         * is equivalent to {@link #expand(long)}. The shuffle deposits the low input bits in order
         * into the selected positions and fills the other positions with zeros.
         *
         * @return the expansion shuffle
         */
        Shuffle expander();

        /**
         * Replaces the selected bits with the expanded bits of {@code value},
         * preserving the other bits of {@code word}.
         *
         * @param word the word containing the bits to replace
         * @param value the packed bits to deposit
         * @return the updated word
         */
        long replace(long word, long value);

        /**
         * Copies the selected bits from {@code donor} into the same positions
         * in {@code base}, preserving all unselected bits of {@code base}.
         * Equivalent to {@code replace(base, compress(donor))}.
         *
         * @param base the source of the unselected bits
         * @param donor the source of the selected bits
         * @return the blended word
         */
        long blend(long base, long donor);
    }

    /**
     * A mapping from one or two input words to one result word.
     *
     * @sealedGraph
     * @since 28
     */
    public sealed interface ShuffleMapping extends BitRecipe permits Shuffle, BiShuffle {
        /** Selects a constant zero bit or a byte filled with zero bits. */
        int ZERO = -1;

        /** Selects a constant one bit or a byte filled with one bits. */
        int ONE = -2;

        /**
         * Composes this mapping with a shuffle of its result. The composed
         * mapping accepts the same inputs as this mapping. Applying it is
         * equivalent to applying this mapping and passing its result to
         * {@code after.rearrange}.
         *
         * @param after the shuffle to apply to this mapping's result
         * @return the composed mapping
         * @throws NullPointerException if {@code after} is null
         */
        ShuffleMapping andThen(Shuffle after);
    }

    /**
     * A mapping from the result bits of an {@code long} to source bits
     * or constant bits. More than one result bit may read the same source bit.
     *
     * @since 28
     */
    public sealed interface Shuffle extends ShuffleMapping permits LongBitsImpl.Shuffle {
        /**
         * Creates a builder for wiring individual output bits in any order.
         * For example, {@code Shuffle.builder().output(1).from(3).output(0).from(7).build()}
         * copies two source bits into the low two bits of the result.
         *
         * @return an empty builder
         */
        static Builder builder() {
            return new LongBitsImpl.ShuffleBuilder();
        }

        /**
         * A builder for a {@link Shuffle}. Each output can be assigned once.
         * Unassigned outputs supply zero. Multiple outputs can read the same input bit.
         *
         * @since 28
         */
        sealed interface Builder permits LongBitsImpl.ShuffleBuilder {
            /**
             * Selects an output bit. The output is assigned when its source or
             * constant is specified. Multiple selections may be held at once.
             *
             * @param outputBit the result bit index, from 0 through 63
             * @return a selection bound to this output and builder
             * @throws IllegalArgumentException if the index is out of range
             */
            Output output(int outputBit);

            /**
             * Selects outputs to receive the same input bit or constant. For example,
             * {@code builder.output(0, 3, 7).from(5)} copies bit 5 of the input
             * word to outputs 0, 3, and 7. An empty selection assigns no outputs.
             * If any selected output has already been assigned when the source is
             * specified, the assignment fails and the builder retains its previous wiring.
             *
             * @param outputBits distinct result bit indices, each from 0 through 63
             * @return a selection bound to these outputs and this builder
             * @throws IllegalArgumentException if an index is out of range or repeated
             * @throws NullPointerException if {@code outputBits} is null
             */
            Output output(int... outputBits);

            /**
             * Returns an immutable snapshot of the current wiring. The builder
             * can be used to assign additional outputs after this call.
             *
             * @return the shuffle
             */
            Shuffle build();

            /**
             * A selection of output bits to assign together.
             *
             * @since 28
             */
            sealed interface Output permits LongBitsImpl.ShuffleOutput {
                /**
                 * Copies a bit from the input word to each selected output.
                 *
                 * @param inputBit the source bit index, from 0 through 63
                 * @return the enclosing builder
                 * @throws IllegalArgumentException if the index is out of range
                 * @throws IllegalStateException if any selected output is already assigned
                 */
                Builder from(int inputBit);

                /**
                 * Assigns the same literal bit to each selected output.
                 *
                 * @param value the literal bit, zero or one
                 * @return the enclosing builder
                 * @throws IllegalArgumentException if the value is outside the range 0 to 1
                 * @throws IllegalStateException if any selected output is already assigned
                 */
                Builder constant(int value);
            }
        }

        /**
         * An immutable part of a concatenation representing a source field,
         * a repeated source field, or a literal bit pattern.
         *
         * @since 28
         */
        sealed interface Part permits Field, LongBitsImpl.Literal, LongBitsImpl.RepeatedField {
            /** {@return the number of bits in this part} */
            int width();
        }

        /**
         * Creates a part by reading {@code field} from most to least significant
         * bit, starting over as needed until {@code width} bits have been read.
         * For example, the five bits {@code abcde} give {@code abcdeabc} at
         * width eight and {@code abc} at width three. A width of zero yields
         * an empty part.
         *
         * @param field the source field to repeat
         * @param width the number of bits in the resulting part
         * @return the shuffle part
         * @throws IllegalArgumentException if the width is outside the range
         *         from zero through {@link Long#SIZE}, or the field is empty
         *         and the width is positive
         * @throws NullPointerException if the field is null
         */
        static Part repeatToWidth(Field field, int width) {
            return LongBitsImpl.shuffleRepeatToWidth(field, width);
        }

        /**
         * Creates a literal part containing the low {@code width} bits of
         * {@code value}. A width of zero yields an empty part.
         *
         * @param value the literal bit pattern
         * @param width the number of bits in the literal
         * @return the literal part
         * @throws IllegalArgumentException if the width is outside
         *         the range from zero through {@link Long#SIZE}
         */
        static Part literal(long value, int width) {
            return LongBitsImpl.shuffleLiteral(value, width);
        }

        /**
         * Creates a literal part containing {@code width} zero bits.
         *
         * @param width the number of zero bits
         * @return the literal part
         * @throws IllegalArgumentException if the width is outside
         *         the range from zero through {@link Long#SIZE}
         */
        static Part zeros(int width) {
            return literal(0, width);
        }

        /**
         * Creates a literal part containing {@code width} one bits.
         *
         * @param width the number of one bits
         * @return the literal part
         * @throws IllegalArgumentException if the width is outside
         *         the range from zero through {@link Long#SIZE}
         */
        static Part ones(int width) {
            return literal(-1, width);
        }

        /**
         * Creates a shuffle from a Verilog wiring expression whose result is exactly
         * 64 bits wide. The expression may name a single 64-bit input signal,
         * or consist entirely of literals. A signal name may be a simple or escaped
         * Verilog identifier.
         *
         * <p>Supported forms are a whole signal, a bit or descending range selected
         * with decimal or unsized hexadecimal indices (for example, {@code word['h1F:'h0]}),
         * unsigned sized binary, octal, decimal, or hexadecimal
         * literals with known bits, concatenation, and replication by a positive
         * decimal count. Concatenations are written most significant part first.
         * Parentheses may group expressions. For example, {@code {2{word[31:0]}}}
         * copies the low half of the input into both halves of the result.
         *
         * <p>Parsing the result of {@code shuffle.toVerilogExpression("rearrange")}
         * produces a shuffle with the same bit mapping.
         *
         * @param expression the Verilog expression
         * @return the shuffle described by the expression
         * @throws IllegalArgumentException if the expression is outside the supported
         *         syntax, names multiple signals, selects a bit outside the input,
         *         or has a result width other than 64
         * @throws NullPointerException if the expression is null
         */
        static Shuffle fromVerilogExpression(String expression) {
            return LongBitsImpl.shuffleFromVerilogExpression(expression);
        }

        /**
         * Creates a two-input shuffle using the wiring syntax of
         * {@link #fromVerilogExpression(String)}. The two distinct names bind
         * the first and second arguments of {@link BiShuffle#rearrange} in
         * declaration order. The expression may use either, both, or neither.
         * Supply each name as printable, non-whitespace ASCII without Verilog
         * escaping, as in {@link BitRecipe#toVerilogExpression}.
         *
         * @param expression the full-word Verilog wiring expression
         * @param firstName the signal name for the first argument
         * @param secondName the signal name for the second argument
         * @return the two-input shuffle
         * @throws IllegalArgumentException if the expression is invalid, the
         *         input names are invalid or equal, or a signal is unbound
         * @throws NullPointerException if any argument is null
         */
        static BiShuffle fromVerilogExpression(String expression, String firstName, String secondName) {
            return LongBitsImpl.biShuffleFromVerilogExpression(expression, firstName, secondName);
        }

        /**
         * Creates a shuffle with one entry per result bit, ordered from least
         * to most significant. Each entry is the source bit index,
         * {@link #ZERO}, or {@link #ONE}.
         *
         * @param sourceBits the source for each result bit
         * @return the shuffle
         * @throws IllegalArgumentException if there are not exactly
         *         {@link Long#SIZE} entries, or an entry is neither a
         *         valid source index nor a constant
         * @throws NullPointerException if the array is null
         */
        static Shuffle ofBits(int... sourceBits) {
            return LongBitsImpl.shuffleOfBits(sourceBits);
        }

        /**
         * Creates a shuffle with one entry per result byte, ordered from
         * least to most significant. Each entry is the source byte index,
         * {@link #ZERO}, or {@link #ONE}. Bits within a byte retain their
         * order.
         *
         * @param sourceBytes the source for each result byte
         * @return the shuffle
         * @throws IllegalArgumentException if there are not exactly
         *         {@link Long#BYTES} entries, or an entry is neither a
         *         valid source index nor a constant
         * @throws NullPointerException if the array is null
         */
        static Shuffle ofBytes(int... sourceBytes) {
            return LongBitsImpl.shuffleOfBytes(sourceBytes);
        }

        /** {@return a shuffle that copies every input bit to the same result bit} */
        static Shuffle identity() {
            return LongBitsImpl.ShufflePresets.IDENTITY;
        }

        /**
         * {@return a shuffle that reverses the order of all bytes in the word}
         * Applying it has the same effect as {@link Long#reverseBytes(long)}.
         */
        static Shuffle reverseBytes() {
            return LongBitsImpl.ShufflePresets.REVERSE_BYTES;
        }

        /**
         * Reverses the order of the lowest {@code byteCount} bytes and fills
         * all higher result bytes with zeros. The order of bits within each
         * byte is preserved. A count of zero gives an all-zero result.
         *
         * @param byteCount the number of low bytes to reverse
         * @return the shuffle
         * @throws IllegalArgumentException if {@code byteCount} is negative
         *         or greater than {@link Long#BYTES}
         */
        static Shuffle reverseLowBytes(int byteCount) {
            return LongBitsImpl.shuffleReverseLowBytes(byteCount);
        }

        /**
         * Creates a shuffle that concatenates the source fields in the order
         * given, starting at the least significant bit of the result. Bits
         * within each field retain their order. The fields may overlap or
         * repeat, and unused high bits of the result are filled with zeros.
         *
         * @param fields the fields to copy into the result
         * @return the shuffle
         * @throws IllegalArgumentException if the total width exceeds
         *         {@link Long#SIZE}
         * @throws NullPointerException if the array or any field is null
         */
        static Shuffle concatFields(Field... fields) {
            return LongBitsImpl.shuffleConcatFields(fields);
        }

        /**
         * Creates a shuffle that concatenates the given parts from
         * most to least significant within the result. The last part supplies
         * the lowest bits. Bits within each part retain their order, and any
         * unused high bits are filled with zeros. Parts of width zero
         * contribute no bits. Source fields may overlap or repeat.
         *
         * @param parts the parts to concatenate
         * @return the shuffle
         * @throws IllegalArgumentException if the total width exceeds
         *         {@link Long#SIZE}
         * @throws NullPointerException if the array or any part is null
         */
        static Shuffle concatHighToLow(Part... parts) {
            return LongBitsImpl.shuffleConcatHighToLow(parts);
        }

        /**
         * Rearranges the bits of the given word according to this shuffle.
         *
         * @param word the source word
         * @return the rearranged bits
         */
        long rearrange(long word);

        @Override
        Shuffle andThen(Shuffle after);

        /**
         * Returns the shuffle that reverses this mapping.
         *
         * @return the inverse shuffle
         * @throws IllegalStateException if any source bit is omitted or
         *         selected more than once, or the mapping contains a constant
         */
        Shuffle inverse();
    }

    /**
     * A mapping of result bits to bits from either of two input words or to
     * constant bits. Source bits may be selected more than once.
     *
     * @since 28
     */
    public sealed interface BiShuffle extends ShuffleMapping permits LongBitsImpl.BiShuffle {
        /**
         * Creates a builder for wiring individual output bits in any order.
         * For example, {@code BiShuffle.builder().output(1).fromFirst(3).output(0).fromSecond(7).build()}
         * copies two source bits into the low two bits of the result.
         *
         * @return an empty builder
         */
        static Builder builder() {
            return new LongBitsImpl.BiShuffleBuilder();
        }

        /**
         * A builder for a {@link BiShuffle}. Each output can be assigned once.
         * Unassigned outputs supply zero. Multiple outputs can read the same input bit.
         *
         * @since 28
         */
        sealed interface Builder permits LongBitsImpl.BiShuffleBuilder {
            /**
             * Selects an output bit. The output is assigned when its source or
             * constant is specified. Multiple selections may be held at once.
             *
             * @param outputBit the result bit index, from 0 through 63
             * @return a selection bound to this output and builder
             * @throws IllegalArgumentException if the index is out of range
             */
            Output output(int outputBit);

            /**
             * Selects outputs to receive the same input bit or constant. For example,
             * {@code builder.output(0, 3, 7).fromSecond(5)} copies bit 5 of the second input
             * word to outputs 0, 3, and 7. An empty selection assigns no outputs.
             * If any selected output has already been assigned when the source is
             * specified, the assignment fails and the builder retains its previous wiring.
             *
             * @param outputBits distinct result bit indices, each from 0 through 63
             * @return a selection bound to these outputs and this builder
             * @throws IllegalArgumentException if an index is out of range or repeated
             * @throws NullPointerException if {@code outputBits} is null
             */
            Output output(int... outputBits);

            /**
             * Returns an immutable snapshot of the current wiring. The builder
             * can be used to assign additional outputs after this call.
             *
             * @return the shuffle
             */
            BiShuffle build();

            /**
             * A selection of output bits to assign together.
             *
             * @since 28
             */
            sealed interface Output permits LongBitsImpl.BiShuffleOutput {
                /**
                 * Copies a bit from the first input word to each selected output.
                 *
                 * @param inputBit the source bit index, from 0 through 63
                 * @return the enclosing builder
                 * @throws IllegalArgumentException if the index is out of range
                 * @throws IllegalStateException if any selected output is already assigned
                 */
                Builder fromFirst(int inputBit);

                /**
                 * Copies a bit from the second input word to each selected output.
                 *
                 * @param inputBit the source bit index, from 0 through 63
                 * @return the enclosing builder
                 * @throws IllegalArgumentException if the index is out of range
                 * @throws IllegalStateException if any selected output is already assigned
                 */
                Builder fromSecond(int inputBit);

                /**
                 * Assigns the same literal bit to each selected output.
                 *
                 * @param value the literal bit, zero or one
                 * @return the enclosing builder
                 * @throws IllegalArgumentException if the value is outside the range 0 to 1
                 * @throws IllegalStateException if any selected output is already assigned
                 */
                Builder constant(int value);
            }
        }

        /**
         * Creates a two-input shuffle with one source per result bit, starting
         * with the least significant result bit. Indices 0 through 63 select
         * bits of the first word, and 64 through 127 select bits of the second
         * word starting at its least significant bit. Entries may repeat or
         * specify a literal bit using {@link #ZERO} or {@link #ONE}.
         *
         * @param sourceBits the source for each result bit
         * @return the two-input shuffle
         * @throws IllegalArgumentException if there are not exactly
         *         {@link Long#SIZE} entries or an entry is invalid
         * @throws NullPointerException if the array is null
         */
        static BiShuffle ofBits(int... sourceBits) {
            return LongBitsImpl.biShuffleOfBits(sourceBits);
        }

        /**
         * Creates a two-input shuffle with one source per result byte, starting
         * with the least significant result byte. Indices 0 through 7 select
         * bytes of the first word, and 8 through 15 select bytes of the second
         * word starting at its least significant byte. Entries may repeat.
         * {@link #ZERO} and {@link #ONE} supply a byte of zero or one bits,
         * respectively. Bits within each byte retain their order.
         *
         * @param sourceBytes the source for each result byte
         * @return the two-input shuffle
         * @throws IllegalArgumentException if there are not exactly
         *         {@link Long#BYTES} entries or an entry is invalid
         * @throws NullPointerException if the array is null
         */
        static BiShuffle ofBytes(int... sourceBytes) {
            return LongBitsImpl.biShuffleOfBytes(sourceBytes);
        }

        /**
         * Rearranges bits from the two words according to this shuffle.
         *
         * @param first the first input word
         * @param second the second input word
         * @return the rearranged bits
         */
        long rearrange(long first, long second);

        @Override
        BiShuffle andThen(Shuffle after);
    }
}
