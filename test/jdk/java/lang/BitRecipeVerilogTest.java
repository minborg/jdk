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
 * @summary Verilog expressions for int and long bit recipes
 * @run junit BitRecipeVerilogTest
 */

import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BitRecipeVerilogTest {
    @Test
    void fields() {
        BitRecipe red = IntBits.Field.endingAt(16, 5);
        assertEquals("{27'b0, word[15:11]}", red.toVerilogExpression("extract"));
        assertEquals("{{27{pixel[15]}}, pixel[15:11]}", red.toVerilogExpression("extractSigned", "pixel"));
        assertEquals("{pixel[31:16], value[4:0], pixel[10:0]}", red.toVerilogExpression("replace", "pixel"));
        assertEquals("{p[31:16], r[4:0], p[10:0]}", red.toVerilogExpression("replace", "p", "r"));
        assertEquals("32'hf800", red.toVerilogExpression("mask"));

        BitRecipe bit = LongBits.Field.of(63, 1);
        assertEquals("{63'b0, word[63]}", bit.toVerilogExpression("extract"));
        assertEquals("{{63{word[63]}}, word[63]}", bit.toVerilogExpression("extractSigned"));
        assertEquals("{value[0], word[62:0]}", bit.toVerilogExpression("replace"));
        assertEquals("64'h8000000000000000", bit.toVerilogExpression("mask"));
        assertEquals("32'd63", bit.toVerilogExpression("offset"));
        assertEquals("32'd1", bit.toVerilogExpression("width"));
        assertEquals("32'd64", bit.toVerilogExpression("endExclusive"));

        var empty = IntBits.Field.of(32, 0);
        assertEquals("32'b0", empty.toVerilogExpression("extractSigned"));
        assertEquals("word", empty.toVerilogExpression("replace"));
        var full = LongBits.Field.of(0, 64);
        assertEquals("word", full.toVerilogExpression("extractSigned"));
        assertEquals("value", full.toVerilogExpression("replace"));
        assertEquals("64'hffffffffffffffff", full.toVerilogExpression("mask"));
    }

    @Test
    void indexedFields() {
        var fields = IntBits.IndexedField.of(12, 4, -4, 4);
        assertEquals("((index < 32'd4) ? {28'b0, word[12 - index * 4 +: 4]} : 32'bx)",
                fields.toVerilogExpression("extract"));
        assertEquals("((i < 32'd4) ? ((x & ~(32'hf << (12 - i * 4))) | ((value & 32'hf) << (12 - i * 4))) : 32'bx)",
                fields.toVerilogExpression("replace", "x", "i"));

        var overlapping = LongBits.IndexedField.of(31, 8, 1, 10);
        assertEquals("((i < 32'd10) ? {{56{x[31 + i + 7]}}, x[31 + i +: 8]} : 64'bx)",
                overlapping.toVerilogExpression("extractSigned", "x", "i"));
        var stationary = LongBits.IndexedField.of(32, 1, 0, Integer.MAX_VALUE);
        assertEquals("((index < 32'd2147483647) ? {63'b0, word[32]} : 64'bx)",
                stationary.toVerilogExpression("extract"));
        var single = IntBits.IndexedField.of(0, 32, Integer.MIN_VALUE, 1);
        assertEquals("((index < 32'd1) ? value : 32'bx)", single.toVerilogExpression("replace"));
        var empty = LongBits.IndexedField.of(64, 0, -1, 65);
        assertEquals("((index < 32'd65) ? 64'b0 : 64'bx)", empty.toVerilogExpression("extract"));
        assertEquals("((index < 32'd65) ? word : 64'bx)", empty.toVerilogExpression("replace"));
    }

    @Test
    void selections() {
        var bits = IntBits.Selection.ofMask(0x8000_0005);
        assertEquals("{29'b0, word[31], word[2], word[0]}", bits.toVerilogExpression("compress"));
        assertEquals("{v[2], 28'b0, v[1], 1'b0, v[0]}", bits.toVerilogExpression("expand", "v"));
        assertEquals("{value[2], word[30:3], value[1], word[1], value[0]}", bits.toVerilogExpression("replace"));
        assertEquals("{donor[31], x[30:3], donor[2], x[1], donor[0]}", bits.toVerilogExpression("blend", "x"));
        var empty = LongBits.Selection.ofMask(0);
        assertEquals("64'b0", empty.toVerilogExpression("compress"));
        assertEquals("64'b0", empty.toVerilogExpression("expand"));
        assertEquals("word", empty.toVerilogExpression("replace"));
        assertEquals("base", empty.toVerilogExpression("blend"));
        var full = LongBits.Selection.ofMask(-1L);
        assertEquals("word", full.toVerilogExpression("compress"));
        assertEquals("value", full.toVerilogExpression("expand"));
        assertEquals("value", full.toVerilogExpression("replace"));
        assertEquals("donor", full.toVerilogExpression("blend"));
        // A run must stop at the boundary between two source words.
        var top = LongBits.Selection.ofMask(Long.MIN_VALUE);
        assertEquals("{value[0], word[62:0]}", top.toVerilogExpression("replace"));
    }

    @Test
    void shuffles() {
        var shuffle = IntBits.Shuffle.concatHighToLow(IntBits.Shuffle.ones(2),
                IntBits.Shuffle.repeatToWidth(IntBits.Field.of(8, 4), 7), IntBits.Shuffle.literal(5, 3));
        assertEquals("{22'b11, word[11:8], word[11:9], 3'b101}", shuffle.toVerilogExpression("rearrange"));
        var broadcast = LongBits.Shuffle.concatHighToLow(
                LongBits.Shuffle.repeatToWidth(LongBits.Field.of(63, 1), 64));
        assertEquals("{64{word[63]}}", broadcast.toVerilogExpression("rearrange"));
        var swap = LongBits.Shuffle.concatHighToLow(LongBits.Field.of(0, 32), LongBits.Field.of(32, 32));
        assertEquals("{x[31:0], x[63:32]}", swap.inverse().toVerilogExpression("rearrange", "x"));
        assertEquals("64'b" + "1".repeat(64),
                LongBits.Shuffle.concatHighToLow(LongBits.Shuffle.ones(64)).toVerilogExpression("rearrange"));
        assertEquals("32'b0", IntBits.Shuffle.concatHighToLow().toVerilogExpression("rearrange"));
    }

    @Test
    void namesAndErrors() {
        var bit = IntBits.Field.of(0, 1);
        assertEquals("{31'b0, \\wire [0]}", bit.toVerilogExpression("extract", "wire"));
        assertEquals("{31'b0, \\pixel-red [0]}", bit.toVerilogExpression("extract", "pixel-red"));
        assertEquals("{31'b0, PIXEL$1[0]}", bit.toVerilogExpression("extract", "PIXEL$1"));
        assertThrows(NullPointerException.class, () -> bit.toVerilogExpression(null));
        assertThrows(NullPointerException.class, () -> bit.toVerilogExpression("extract", (String[]) null));
        assertThrows(NullPointerException.class, () -> bit.toVerilogExpression("replace", "x", null));
        for (String invalid : new String[] {"", " x", "a\nb", "ü"}) {
            assertThrows(IllegalArgumentException.class, () -> bit.toVerilogExpression("extract", invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> bit.toVerilogExpression("width", "unused"));
        assertThrows(IllegalArgumentException.class, () -> bit.toVerilogExpression("extract", "x", "extra"));
        assertThrows(IllegalArgumentException.class, () -> bit.toVerilogExpression("compress"));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Selection.ofMask(1).toVerilogExpression("extract"));
        assertThrows(IllegalArgumentException.class, () -> IntBits.IndexedField.of(0, 1, 1, 32)
                .toVerilogExpression("asSelection"));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.concatHighToLow()
                .toVerilogExpression("inverse"));
    }

    @Test
    void parseSignalAndRanges() {
        int word = 0x8123_4567;
        assertEquals(word, IntBits.Shuffle.fromVerilogExpression(" ( PIXEL$1 ) ").rearrange(word));
        assertEquals(Integer.rotateLeft(word, 1), IntBits.Shuffle.fromVerilogExpression(
                "{p[30:0], \\p [31]}").rearrange(word));
        assertEquals(-1L, LongBits.Shuffle.fromVerilogExpression("{64{\\wire [63]}}").rearrange(Long.MIN_VALUE));
        assertEquals(0L, LongBits.Shuffle.fromVerilogExpression("{64{\\a,b{} [0]}}").rearrange(Long.MIN_VALUE));
        var field = LongBits.Field.endingAt(64, 7);
        var signed = LongBits.Shuffle.fromVerilogExpression(field.toVerilogExpression("extractSigned", "pixel-red"));
        for (int i = 0; i < 128; i++) {
            long input = (long) i << 57;
            assertEquals(field.extractSigned(input), signed.rearrange(input));
        }
    }

    @Test
    void editorHexShuffleRoundTrips() {
        // Expressions copied from the bit wiring editor with Hexadecimal selected.
        var ints = IntBits.Shuffle.builder()
                .output(5).constant(1).output(4).from(27).output(3).from(26)
                .output(2).from(15).output(1).from(15).output(0).from(15).build();
        var parsedInts = IntBits.Shuffle.fromVerilogExpression("{27'b1, word['h1B:'h1A], {3{word['hF]}}}");
        assertEquals(ints.toVerilogExpression("rearrange"), parsedInts.toVerilogExpression("rearrange"));

        var longs = LongBits.Shuffle.reverseBytes();
        var parsedLongs = LongBits.Shuffle.fromVerilogExpression(
                "{word['h7:'h0], word['hF:'h8], word['h17:'h10], word['h1F:'h18], "
                + "word['h27:'h20], word['h2F:'h28], word['h37:'h30], word['h3F:'h38]}");
        assertEquals(longs.toVerilogExpression("rearrange"), parsedLongs.toVerilogExpression("rearrange"));
        assertEquals(0x27, parsedInts.rearrange(1 << 15));
        assertEquals(0x80L, parsedLongs.rearrange(Long.MIN_VALUE));
    }

    @Test
    void editorHexBiShuffleRoundTrips() {
        var ints = IntBits.BiShuffle.ofBytes(0, 5, 2, 7);
        var parsedInts = IntBits.Shuffle.fromVerilogExpression(
                "{second['h1F:'h18], first['h17:'h10], second['hF:'h8], first['h7:'h0]}", "first", "second");
        assertEquals(ints.toVerilogExpression("rearrange"), parsedInts.toVerilogExpression("rearrange"));

        var longs = LongBits.BiShuffle.builder().output(4).fromFirst(6).output(2).fromSecond(1)
                .output(1).fromSecond(0).output(0).fromFirst(63).build();
        var parsedLongs = LongBits.Shuffle.fromVerilogExpression(
                "{59'b0, first['h6], 1'b0, second['h1:'h0], first['h3F]}", "first", "second");
        assertEquals(longs.toVerilogExpression("rearrange"), parsedLongs.toVerilogExpression("rearrange"));
        assertEquals(0xAB23_EF67, parsedInts.rearrange(0x0123_4567, 0xABCD_EF89));
        assertEquals(5L, parsedLongs.rearrange(Long.MIN_VALUE, 2L));
    }

    @Test
    void hexadecimalIndexBoundsAndSyntax() {
        // Either range endpoint can be hexadecimal. Letter case and separators are immaterial.
        assertEquals("word", IntBits.Shuffle.fromVerilogExpression("word['H1_f:0]").toVerilogExpression("rearrange"));
        assertEquals("word", LongBits.Shuffle.fromVerilogExpression("word[63:'h0]").toVerilogExpression("rearrange"));
        for (String index : new String[] {"'h", "'h_F", "'hG", "'h1z", "'hx", "'h-1", "0x1", "'b1",
                "'h20", "'h1_0000_0000_0000_0000"}) {
            String expression = "{31'b0, word[" + index + "]}";
            assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.fromVerilogExpression(expression),
                    expression);
        }
        for (String range : new String[] {"'h40:'h1", "'h3F:'h40"}) {
            assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.fromVerilogExpression(
                    "word[" + range + "]"), range);
        }
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.fromVerilogExpression("word['h0:'h1F]"));
    }

    @Test
    void parseLiteralsAndReplication() {
        assertEquals(0x12_12_12_12, IntBits.Shuffle.fromVerilogExpression(
                "{ 4 { 4'o1, 4'd2 } }").rearrange(-1));
        assertEquals(0xabab_abab, IntBits.Shuffle.fromVerilogExpression(
                "{2{{2{4'H A, 4'b1011}}}}").rearrange(0));
        assertEquals(-1L, LongBits.Shuffle.fromVerilogExpression("64'hffff_ffff_ffff_ffff").rearrange(0));
        assertEquals(Long.MIN_VALUE, LongBits.Shuffle.fromVerilogExpression(
                "64'd9223372036854775808").rearrange(0));
        assertEquals(1L, LongBits.Shuffle.fromVerilogExpression("64'h1_0000_0000_0000_0001").rearrange(-1));
        assertEquals(1, IntBits.Shuffle.fromVerilogExpression("{31'b0, 1'b101}").rearrange(-1));
        assertEquals(42, IntBits.Shuffle.fromVerilogExpression("{".repeat(4096) + "x" + "}".repeat(4096))
                .rearrange(42));
    }

    @Test
    void rejectInvalidExpressions() {
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.fromVerilogExpression(null));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.fromVerilogExpression(null));
        for (String expression : new String[] {"", " ", "{}", "{word,}", "{,word}", "{word", "word}",
                "(word,word)", "word word", "32", "32'h", "32'h_ff", "32'b2", "32'o8", "32'dA",
                "32'bx", "32'hz", "32'b?", "32'shffff", "0'b0", "31'b0", "33'b0", "32'b0!",
                "wire", "\\", "\\wire", "p[32]", "p[2:3]", "p[-1]", "p[i]", "p[0 +: 32]",
                "{p[31:1], q[0]}", "p | q", "{0{p}}", "{1{p},p}", "{2{p}}", "{33{1'b0}}",
                "{999999999999999999999{1'b0}}", "{32{}}", "p[0]", "p\u0000"}) {
            assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.fromVerilogExpression(expression),
                    expression);
        }
        for (String expression : new String[] {"32'b0", "x[64:1]", "{65{1'b1}}", "{x[63:1], y[0]}"}) {
            assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.fromVerilogExpression(expression),
                    expression);
        }
    }

    @Test
    void roundTripBitMappings() {
        var random = new Random(565);
        for (int trial = 0; trial < 64; trial++) {
            int[] intMapping = random.ints(Integer.SIZE, IntBits.Shuffle.ONE, Integer.SIZE).toArray();
            var ints = IntBits.Shuffle.ofBits(intMapping);
            String intExpression = ints.toVerilogExpression("rearrange", "pixel-red");
            var parsedInts = IntBits.Shuffle.fromVerilogExpression(intExpression);
            assertEquals(ints.rearrange(0), parsedInts.rearrange(0), intExpression);
            for (int bit = 0; bit < Integer.SIZE; bit++) {
                int input = 1 << bit;
                assertEquals(ints.rearrange(input), parsedInts.rearrange(input), intExpression);
            }

            int[] longMapping = random.ints(Long.SIZE, LongBits.Shuffle.ONE, Long.SIZE).toArray();
            var longs = LongBits.Shuffle.ofBits(longMapping);
            String longExpression = longs.toVerilogExpression("rearrange", "pixel");
            var parsedLongs = LongBits.Shuffle.fromVerilogExpression(longExpression);
            assertEquals(longs.rearrange(0L), parsedLongs.rearrange(0L), longExpression);
            for (int bit = 0; bit < Long.SIZE; bit++) {
                long longInput = 1L << bit;
                assertEquals(longs.rearrange(longInput), parsedLongs.rearrange(longInput), longExpression);
            }
        }
    }

    @Test
    void biShuffleBindings() {
        IntBits.BiShuffle alpha = IntBits.Shuffle.fromVerilogExpression(
                "{alpha[7:0], rgb[23:0]}", "rgb", "alpha");
        assertEquals(0xab12_3456, alpha.rearrange(0xff12_3456, 0x1234_56ab));
        assertEquals("{second[7:0], first[23:0]}", alpha.toVerilogExpression("rearrange"));
        assertEquals("{second[7:0], rgb[23:0]}", alpha.toVerilogExpression("rearrange", "rgb"));
        assertEquals(Integer.MIN_VALUE, IntBits.Shuffle.fromVerilogExpression("a", "a", "b")
                .rearrange(Integer.MIN_VALUE, -1));
        assertEquals(-1L, LongBits.Shuffle.fromVerilogExpression("b", "a", "b").rearrange(0L, -1L));
        assertEquals(42L, LongBits.Shuffle.fromVerilogExpression("64'd42", "a", "b").rearrange(-1L, -1L));

        LongBits.BiShuffle repeated = LongBits.Shuffle.fromVerilogExpression(
                "{2{\\wire [63], \\pixel-red [0], 30'd2}}", "pixel-red", "wire");
        assertEquals(0xc000_0002_c000_0002L, repeated.rearrange(1L, Long.MIN_VALUE));
        assertEquals(0x4000_0002_4000_0002L, repeated.rearrange(1L, 0L));
        assertEquals(0x8000_0002_8000_0002L, repeated.rearrange(0L, Long.MIN_VALUE));
        String expression = repeated.toVerilogExpression("rearrange", "pixel-red", "wire");
        var parsed = LongBits.Shuffle.fromVerilogExpression(expression, "pixel-red", "wire");
        assertEquals(repeated.rearrange(1L, -1L), parsed.rearrange(1L, -1L));
    }

    @Test
    void parseTwoWordSelectionOperations() {
        // Existing binary operations provide independent oracles for the source-bit routing.
        var random = new Random(42);
        for (long mask : new long[] {0, -1L, Long.MIN_VALUE, 0x8000_0001L, 0x1234_5678_abcd_ef98L}) {
            var ints = IntBits.Selection.ofMask((int) mask);
            var longs = LongBits.Selection.ofMask(mask);
            var blend = IntBits.Shuffle.fromVerilogExpression(ints.toVerilogExpression("blend"), "base", "donor");
            var replace = LongBits.Shuffle.fromVerilogExpression(longs.toVerilogExpression("replace"), "word", "value");
            for (int i = 0; i < 50; i++) {
                long a = random.nextLong();
                long b = random.nextLong();
                assertEquals(ints.blend((int) a, (int) b), blend.rearrange((int) a, (int) b));
                assertEquals(longs.replace(a, b), replace.rearrange(a, b));
            }
        }
    }

    @Test
    void rejectInvalidBiShuffles() {
        for (String name : new String[] {"", "two names", "x\n", "π"}) {
            // Validate the bindings even when the expression uses neither word.
            assertThrows(IllegalArgumentException.class,
                    () -> IntBits.Shuffle.fromVerilogExpression("32'b0", name, "b"));
            assertThrows(IllegalArgumentException.class,
                    () -> LongBits.Shuffle.fromVerilogExpression("64'b0", "a", name));
        }
        assertThrows(IllegalArgumentException.class, () -> IntBits.Shuffle.fromVerilogExpression("a", "a", "a"));
        assertThrows(IllegalArgumentException.class,
                () -> LongBits.Shuffle.fromVerilogExpression("{a[63:2], b[1], c[0]}", "a", "b"));
        assertThrows(IllegalArgumentException.class,
                () -> IntBits.Shuffle.fromVerilogExpression("{a[31:1], b[32]}", "a", "b"));
        assertThrows(IllegalArgumentException.class, () -> LongBits.Shuffle.fromVerilogExpression("32'b0", "a", "b"));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.fromVerilogExpression(null, "a", "b"));
        assertThrows(NullPointerException.class, () -> LongBits.Shuffle.fromVerilogExpression("b", null, "b"));
        assertThrows(NullPointerException.class, () -> IntBits.Shuffle.fromVerilogExpression("a", "a", null));
    }

    @Test
    void parseIndexedPartSelects() {
        int word = 0x89ab_cdef;
        var nibbles = IntBits.IndexedField.fromVerilogExpression("word[28 - i * 4 +: 4]", 8);
        for (int i = 0; i < 8; i++) {
            int shift = 28 - 4 * i;
            int value = (word >>> shift) & 15;
            assertEquals(value, nibbles.extract(word, i));
            assertEquals(value - 16, nibbles.extractSigned(word, i));
            assertEquals((word & ~(15 << shift)) | (5 << shift), nibbles.replace(word, i, 0x15));
        }
        var bytes = LongBits.IndexedField.fromVerilogExpression("\\word-bits [(\\byte-index  + 1) * 8 - 1 -: 8]", 8);
        long data = 0x8f7e_6d5c_4b3a_2918L;
        var expected = LongBits.IndexedField.of(0, 8, 8, 8);
        for (int i = 0; i < 8; i++) {
            assertEquals(expected.extract(data, i), bytes.extract(data, i));
            assertEquals(expected.extractSigned(data, i), bytes.extractSigned(data, i));
            assertEquals(expected.replace(data, i, -3), bytes.replace(data, i, -3));
        }

        var overlap = IntBits.IndexedField.fromVerilogExpression("word[7 + 2 * i -: 8]", 3);
        assertEquals(0xfff, overlap.asSelection().expand(-1));
        assertEquals((word >>> 4) & 255, overlap.extract(word, 2));
        // The declared count bounds the index even when more fields would fit.
        assertThrows(IndexOutOfBoundsException.class, () -> overlap.extract(word, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> overlap.extractSigned(word, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> overlap.replace(word, 3, 0));
    }

    @Test
    void indexedPartSelectBoundaries() {
        var full = LongBits.IndexedField.fromVerilogExpression("w[63 -: 64]", Integer.MAX_VALUE);
        assertEquals(Long.MIN_VALUE, full.extractSigned(Long.MIN_VALUE, Integer.MAX_VALUE - 1));
        assertEquals(42L, full.replace(-1L, 0, 42L));
        assertThrows(IndexOutOfBoundsException.class, () -> full.extract(0L, Integer.MAX_VALUE));
        var top = IntBits.IndexedField.fromVerilogExpression("w[31 + 0 * i +: 1]", Integer.MAX_VALUE);
        assertEquals(-1, top.extractSigned(Integer.MIN_VALUE, Integer.MAX_VALUE - 1));
        var backwards = LongBits.IndexedField.fromVerilogExpression("w[63 - i -: 1]", 64);
        assertEquals(1L, backwards.extract(1L, 63));
        assertEquals(0L, backwards.extract(1L, 0));
        var extreme = IntBits.IndexedField.fromVerilogExpression("w[i * -2_147_483_648 +: 32]", 1);
        assertEquals(-42, extreme.extract(-42, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> extreme.extract(0, 1));
        var nested = IntBits.IndexedField.fromVerilogExpression("w[" + "(".repeat(4096) + "i"
                + ")".repeat(4096) + " +: 1]", 32);
        assertEquals(1, nested.extract(Integer.MIN_VALUE, 31));
    }

    @Test
    void rejectInvalidPartSelects() {
        for (String expression : new String[] {"", "w", "w[7:0]", "w[]", "w[i +: 0]", "w[i -: -1]",
                "w[i +: i]", "w[w +: 2]", "w[i+j +: 1]", "w[i*i +: 1]", "w[i/2 +: 1]",
                "w[i + : 1]", "w[(i +: 1]", "w[i) +: 1]", "w[(i+) +: 1]", "w[i +: 1] trailing",
                "wire[i +: 1]", "w[i +: 65]", "w[0 -: 2]", "w[64 +: 1]", "w[2-i*3 +: 1]",
                "w[2147483648*i +: 1]", "w[9223372036854775807 * 2 +: 1]", "w[99999999999999999999 +: 1]"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> IntBits.IndexedField.fromVerilogExpression(expression, 2), expression);
            assertThrows(IllegalArgumentException.class,
                    () -> LongBits.IndexedField.fromVerilogExpression(expression, 2), expression);
        }
        assertThrows(IllegalArgumentException.class, () -> IntBits.IndexedField.fromVerilogExpression("w[i +: 1]", 0));
        assertThrows(IllegalArgumentException.class, () -> LongBits.IndexedField.fromVerilogExpression("w[0 +: 1]", -1));
        assertThrows(IllegalArgumentException.class, () -> IntBits.IndexedField.fromVerilogExpression("w[i*4 +: 4]", 9));
        assertThrows(IllegalArgumentException.class, () -> LongBits.IndexedField.fromVerilogExpression("w[i +: 1]", Integer.MAX_VALUE));
        assertThrows(NullPointerException.class, () -> IntBits.IndexedField.fromVerilogExpression(null, 1));
        assertThrows(NullPointerException.class, () -> LongBits.IndexedField.fromVerilogExpression(null, 1));
    }
}
