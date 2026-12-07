/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.lossless.dsp.FastLog;

import static com.soberlemur.webp.internal.FormatConstants.CODE_LENGTH_CODES;
import static com.soberlemur.webp.internal.FormatConstants.NUM_DISTANCE_CODES;

/**
 * Builds the Huffman codes of a histogram image and writes them to the bitstream.
 */
final class HuffmanCodeWriter {

    // RFC 1951 will calm you down if you are worried about this funny sequence. This sequence is tuned from that, but
    // more weighted for lower symbol count, and more spiking histograms.
    private static final int[] K_STORAGE_ORDER = { 17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15 };

    private HuffmanCodeWriter() {
        // static algorithms only
    }

    /**
     * Creates the five Huffman codes (literal, red, blue, alpha, distance) of each histogram. The histograms are
     * modified (OptimizeHuffmanForRle).
     *
     * @return the 5 * histogram_image->size codes
     * @libwebp src/enc/vp8l_enc.c GetHuffBitLengthsAndCodes
     */
    static HuffmanTreeCode[] huffBitLengthsAndCodes(HistogramSet histogramImage) {
        final int histogramImageSize = histogramImage.size();
        final var huffmanCodes = new HuffmanTreeCode[5 * histogramImageSize];
        int maxNumSymbols = 0;
        // Iterate over all histograms and get the aggregate number of codes used.
        for (int i = 0; i < histogramImageSize; ++i) {
            final Histogram histo = histogramImage.histogram(i);
            for (int k = 0; k < 5; ++k) {
                final int numSymbols;
                if (k == 0) {
                    numSymbols = Histogram.numCodes(histo.paletteCodeBits());
                } else if (k == 4) {
                    numSymbols = NUM_DISTANCE_CODES;
                } else {
                    numSymbols = 256;
                }
                huffmanCodes[5 * i + k] = new HuffmanTreeCode(numSymbols);
                maxNumSymbols = Math.max(maxNumSymbols, numSymbols);
            }
        }
        final var bufRle = new byte[maxNumSymbols];
        final var huffTree = new HuffmanTree(3 * maxNumSymbols);
        // Create Huffman trees.
        for (int i = 0; i < histogramImageSize; ++i) {
            final Histogram histo = histogramImage.histogram(i);
            HuffmanEncoder.createHuffmanTree(histo.literal(), 0, 15, bufRle, huffTree, huffmanCodes[5 * i]);
            HuffmanEncoder.createHuffmanTree(histo.red(), 0, 15, bufRle, huffTree, huffmanCodes[5 * i + 1]);
            HuffmanEncoder.createHuffmanTree(histo.blue(), 0, 15, bufRle, huffTree, huffmanCodes[5 * i + 2]);
            HuffmanEncoder.createHuffmanTree(histo.alpha(), 0, 15, bufRle, huffTree, huffmanCodes[5 * i + 3]);
            HuffmanEncoder.createHuffmanTree(histo.distance(), 0, 15, bufRle, huffTree, huffmanCodes[5 * i + 4]);
        }
        return huffmanCodes;
    }

    /**
     * @libwebp src/enc/vp8l_enc.c StoreHuffmanTreeOfHuffmanTreeToBitMask
     */
    static void storeHuffmanTreeOfHuffmanTreeToBitMask(Vp8lBitWriter bw, int[] codeLengthBitdepth) {
        // Throw away trailing zeros:
        int codesToStore = CODE_LENGTH_CODES;
        while (codesToStore > 4 && codeLengthBitdepth[K_STORAGE_ORDER[codesToStore - 1]] == 0) {
            --codesToStore;
        }
        bw.putBits(codesToStore - 4, 4);
        for (int i = 0; i < codesToStore; ++i) {
            bw.putBits(codeLengthBitdepth[K_STORAGE_ORDER[i]], 3);
        }
    }

    /**
     * @libwebp src/enc/vp8l_enc.c ClearHuffmanTreeIfOnlyOneSymbol
     */
    static void clearHuffmanTreeIfOnlyOneSymbol(HuffmanTreeCode huffmanCode) {
        int count = 0;
        for (int k = 0; k < huffmanCode.numSymbols() && count <= 1; ++k) {
            if (huffmanCode.codeLengths()[k] != 0) {
                ++count;
            }
        }
        if (count <= 1) {
            for (int k = 0; k < huffmanCode.numSymbols(); ++k) {
                huffmanCode.codeLengths()[k] = 0;
                huffmanCode.codes()[k] = 0;
            }
        }
    }

    /**
     * @libwebp src/enc/vp8l_enc.c StoreHuffmanTreeToBitMask
     */
    static void storeHuffmanTreeToBitMask(Vp8lBitWriter bw, HuffmanTreeTokens tokens, int numTokens, HuffmanTreeCode huffmanCode) {
        for (int i = 0; i < numTokens; ++i) {
            final int ix = tokens.code(i);
            final int extraBits = tokens.extraBits(i);
            bw.putBits(huffmanCode.codes()[ix], huffmanCode.codeLengths()[ix]);
            switch (ix) {
                case 16 -> bw.putBits(extraBits, 2);
                case 17 -> bw.putBits(extraBits, 3);
                case 18 -> bw.putBits(extraBits, 7);
                default -> {
                    // no extra bits
                }
            }
        }
    }

