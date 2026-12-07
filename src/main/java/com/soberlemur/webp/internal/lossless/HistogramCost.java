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
 * Ported from libwebp src/enc/histogram_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are
 * in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.internal.lossless.dsp.BitEntropy;
import com.soberlemur.webp.internal.lossless.dsp.Entropy;
import com.soberlemur.webp.internal.lossless.dsp.Streaks;

import static com.soberlemur.webp.internal.FormatConstants.CODE_LENGTH_CODES;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.divRound;

/**
 * Entropy-related functions of the histograms. Costs are uint64 values below 2^63 held in {@code long}.
 */
final class HistogramCost {

    static final long WEBP_INT64_MAX = Long.MAX_VALUE;

    private HistogramCost() {
        // static kernels only
    }

    /**
     * @libwebp src/enc/histogram_enc.c BitsEntropyRefine
     */
    static long bitsEntropyRefine(BitEntropy entropy) {
        long result;
        if (entropy.nonzeros() <= 1) {
            result = 0;
        } else if (entropy.nonzeros() == 2) {
            // Two symbols, they will be 0 and 1 in a Huffman code. Let's mix in a bit of entropy to favor good clustering
            // when distributions of these are combined.
            result = divRound(99 * (Integer.toUnsignedLong(entropy.sum()) << LOG_2_PRECISION_BITS) + entropy.entropy(), 100);
        } else {
            result = refineWithMinLimit(entropy, mix(entropy.nonzeros()));
        }
        return result;
    }

    /**
     * No matter what the entropy says, we cannot be better than min_limit with Huffman coding. I am mixing a bit of
     * entropy into the min_limit since it produces much better (~0.5 %) compression results perhaps because of better
     * entropy clustering.
     */
    private static long mix(int nonzeros) {
        long mix = 627;
        if (nonzeros == 3) {
            mix = 950;
        } else if (nonzeros == 4) {
            mix = 700;
        }
        return mix;
    }

    /**
     * @libwebp src/enc/histogram_enc.c part of BitsEntropyRefine
     */
    private static long refineWithMinLimit(BitEntropy entropy, long mix) {
        long minLimit = Integer.toUnsignedLong(2 * entropy.sum() - entropy.maxVal()) << LOG_2_PRECISION_BITS;
        minLimit = divRound(mix * minLimit + (1000 - mix) * entropy.entropy(), 1000);
        return (entropy.entropy() < minLimit) ? minLimit : entropy.entropy();
    }

    /**
     * @return the entropy for the symbols in the input array
     * @libwebp src/enc/histogram_enc.c VP8LBitsEntropy
     */
    static long bitsEntropy(int[] array, int n) {
        final var entropy = new BitEntropy();
        Entropy.bitsEntropyUnrefined(array, 0, n, entropy);
        return bitsEntropyRefine(entropy);
    }

    /**
     * Small bias because Huffman code length is typically not stored in full length.
     *
     * @libwebp src/enc/histogram_enc.c InitialHuffmanCost
     */
    static long initialHuffmanCost() {
        final long kHuffmanCodeOfHuffmanCodeSize = CODE_LENGTH_CODES * 3;
        // Subtract a bias of 9.1.
        return (kHuffmanCodeOfHuffmanCodeSize << LOG_2_PRECISION_BITS) - divRound(91L << LOG_2_PRECISION_BITS, 10);
    }

