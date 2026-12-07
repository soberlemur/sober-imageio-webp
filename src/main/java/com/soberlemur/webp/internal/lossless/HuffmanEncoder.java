/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/huffman_encode_utils.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.MAX_ALLOWED_CODE_LENGTH;

/**
 * Huffman code construction: optimal length-limited codes, canonical code assignment and the run-length coding of the
 * code lengths. Populations are uint32 counts held in {@code int[]}.
 */
public final class HuffmanEncoder {

    // Pre-reversed 4-bit values.
    private static final int[] K_REVERSED_BITS = { 0x0, 0x8, 0x4, 0xc, 0x2, 0xa, 0x6, 0xe, 0x1, 0x9, 0x5, 0xd, 0x3, 0xb, 0x7, 0xf };

    private HuffmanEncoder() {
        // static kernels only
    }

    // -----------------------------------------------------------------------------
    // Util function to optimize the symbol map for RLE coding

    /**
     * Heuristics for selecting the stride ranges to collapse.
     *
     * @libwebp src/utils/huffman_encode_utils.c ValuesShouldBeCollapsedToStrideAverage
     */
    static boolean valuesShouldBeCollapsedToStrideAverage(int a, int b) {
        return Math.abs(a - b) < 4;
    }

    /**
     * Change the population counts in a way that the consequent Huffman tree compression, especially its RLE-part, give
     * smaller output. Sums of counts cannot exceed the number of pixels, so they fit in an {@code int}.
     *
     * @libwebp src/utils/huffman_encode_utils.c OptimizeHuffmanForRle
     */
    static void optimizeHuffmanForRle(int totalLength, byte[] goodForRle, int[] counts, int offset) {
        // 1) Let's make the Huffman code more compatible with rle encoding.
        int length = totalLength;
        while (length > 0 && counts[offset + length - 1] == 0) {
            --length;
        }
        // Now counts[0..length - 1] does not have trailing zeros; all zeros when length is 0.
        if (length > 0) {
            markGoodForRle(length, goodForRle, counts, offset);
            collapseStrides(length, goodForRle, counts, offset);
        }
    }

    /**
     * 2) Let's mark all population counts that already can be encoded with an rle code.
     *
     * @libwebp src/utils/huffman_encode_utils.c part of OptimizeHuffmanForRle
     */
    private static void markGoodForRle(int length, byte[] goodForRle, int[] counts, int offset) {
        // Let's not spoil any of the existing good rle codes.
        // Mark any seq of 0's that is longer as 5 as a good_for_rle.
        // Mark any seq of non-0's that is longer as 7 as a good_for_rle.
        int symbol = counts[offset];
        int stride = 0;
        for (int i = 0; i < length + 1; ++i) {
            if (i == length || counts[offset + i] != symbol) {
                if ((symbol == 0 && stride >= 5) || (symbol != 0 && stride >= 7)) {
                    for (int k = 0; k < stride; ++k) {
                        goodForRle[i - k - 1] = 1;
                    }
                }
                stride = 1;
                if (i != length) {
                    symbol = counts[offset + i];
                }
            } else {
                ++stride;
            }
        }
    }