    /**
     * 'huff_tree' and 'tokens' are pre-alloacted buffers.
     *
     * @libwebp src/enc/vp8l_enc.c StoreFullHuffmanCode
     */
    static void storeFullHuffmanCode(Vp8lBitWriter bw, HuffmanTree huffTree, HuffmanTreeTokens tokens, HuffmanTreeCode tree) {
        final var huffmanCode = new HuffmanTreeCode(CODE_LENGTH_CODES);
        final int[] codeLengthBitdepth = huffmanCode.codeLengths();
        bw.putBits(0, 1);
        final int numTokens = HuffmanEncoder.createCompressedHuffmanTree(tree, tokens);
        final var histogram = new int[CODE_LENGTH_CODES];
        final var bufRle = new byte[CODE_LENGTH_CODES];
        for (int i = 0; i < numTokens; ++i) {
            ++histogram[tokens.code(i)];
        }
        HuffmanEncoder.createHuffmanTree(histogram, 0, 7, bufRle, huffTree, huffmanCode);

        storeHuffmanTreeOfHuffmanTreeToBitMask(bw, codeLengthBitdepth);
        clearHuffmanTreeIfOnlyOneSymbol(huffmanCode);

        int trailingZeroBits = 0;
        int trimmedLength = numTokens;
        int i = numTokens;
        boolean trailing = true;
        while (trailing && i-- > 0) {
            final int ix = tokens.code(i);
            if (ix == 0 || ix == 17 || ix == 18) {
                --trimmedLength;  // discount trailing zeros
                trailingZeroBits += codeLengthBitdepth[ix];
                if (ix == 17) {
                    trailingZeroBits += 3;
                } else if (ix == 18) {
                    trailingZeroBits += 7;
                }
            } else {
                trailing = false;
            }
        }
        final boolean writeTrimmedLength = (trimmedLength > 1 && trailingZeroBits > 12);
        final int length = writeTrimmedLength ? trimmedLength : numTokens;
        bw.putBits(writeTrimmedLength ? 1 : 0, 1);
        if (writeTrimmedLength) {
            if (trimmedLength == 2) {
                bw.putBits(0, 3 + 2);  // nbitpairs=1, trimmed_length=2
            } else {
                final int nbits = FastLog.bitsLog2Floor(trimmedLength - 2);
                final int nbitpairs = nbits / 2 + 1;
                bw.putBits(nbitpairs - 1, 3);
                bw.putBits(trimmedLength - 2, nbitpairs * 2);
            }
        }
        storeHuffmanTreeToBitMask(bw, tokens, length, huffmanCode);
    }

    /**
     * 'huff_tree' and 'tokens' are pre-alloacted buffers.
     *
     * @libwebp src/enc/vp8l_enc.c StoreHuffmanCode
     */
    static void storeHuffmanCode(Vp8lBitWriter bw, HuffmanTree huffTree, HuffmanTreeTokens tokens, HuffmanTreeCode huffmanCode) {
        int count = 0;
        final var symbols = new int[2];
        final int kMaxBits = 8;
        final int kMaxSymbol = 1 << kMaxBits;

        // Check whether it's a small tree.
        for (int i = 0; i < huffmanCode.numSymbols() && count < 3; ++i) {
            if (huffmanCode.codeLengths()[i] != 0) {
                if (count < 2) {
                    symbols[count] = i;
                }
                ++count;
            }
        }

        if (count == 0) {  // emit minimal tree for empty cases
            // bits: small tree marker: 1, count-1: 0, large 8-bit code: 0, code: 0
            bw.putBits(0x01, 4);
        } else if (count <= 2 && symbols[0] < kMaxSymbol && symbols[1] < kMaxSymbol) {
            bw.putBits(1, 1);  // Small tree marker to encode 1 or 2 symbols.
            bw.putBits(count - 1, 1);
            if (symbols[0] <= 1) {
                bw.putBits(0, 1);  // Code bit for small (1 bit) symbol value.
                bw.putBits(symbols[0], 1);
            } else {
                bw.putBits(1, 1);
                bw.putBits(symbols[0], 8);
            }
            if (count == 2) {
                bw.putBits(symbols[1], 8);
            }
        } else {
            storeFullHuffmanCode(bw, huffTree, tokens, huffmanCode);
        }
    }

    /**
     * @libwebp src/enc/vp8l_enc.c WriteHuffmanCode
     */
    static void writeHuffmanCode(Vp8lBitWriter bw, HuffmanTreeCode code, int codeIndex) {
        final int depth = code.codeLengths()[codeIndex];
        final int symbol = code.codes()[codeIndex];
        bw.putBits(symbol, depth);
    }

    /**
     * @libwebp src/enc/vp8l_enc.c WriteHuffmanCodeWithExtraBits
     */
    static void writeHuffmanCodeWithExtraBits(Vp8lBitWriter bw, HuffmanTreeCode code, int codeIndex, int bits, int nBits) {
        final int depth = code.codeLengths()[codeIndex];
        final int symbol = code.codes()[codeIndex];
        bw.putBits((bits << depth) | symbol, depth + nBits);
    }
}
