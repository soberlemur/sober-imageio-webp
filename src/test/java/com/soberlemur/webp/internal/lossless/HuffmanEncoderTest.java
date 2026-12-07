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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Test;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Huffman code construction (huffman_encode_utils.c): the 15-bit length limit, canonical codes and the run-length
 * coded code lengths.
 */
class HuffmanEncoderTest {

    private static HuffmanTreeCode build(int[] histogram, int limit) {
        var code = new HuffmanTreeCode(histogram.length);
        HuffmanEncoder.createHuffmanTree(histogram.clone(), 0, limit, new byte[histogram.length], new HuffmanTree(3 * histogram.length), code);
        return code;
    }

    private static double kraftSum(int[] lengths) {
        double sum = 0;
        for (int length : lengths) {
            if (length > 0) {
                sum += Math.pow(2, -length);
            }
        }
        return sum;
    }

    @Test
    void codesAreLimitedTo15Bits() {
        // Fibonacci counts give an unbounded Huffman tree of depth n - 1.
        var histogram = new int[40];
        int a = 1;
        int b = 1;
        for (int i = 0; i < histogram.length; i++) {
            histogram[i] = a;
            int next = a + b;
            a = b;
            b = next;
        }
        var code = build(histogram, 15);
        assertThat(Arrays.stream(code.codeLengths()).boxed().toList()).allSatisfy(length -> assertThat(length).isBetween(1, 15));
        assertThat(kraftSum(code.codeLengths())).isEqualTo(1.0);
    }

    @Test
    void lowerLimitIsHonouredToo() {
        var histogram = new int[19];
        for (int i = 0; i < histogram.length; i++) {
            histogram[i] = 1 << Math.min(i, 20);
        }
        var code = build(histogram, 7);
        assertThat(Arrays.stream(code.codeLengths()).boxed().toList()).allSatisfy(length -> assertThat(length).isBetween(1, 7));
        assertThat(kraftSum(code.codeLengths())).isEqualTo(1.0);
    }

    @Test
    void codesAreCanonical() {
        var random = new SplitMix64(42);
        var histogram = new int[280];
        for (int i = 0; i < histogram.length; i++) {
            histogram[i] = random.chance(30) ? 0 : 1 + random.nextInt(5000);
        }
        var code = build(histogram, 15);
        assertThat(kraftSum(code.codeLengths())).isEqualTo(1.0);
        // Canonical: ordered by (length, symbol), each code is the previous one plus one, shifted to its length. The
        // writer stores the codes bit-reversed, as VP8L writes them LSB first.
        var symbols = new ArrayList<Integer>();
        for (int s = 0; s < histogram.length; s++) {
            if (code.codeLengths()[s] > 0) {
                symbols.add(s);
            }
        }
        symbols.sort(Comparator.<Integer>comparingInt(s -> code.codeLengths()[s]).thenComparingInt(s -> s));
        int expected = 0;
        int previousLength = code.codeLengths()[symbols.getFirst()];
        for (int s : symbols) {
            int length = code.codeLengths()[s];
            expected <<= length - previousLength;
            assertThat(HuffmanEncoder.reverseBits(length, code.codes()[s])).as("code of symbol %d", s).isEqualTo(expected);
            expected++;
            previousLength = length;
        }
    }

    @Test
    void zeroCountsGetNoCode() {
        var histogram = new int[256];
        histogram[3] = 10;
        histogram[77] = 1;
        histogram[200] = 4;
        var code = build(histogram, 15);
        for (int s = 0; s < histogram.length; s++) {
            assertThat(code.codeLengths()[s] > 0).as("symbol %d", s).isEqualTo(histogram[s] > 0);
        }
    }

    @Test
    void reverseBits() {
        assertThat(HuffmanEncoder.reverseBits(1, 1)).isEqualTo(1);
        assertThat(HuffmanEncoder.reverseBits(3, 0b001)).isEqualTo(0b100);
        assertThat(HuffmanEncoder.reverseBits(8, 0b1101_0010)).isEqualTo(0b0100_1011);
        assertThat(HuffmanEncoder.reverseBits(15, 1)).isEqualTo(1 << 14);
    }

    @Test
    void compressedCodeLengthsExpandToTheOriginal() {
        var lengths = new ArrayList<Integer>();
        addRun(lengths, 0, 2);
        addRun(lengths, 8, 7);  // repeats the initial previous value 8
        addRun(lengths, 3, 1);
        addRun(lengths, 0, 10);  // code 17
        addRun(lengths, 5, 20);  // code 16 several times
        addRun(lengths, 0, 150);  // code 18 several times
        addRun(lengths, 4, 2);
        addRun(lengths, 0, 11);
        addRun(lengths, 6, 3);
        var code = new HuffmanTreeCode(lengths.size());
        for (int i = 0; i < lengths.size(); i++) {
            code.codeLengths()[i] = lengths.get(i);
        }
        var tokens = new HuffmanTreeTokens(lengths.size());
        int numTokens = HuffmanEncoder.createCompressedHuffmanTree(code, tokens);
        assertThat(expand(tokens, numTokens)).containsExactlyElementsOf(lengths);
        assertThat(numTokens).isLessThan(lengths.size() / 4);
    }

    @Test
    void randomCodeLengthsExpandToTheOriginal() {
        var random = new SplitMix64(7);
        for (int run = 0; run < 200; run++) {
            var lengths = new ArrayList<Integer>();
            int size = 1 + random.nextInt(400);
            while (lengths.size() < size) {
                addRun(lengths, random.chance(40) ? 0 : random.nextInt(16), Math.min(size - lengths.size(), 1 + random.nextInt(40)));
            }
            var code = new HuffmanTreeCode(size);
            for (int i = 0; i < size; i++) {
                code.codeLengths()[i] = lengths.get(i);
            }
            var tokens = new HuffmanTreeTokens(size);
            assertThat(expand(tokens, HuffmanEncoder.createCompressedHuffmanTree(code, tokens))).containsExactlyElementsOf(lengths);
        }
    }

    private static void addRun(List<Integer> lengths, int value, int count) {
        for (int i = 0; i < count; i++) {
            lengths.add(value);
        }
    }

    /**
     * Expands the code length tokens as the VP8L decoder does (RFC 9649 §3.7.2.1.2).
     */
    private static List<Integer> expand(HuffmanTreeTokens tokens, int numTokens) {
        var lengths = new ArrayList<Integer>();
        int previous = 8;
        for (int i = 0; i < numTokens; i++) {
            int code = tokens.code(i);
            int extra = tokens.extraBits(i);
            switch (code) {
                case 16 -> addRun(lengths, previous, 3 + extra);
                case 17 -> addRun(lengths, 0, 3 + extra);
                case 18 -> addRun(lengths, 0, 11 + extra);
                default -> {
                    lengths.add(code);
                    if (code != 0) {
                        previous = code;
                    }
                }
            }
        }
        return lengths;
    }
}