    /**
     * 3) Let's replace those population counts that lead to more rle codes.
     *
     * @libwebp src/utils/huffman_encode_utils.c part of OptimizeHuffmanForRle
     */
    private static void collapseStrides(int length, byte[] goodForRle, int[] counts, int offset) {
        int stride = 0;
        int limit = counts[offset];
        int sum = 0;
        for (int i = 0; i < length + 1; ++i) {
            if (i == length || goodForRle[i] != 0 || (i != 0 && goodForRle[i - 1] != 0)
                    || !valuesShouldBeCollapsedToStrideAverage(counts[offset + i], limit)) {
                if (stride >= 4 || (stride >= 3 && sum == 0)) {
                    // The stride must end, collapse what we have, if we have enough (4).
                    int count = (sum + stride / 2) / stride;
                    if (count < 1) {
                        count = 1;
                    }
                    if (sum == 0) {
                        // Don't make an all zeros stride to be upgraded to ones.
                        count = 0;
                    }
                    for (int k = 0; k < stride; ++k) {
                        // We don't want to change value at counts[i], that is already belonging to the next stride.
                        // Thus - 1.
                        counts[offset + i - k - 1] = count;
                    }
                }
                stride = 0;
                sum = 0;
                if (i < length - 3) {
                    // All interesting strides have a count of at least 4, at least when non-zeros.
                    limit = (counts[offset + i] + counts[offset + i + 1] + counts[offset + i + 2] + counts[offset + i + 3] + 2) / 4;
                } else if (i < length) {
                    limit = counts[offset + i];
                } else {
                    limit = 0;
                }
            }
            ++stride;
            if (i != length) {
                sum += counts[offset + i];
                if (stride >= 4) {
                    limit = (sum + stride / 2) / stride;
                }
            }
        }
    }

    /**
     * @param node absolute index of the node in {@code tree}
     * @param pool absolute index where the pool of inner nodes starts
     * @libwebp src/utils/huffman_encode_utils.c SetBitDepths
     */
    private static void setBitDepths(HuffmanTree tree, int node, int pool, int[] bitDepths, int level) {
        if (tree.poolIndexLeft[node] >= 0) {
            setBitDepths(tree, pool + tree.poolIndexLeft[node], pool, bitDepths, level + 1);
            setBitDepths(tree, pool + tree.poolIndexRight[node], pool, bitDepths, level + 1);
        } else {
            bitDepths[tree.value[node]] = level;
        }
    }

    /**
     * Sorts {@code tree[0..size)} as qsort with CompareHuffmanTrees: by 'total count' (more comes first), then by 'value'
     * (smaller comes first). The order is total, so any correct sort gives libwebp's order. All nodes being sorted are
     * leaves, so only count and value move.
     *
     * @libwebp src/utils/huffman_encode_utils.c CompareHuffmanTrees
     */
    private static void sortLeaves(HuffmanTree tree, int size) {
        final long[] keys = new long[size];
        for (int i = 0; i < size; ++i) {
            keys[i] = ((0xffffffffL - Integer.toUnsignedLong(tree.totalCount[i])) << 32) | tree.value[i];
        }
        Arrays.sort(keys);
        for (int i = 0; i < size; ++i) {
            tree.totalCount[i] = (int) (0xffffffffL - (keys[i] >>> 32));
            tree.value[i] = (int) keys[i];
        }
    }

    /**
     * Create an optimal Huffman tree.
     * <p>
     * (histogram, histogramSize): population counts. treeDepthLimit: maximum bit depth (inclusive) of the codes.
     * bitDepths[]: how many bits are used for the symbol.
     * <p>
     * The catch here is that the tree cannot be arbitrarily deep. count_limit is the value that is to be faked as the
     * minimum value and this minimum value is raised until the tree matches the maximum length requirement.
     *
     * @libwebp src/utils/huffman_encode_utils.c GenerateOptimalTree
     */
    static void generateOptimalTree(int[] histogram, int offset, int histogramSize, HuffmanTree tree, int treeDepthLimit,
            int[] bitDepths) {
        int treeSizeOrig = 0;
        for (int i = 0; i < histogramSize; ++i) {
            if (histogram[offset + i] != 0) {
                ++treeSizeOrig;
            }
        }
        if (treeSizeOrig > 0) {  // otherwise pretty optimal already!
            final int treePool = treeSizeOrig;
            // For block sizes with less than 64k symbols we never need to do a second iteration of this loop.
            boolean fits = false;
            for (int countMin = 1; !fits; countMin *= 2) {
                buildTree(histogram, offset, histogramSize, tree, treeSizeOrig, treePool, countMin, bitDepths);
                // Test if this Huffman tree satisfies our 'tree_depth_limit' criteria.
                int maxDepth = bitDepths[0];
                for (int j = 1; j < histogramSize; ++j) {
                    if (maxDepth < bitDepths[j]) {
                        maxDepth = bitDepths[j];
                    }
                }
                fits = maxDepth <= treeDepthLimit;
            }
        }
    }

