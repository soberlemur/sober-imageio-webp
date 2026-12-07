/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/lossless_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

import static com.soberlemur.webp.internal.lossless.dsp.FastLog.fastSLog2;

/**
 * Methods to calculate Entropy (Shannon) and Huffman-cost related kernels. Populations are uint32 counts held in
 * {@code int[]}; they never exceed the number of pixels, so plain {@code int} comparisons are safe.
 */
public final class Entropy {

    private Entropy() {
        // static kernels only
    }

    /**
     * Compute the combined Shanon's entropy for distribution {X} and {X+Y}.
     *
     * @libwebp src/dsp/lossless_enc.c CombinedShannonEntropy_C
     */
    public static long combinedShannonEntropy(int[] x, int xOffset, int[] y, int yOffset) {
        long retval = 0;
        int sumX = 0;
        int sumXY = 0;
        for (int i = 0; i < 256; ++i) {
            final int xi = x[xOffset + i];
            final int yi = y[yOffset + i];
            if (xi != 0) {
                final int xy = xi + yi;
                sumX += xi;
                retval += fastSLog2(xi);
                sumXY += xy;
                retval += fastSLog2(xy);
            } else if (yi != 0) {
                sumXY += yi;
                retval += fastSLog2(yi);
            }
        }
        return fastSLog2(sumX) + fastSLog2(sumXY) - retval;
    }

    /**
     * @libwebp src/dsp/lossless_enc.c ShannonEntropy_C
     */
    public static long shannonEntropy(int[] x, int offset, int n) {
        long retval = 0;
        int sumX = 0;
        for (int i = 0; i < n; ++i) {
            final int xi = x[offset + i];
            if (xi != 0) {
                sumX += xi;
                retval += fastSLog2(xi);
            }
        }
        return fastSLog2(sumX) - retval;
    }

    /**
     * @libwebp src/dsp/lossless_enc.c VP8LBitsEntropyUnrefined
     */
    public static void bitsEntropyUnrefined(int[] array, int offset, int n, BitEntropy entropy) {
        entropy.init();
        for (int i = 0; i < n; ++i) {
            final int value = array[offset + i];
            if (value != 0) {
                entropy.sum(entropy.sum() + value);
                entropy.nonzeroCode(i);
                entropy.nonzeros(entropy.nonzeros() + 1);
                entropy.entropy(entropy.entropy() + fastSLog2(value));
                if (entropy.maxVal() < value) {
                    entropy.maxVal(value);
                }
            }
        }
        entropy.entropy(fastSLog2(entropy.sum()) - entropy.entropy());
    }

    /**
     * @libwebp src/dsp/lossless_enc.c GetEntropyUnrefinedHelper
     */
    private static void getEntropyUnrefinedHelper(int valPrev, int i, int iPrev, BitEntropy bitEntropy, Streaks stats) {
        final int streak = i - iPrev;
        // Gather info for the bit entropy and Huffman cost.
        if (valPrev != 0) {
            bitEntropy.sum(bitEntropy.sum() + valPrev * streak);
            bitEntropy.nonzeros(bitEntropy.nonzeros() + streak);
            bitEntropy.nonzeroCode(iPrev);
            bitEntropy.entropy(bitEntropy.entropy() + fastSLog2(valPrev) * streak);
            if (bitEntropy.maxVal() < valPrev) {
                bitEntropy.maxVal(valPrev);
            }
            stats.add(1, streak);
        } else {
            stats.add(0, streak);
        }
    }

    /**
     * @libwebp src/dsp/lossless_enc.c GetEntropyUnrefined_C
     */
    public static void getEntropyUnrefined(int[] x, int offset, int length, BitEntropy bitEntropy, Streaks stats) {
        int iPrev = 0;
        int xPrev = x[offset];
        stats.clear();
        bitEntropy.init();
        int i = 1;
        for (; i < length; ++i) {
            final int xi = x[offset + i];
            if (xi != xPrev) {
                getEntropyUnrefinedHelper(xPrev, i, iPrev, bitEntropy, stats);
                xPrev = xi;
                iPrev = i;
            }
        }
        getEntropyUnrefinedHelper(xPrev, i, iPrev, bitEntropy, stats);
        bitEntropy.entropy(fastSLog2(bitEntropy.sum()) - bitEntropy.entropy());
    }

    /**
     * @libwebp src/dsp/lossless_enc.c GetCombinedEntropyUnrefined_C
     */
    public static void getCombinedEntropyUnrefined(int[] x, int xOffset, int[] y, int yOffset, int length, BitEntropy bitEntropy,
            Streaks stats) {
        int iPrev = 0;
        int xyPrev = x[xOffset] + y[yOffset];
        stats.clear();
        bitEntropy.init();
        int i = 1;
        for (; i < length; ++i) {
            final int xy = x[xOffset + i] + y[yOffset + i];
            if (xy != xyPrev) {
                getEntropyUnrefinedHelper(xyPrev, i, iPrev, bitEntropy, stats);
                xyPrev = xy;
                iPrev = i;
            }
        }
        getEntropyUnrefinedHelper(xyPrev, i, iPrev, bitEntropy, stats);
        bitEntropy.entropy(fastSLog2(bitEntropy.sum()) - bitEntropy.entropy());
    }

    /**
     * @libwebp src/dsp/lossless_enc.c ExtraCost_C
     */
    public static int extraCost(int[] population, int offset, int length) {
        int cost = population[offset + 4] + population[offset + 5];
        for (int i = 2; i < length / 2 - 1; ++i) {
            cost += i * (population[offset + 2 * i + 2] + population[offset + 2 * i + 3]);
        }
        return cost;
    }
}