    /**
     * Finalize the Huffman cost based on streak numbers and length type (<3 or >=3).
     *
     * @libwebp src/enc/histogram_enc.c FinalHuffmanCost
     */
    static long finalHuffmanCost(Streaks stats) {
        // The constants in this function are empirical and got rounded from their original values in 1/8 when switched
        // to 1/1024.
        final long retval = initialHuffmanCost();
        // Second coefficient: Many zeros in the histogram are covered efficiently by a run-length encode. Originally
        // 2/8.
        int retvalExtra = stats.counts(0) * 1600 + 240 * stats.streaks(0, 1);
        // Second coefficient: Constant values are encoded less efficiently, but still RLE'ed. Originally 6/8.
        retvalExtra += stats.counts(1) * 2640 + 720 * stats.streaks(1, 1);
        // 0s are usually encoded more efficiently than non-0s. Originally 15/8.
        retvalExtra += 1840 * stats.streaks(0, 0);
        // Originally 26/8.
        retvalExtra += 3360 * stats.streaks(1, 0);
        return retval + (Integer.toUnsignedLong(retvalExtra) << (LOG_2_PRECISION_BITS - 10));
    }

    /**
     * Get the symbol entropy for the distribution 'population' (trivial_sym and is_used are NULL).
     *
     * @libwebp src/enc/histogram_enc.c PopulationCost
     */
    static long populationCost(int[] population, int length) {
        final var bitEntropy = new BitEntropy();
        final var stats = new Streaks();
        Entropy.getEntropyUnrefined(population, 0, length, bitEntropy, stats);
        return bitsEntropyRefine(bitEntropy) + finalHuffmanCost(stats);
    }

    /**
     * 'index' is the index of the symbol in the histogram (literal, red, blue, alpha, distance).
     *
     * @libwebp src/enc/histogram_enc.c GetCombinedEntropy
     */
    static long combinedEntropy(Histogram h1, Histogram h2, int index) {
        final boolean isH1Used = h1.isUsed(index);
        final boolean isH2Used = h2.isUsed(index);
        final boolean isTrivial = h1.trivialSymbol(index) != BitEntropy.NON_TRIVIAL_SYM
                && h1.trivialSymbol(index) == h2.trivialSymbol(index);
        long result;
        if (isTrivial || !isH1Used || !isH2Used) {
            result = isH1Used ? h1.cost(index) : h2.cost(index);
        } else {
            final var stats = new Streaks();
            final var bitEntropy = new BitEntropy();
            Entropy.getCombinedEntropyUnrefined(h1.population(index), 0, h2.population(index), 0, h2.populationLength(index),
                    bitEntropy, stats);
            result = bitsEntropyRefine(bitEntropy) + finalHuffmanCost(stats);
        }
        return result;
    }

    /**
     * Set a + b in b, saturating at WEBP_INT64_MAX.
     *
     * @param a an unsigned 64-bit value
     * @return the new value of b
     * @libwebp src/enc/histogram_enc.c SaturateAdd
     */
    static long saturateAdd(long a, long b) {
        return (b < 0 || a <= WEBP_INT64_MAX - b) ? b + a : WEBP_INT64_MAX;
    }

    /**
     * The cost of the combined histogram, and of each of its five populations.
     */
    static final class CombinedCost {
        private long cost;
        private final long[] costs = new long[5];

        long cost() {
            return cost;
        }

        long[] costs() {
            return costs;
        }

        void copyFrom(CombinedCost other) {
            cost = other.cost;
            System.arraycopy(other.costs, 0, costs, 0, 5);
        }
    }

    /**
     * @param result receives the cost and the per-population costs
     * @return true if the cost of the combined histogram is less than the threshold; otherwise false and the cost is
     * invalid due to early bail-out
     * @libwebp src/enc/histogram_enc.c GetCombinedHistogramEntropy
     */
    static boolean combinedHistogramEntropy(Histogram a, Histogram b, long costThresholdIn, CombinedCost result) {
        boolean belowThreshold = costThresholdIn > 0;
        if (belowThreshold) {
            result.cost = 0;
            // No need to add the extra cost for length and distance as it is a constant that does not influence the
            // histograms.
            for (int i = 0; i < 5 && belowThreshold; ++i) {
                result.costs[i] = combinedEntropy(a, b, i);
                result.cost += result.costs[i];
                belowThreshold = Long.compareUnsigned(result.cost, costThresholdIn) < 0;
            }
        }
        return belowThreshold;
    }
}