    /**
     * One iteration of GenerateOptimalTree: we need to pack the Huffman tree in tree_depth_limit bits, so we try by faking
     * histogram entries to be at least 'count_min'.
     *
     * @libwebp src/utils/huffman_encode_utils.c part of GenerateOptimalTree
     */
    private static void buildTree(int[] histogram, int offset, int histogramSize, HuffmanTree tree, int treeSizeOrig, int treePool,
            int countMin, int[] bitDepths) {
        int treeSize = treeSizeOrig;
        int idx = 0;
        for (int j = 0; j < histogramSize; ++j) {
            final int h = histogram[offset + j];
            if (h != 0) {
                tree.totalCount[idx] = Integer.compareUnsigned(h, countMin) < 0 ? countMin : h;
                tree.value[idx] = j;
                tree.poolIndexLeft[idx] = -1;
                tree.poolIndexRight[idx] = -1;
                ++idx;
            }
        }
        // Build the Huffman tree.
        sortLeaves(tree, treeSize);
        if (treeSize > 1) {  // Normal case.
            int treePoolSize = 0;
            while (treeSize > 1) {  // Finish when we have only one root.
                tree.copy(treeSize - 1, treePool + treePoolSize++);
                tree.copy(treeSize - 2, treePool + treePoolSize++);
                final int count = tree.totalCount[treePool + treePoolSize - 1] + tree.totalCount[treePool + treePoolSize - 2];
                treeSize -= 2;
                // Search for the insertion point.
                int k = 0;
                while (k < treeSize && Integer.compareUnsigned(tree.totalCount[k], count) > 0) {
                    ++k;
                }
                tree.move(k, k + 1, treeSize - k);
                tree.totalCount[k] = count;
                tree.value[k] = -1;
                tree.poolIndexLeft[k] = treePoolSize - 1;
                tree.poolIndexRight[k] = treePoolSize - 2;
                treeSize = treeSize + 1;
            }
            setBitDepths(tree, 0, treePool, bitDepths, 0);
        } else if (treeSize == 1) {  // Trivial case: only one element.
            bitDepths[tree.value[0]] = 1;
        }
    }

    // -----------------------------------------------------------------------------
    // Coding of the Huffman tree values

    /**
     * @return the position after the added tokens
     * @libwebp src/utils/huffman_encode_utils.c CodeRepeatedValues
     */
    private static int codeRepeatedValues(int repetitions, HuffmanTreeTokens tokens, int pos, int value, int prevValue) {
        int remaining = repetitions;
        int p = pos;
        if (value != prevValue) {
            tokens.set(p++, value, 0);
            --remaining;
        }
        while (remaining >= 1) {
            if (remaining < 3) {
                for (int i = 0; i < remaining; ++i) {
                    tokens.set(p++, value, 0);
                }
                remaining = 0;
            } else if (remaining < 7) {
                tokens.set(p++, 16, remaining - 3);
                remaining = 0;
            } else {
                tokens.set(p++, 16, 3);
                remaining -= 6;
            }
        }
        return p;
    }

    /**
     * @return the position after the added tokens
     * @libwebp src/utils/huffman_encode_utils.c CodeRepeatedZeros
     */
    private static int codeRepeatedZeros(int repetitions, HuffmanTreeTokens tokens, int pos) {
        int remaining = repetitions;
        int p = pos;
        while (remaining >= 1) {
            if (remaining < 3) {
                for (int i = 0; i < remaining; ++i) {
                    tokens.set(p++, 0, 0);  // 0-value
                }
                remaining = 0;
            } else if (remaining < 11) {
                tokens.set(p++, 17, remaining - 3);
                remaining = 0;
            } else {
                final int run = Math.min(remaining, 138);  // 138 repeated 0s at most
                tokens.set(p++, 18, run - 11);
                remaining -= run;
            }
        }
        return p;
    }

