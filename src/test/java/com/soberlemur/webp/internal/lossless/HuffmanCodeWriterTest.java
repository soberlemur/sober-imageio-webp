/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 *Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
 *
 *1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
 *
 *2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
 *
 *3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
 *
 *THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES 
 *OF MERCHANTABILITY AND FITNESS FOR A  *PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, 
 *INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED  TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;  
 *OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING   
 *NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.testing.LsbBitReader;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Storage of Huffman codes (vp8l_enc.c): the empty, one-symbol and two-symbol special cases, the full code with its
 * code-length code, and the one-symbol clearing.
 */
class HuffmanCodeWriterTest {

    private static HuffmanTreeCode codeWithLengths(int numSymbols, int... symbolAndLength) {
        var code = new HuffmanTreeCode(numSymbols);
        for (int i = 0; i < symbolAndLength.length; i += 2) {
            code.codeLengths()[symbolAndLength[i]] = symbolAndLength[i + 1];
        }
        return code;
    }

    private static LsbBitReader store(HuffmanTreeCode code) {
        var bw = new Vp8lBitWriter();
        assertThat(bw.init(0)).isTrue();
        HuffmanCodeWriter.storeHuffmanCode(bw, new HuffmanTree(3 * 19), new HuffmanTreeTokens(code.numSymbols()), code);
        var bytes = Arrays.copyOf(bw.finish(), bw.numBytes());
        return new LsbBitReader(bytes);
    }

    @Test
    void emptyCode() {
        var bits = store(new HuffmanTreeCode(256));
        // small tree marker 1, count-1 = 0, 1-bit symbol, symbol 0
        assertThat(bits.read(4)).isEqualTo(0b0001);
    }

    @Test
    void oneSmallSymbol() {
        var bits = store(codeWithLengths(256, 1, 1));
        assertThat(bits.read(1)).as("simple code").isEqualTo(1);
        assertThat(bits.read(1)).as("num symbols - 1").isEqualTo(0);
        assertThat(bits.read(1)).as("first symbol uses 8 bits").isEqualTo(0);
        assertThat(bits.read(1)).as("symbol").isEqualTo(1);
    }

    @Test
    void oneLargeSymbol() {
        var bits = store(codeWithLengths(280, 200, 1));
        assertThat(bits.read(1)).isEqualTo(1);
        assertThat(bits.read(1)).isEqualTo(0);
        assertThat(bits.read(1)).as("first symbol uses 8 bits").isEqualTo(1);
        assertThat(bits.read(8)).isEqualTo(200);
    }

    @Test
    void twoSymbols() {
        var bits = store(codeWithLengths(256, 0, 1, 255, 1));
        assertThat(bits.read(1)).isEqualTo(1);
        assertThat(bits.read(1)).as("num symbols - 1").isEqualTo(1);
        assertThat(bits.read(1)).isEqualTo(0);
        assertThat(bits.read(1)).isEqualTo(0);
        assertThat(bits.read(8)).isEqualTo(255);
    }

    @Test
    void symbolsAbove255NeedTheFullCode() {
        var bits = store(codeWithLengths(280, 3, 1, 270, 1));
        assertThat(bits.read(1)).as("normal code").isEqualTo(0);
    }

    @Test
    void fullCodeRoundTrips() {
        var random = new SplitMix64(99);
        var histogram = new int[280];
        for (int i = 0; i < histogram.length; i++) {
            histogram[i] = random.chance(50) ? 0 : 1 + random.nextInt(1000);
        }
        var code = new HuffmanTreeCode(histogram.length);
        HuffmanEncoder.createHuffmanTree(histogram, 0, 15, new byte[histogram.length], new HuffmanTree(3 * histogram.length), code);
        var expected = code.codeLengths().clone();
        var bits = store(code);
        assertThat(readFullCodeLengths(bits, histogram.length)).containsExactly(expected);
    }

    /**
     * Reads a normal code length code as the VP8L decoder does (RFC 9649 §3.7.2.1.2).
     */
    private static int[] readFullCodeLengths(LsbBitReader bits, int alphabetSize) {
        final int[] order = { 17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15 };
        assertThat(bits.read(1)).as("normal code").isEqualTo(0);
        int numCodeLengths = 4 + bits.read(4);
        var codeLengthCodeLengths = new int[19];
        for (int i = 0; i < numCodeLengths; i++) {
            codeLengthCodeLengths[order[i]] = bits.read(3);
        }
        var decoder = new CanonicalDecoder(codeLengthCodeLengths);
        int maxSymbol = alphabetSize;
        if (bits.read(1) == 1) {
            int lengthNBits = 2 + 2 * bits.read(3);
            maxSymbol = 2 + bits.read(lengthNBits);
        }
        var lengths = new int[alphabetSize];
        int symbol = 0;
        int previous = 8;
        while (symbol < alphabetSize && maxSymbol-- > 0) {
            int code = decoder.read(bits);
            if (code < 16) {
                lengths[symbol++] = code;
                if (code != 0) {
                    previous = code;
                }
            } else {
                int extraBits = code == 16 ? 2 : code == 17 ? 3 : 7;
                int offset = code == 18 ? 11 : 3;
                int repeat = offset + bits.read(extraBits);
                int value = code == 16 ? previous : 0;
                for (int i = 0; i < repeat; i++) {
                    lengths[symbol++] = value;
                }
            }
        }
        return lengths;
    }

    /**
     * A bit-by-bit canonical Huffman decoder; a single used symbol decodes with zero bits.
     */
    private static final class CanonicalDecoder {
        private final int[] lengths;
        private final int[] codes;
        private final int used;

        CanonicalDecoder(int[] lengths) {
            this.lengths = lengths;
            this.codes = new int[lengths.length];
            var count = new int[16];
            for (int length : lengths) {
                count[length]++;
            }
            count[0] = 0;
            var next = new int[16];
            int code = 0;
            for (int length = 1; length < 16; length++) {
                code = (code + count[length - 1]) << 1;
                next[length] = code;
            }
            int usedSymbols = 0;
            for (int s = 0; s < lengths.length; s++) {
                if (lengths[s] > 0) {
                    codes[s] = next[lengths[s]]++;
                    usedSymbols++;
                }
            }
            this.used = usedSymbols;
        }

        int read(LsbBitReader bits) {
            int symbol = -1;
            if (used == 1) {
                for (int s = 0; s < lengths.length && symbol < 0; s++) {
                    symbol = lengths[s] > 0 ? s : -1;
                }
            }
            int code = 0;
            for (int length = 1; length <= 15 && symbol < 0; length++) {
                code = (code << 1) | bits.read(1);
                for (int s = 0; s < lengths.length && symbol < 0; s++) {
                    symbol = (lengths[s] == length && codes[s] == code) ? s : -1;
                }
            }
            assertThat(symbol).as("valid code").isNotNegative();
            return symbol;
        }
    }

    @Test
    void onlyOneSymbolIsCleared() {
        var one = codeWithLengths(10, 4, 1);
        one.codes()[4] = 1;
        HuffmanCodeWriter.clearHuffmanTreeIfOnlyOneSymbol(one);
        assertThat(one.codeLengths()).containsOnly(0);
        assertThat(one.codes()).containsOnly(0);

        var two = codeWithLengths(10, 4, 1, 5, 1);
        HuffmanCodeWriter.clearHuffmanTreeIfOnlyOneSymbol(two);
        assertThat(two.codeLengths()[4]).isEqualTo(1);
        assertThat(two.codeLengths()[5]).isEqualTo(1);
    }
}
