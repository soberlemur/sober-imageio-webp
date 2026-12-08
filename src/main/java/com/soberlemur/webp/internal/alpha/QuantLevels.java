/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/quant_levels_utils.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.alpha;

/**
 * Quantize levels for specified number of quantization-levels ([2, 256]). Min and max values are preserved (usual 0 and
 * 255 for alpha plane).
 */
final class QuantLevels {

    private static final int NUM_SYMBOLS = 256;

    private static final int MAX_ITER = 6;  // Maximum number of convergence steps.
    private static final double ERROR_THRESHOLD = 1e-4;  // MSE stopping criterion.

    private QuantLevels() {
        // static algorithms only
    }

    /**
     * Replace the input 'data' of size 'width'x'height' with 'num-levels' quantized values. If not NULL, 'sse' will
     * contain the sum of squared error. Valid range for 'num_levels' is [2, 256].
     *
     * @param sse receives the sum of squared error in {@code sse[0]}, or null
     * @return false in case of error (data is NULL, or parameters are invalid)
     * @libwebp src/utils/quant_levels_utils.c QuantizeLevels
     */
    static boolean quantizeLevels(byte[] data, int width, int height, int numLevels, long[] sse) {
        final boolean ok = (data != null) && (width > 0 && height > 0) && (numLevels >= 2 && numLevels <= 256);
        if (ok) {
            final int[] freq = new int[NUM_SYMBOLS];
            final int[] qLevel = new int[NUM_SYMBOLS];
            final double[] invQLevel = new double[NUM_SYMBOLS];
            int minS = 255;
            int maxS = 0;
            double err = 0.;

            final int dataSize = height * width;  // the size of a Java array
            final double errThreshold = ERROR_THRESHOLD * dataSize;

            int numLevelsIn = 0;
            for (int n = 0; n < dataSize; ++n) {
                final int value = data[n] & 0xff;
                numLevelsIn += (freq[value] == 0) ? 1 : 0;
                if (minS > value) {
                    minS = value;
                }
                if (maxS < value) {
                    maxS = value;
                }
                ++freq[value];
            }

            if (numLevelsIn > numLevels) {  // otherwise nothing to do!
                err = kMeans(freq, minS, maxS, numLevels, errThreshold, qLevel, invQLevel);
                remap(data, dataSize, minS, maxS, qLevel, invQLevel);
            }
            // Store sum of squared error if needed.
            if (sse != null) {
                sse[0] = (long) err;  // err >= 0, far below 2^63
            }
        }
        return ok;
    }

    /**
     * Places the {@code numLevels} centroids in {@code invQLevel} and maps each symbol to its slot in {@code qLevel}.
     *
     * @return the convergence error, the sum of squared error of the mapping
     * @libwebp src/utils/quant_levels_utils.c part of QuantizeLevels
     */
    private static double kMeans(int[] freq, int minS, int maxS, int numLevels, double errThreshold, int[] qLevel, double[] invQLevel) {
        double lastErr = 1.e38;
        double err = 0.;

        // Start with uniformly spread centroids.
        for (int i = 0; i < numLevels; ++i) {
            invQLevel[i] = minS + (double) (maxS - minS) * i / (numLevels - 1);
        }

        // Fixed values. Won't be changed.
        qLevel[minS] = 0;
        qLevel[maxS] = numLevels - 1;

        // k-Means iterations.
        for (int iter = 0; iter < MAX_ITER; ++iter) {
            final double[] qSum = new double[NUM_SYMBOLS];
            final double[] qCount = new double[NUM_SYMBOLS];
            int slot = 0;

            // Assign classes to representatives.
            for (int s = minS; s <= maxS; ++s) {
                // Keep track of the nearest neighbour 'slot'
                while (slot < numLevels - 1 && 2 * s > invQLevel[slot] + invQLevel[slot + 1]) {
                    ++slot;
                }
                if (freq[s] > 0) {
                    qSum[slot] += s * freq[s];  // an int product, as in C
                    qCount[slot] += freq[s];
                }
                qLevel[s] = slot;
            }

            // Assign new representatives to classes.
            if (numLevels > 2) {
                for (slot = 1; slot < numLevels - 1; ++slot) {
                    final double count = qCount[slot];
                    if (count > 0.) {
                        invQLevel[slot] = qSum[slot] / count;
                    }
                }
            }

            // Compute convergence error.
            err = 0.;
            for (int s = minS; s <= maxS; ++s) {
                final double error = s - invQLevel[qLevel[s]];
                err += freq[s] * error * error;
            }

            // Check for convergence: we stop as soon as the error is no
            // longer improving.
            if (lastErr - err < errThreshold) {
                break;
            }
            lastErr = err;
        }
        return err;
    }

    /**
     * Remap the alpha plane to quantized values.
     *
     * @libwebp src/utils/quant_levels_utils.c part of QuantizeLevels
     */
    private static void remap(byte[] data, int dataSize, int minS, int maxS, int[] qLevel, double[] invQLevel) {
        // double->int rounding operation can be costly, so we do it
        // once for all before remapping. We also perform the data[] -> slot
        // mapping, while at it (avoid one indirection in the final loop).
        final byte[] map = new byte[NUM_SYMBOLS];
        for (int s = minS; s <= maxS; ++s) {
            final int slot = qLevel[s];
            map[s] = (byte) (int) (invQLevel[slot] + .5);  // centroids are in [min_s, max_s]
        }
        // Final pass.
        for (int n = 0; n < dataSize; ++n) {
            data[n] = map[data[n] & 0xff];
        }
    }
}