    /**
     * Turn the Huffman tree into a token sequence.
     *
     * @return the number of tokens used
     * @libwebp src/utils/huffman_encode_utils.c VP8LCreateCompressedHuffmanTree
     */
    public static int createCompressedHuffmanTree(HuffmanTreeCode tree, HuffmanTreeTokens tokens) {
        final int depthSize = tree.numSymbols();
        final int[] codeLengths = tree.codeLengths();
        int current = 0;
        int prevValue = 8;  // 8 is the initial value for rle.
        int i = 0;
        while (i < depthSize) {
            final int value = codeLengths[i];
            int k = i + 1;
            while (k < depthSize && codeLengths[k] == value) {
                ++k;
            }
            final int runs = k - i;
            if (value == 0) {
                current = codeRepeatedZeros(runs, tokens, current);
            } else {
                current = codeRepeatedValues(runs, tokens, current, value, prevValue);
                prevValue = value;
            }
            i += runs;
        }
        return current;
    }

    /**
     * @libwebp src/utils/huffman_encode_utils.c ReverseBits
     */
    static int reverseBits(int numBits, int bits) {
        int retval = 0;
        int remaining = bits;
        int i = 0;
        while (i < numBits) {
            i += 4;
            retval |= K_REVERSED_BITS[remaining & 0xf] << (MAX_ALLOWED_CODE_LENGTH + 1 - i);
            remaining >>>= 4;
        }
        return retval >>> (MAX_ALLOWED_CODE_LENGTH + 1 - numBits);
    }

    /**
     * Get the actual bit values for a tree of bit depths.
     *
     * @libwebp src/utils/huffman_encode_utils.c ConvertBitDepthsToSymbols
     */
    static void convertBitDepthsToSymbols(HuffmanTreeCode tree) {
        // 0 bit-depth means that the symbol does not exist.
        final int[] nextCode = new int[MAX_ALLOWED_CODE_LENGTH + 1];
        final int[] depthCount = new int[MAX_ALLOWED_CODE_LENGTH + 1];
        final int len = tree.numSymbols();
        final int[] codeLengths = tree.codeLengths();
        for (int i = 0; i < len; ++i) {
            ++depthCount[codeLengths[i]];
        }
        depthCount[0] = 0;  // ignore unused symbol
        nextCode[0] = 0;
        int code = 0;
        for (int i = 1; i <= MAX_ALLOWED_CODE_LENGTH; ++i) {
            code = (code + depthCount[i - 1]) << 1;
            nextCode[i] = code;
        }
        for (int i = 0; i < len; ++i) {
            final int codeLength = codeLengths[i];
            tree.codes()[i] = reverseBits(codeLength, nextCode[codeLength]++) & 0xffff;
        }
    }

    /**
     * Create an optimized tree, and tokenize it. 'bufRle' and 'huffTree' are pre-allocated and 'huffCode' receives the
     * constructed huffman code tree. The histogram is modified (OptimizeHuffmanForRle).
     *
     * @libwebp src/utils/huffman_encode_utils.c VP8LCreateHuffmanTree
     */
    public static void createHuffmanTree(int[] histogram, int offset, int treeDepthLimit, byte[] bufRle, HuffmanTree huffTree,
            HuffmanTreeCode huffCode) {
        final int numSymbols = huffCode.numSymbols();
        Arrays.fill(bufRle, 0, numSymbols, (byte) 0);
        optimizeHuffmanForRle(numSymbols, bufRle, histogram, offset);
        generateOptimalTree(histogram, offset, numSymbols, huffTree, treeDepthLimit, huffCode.codeLengths());
        // Create the actual bit codes for the bit lengths.
        convertBitDepthsToSymbols(huffCode);
    }
}
